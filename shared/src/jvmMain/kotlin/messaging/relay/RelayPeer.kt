package messaging.relay

import java.io.IOException
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// See protocol/PAIR.md. One process-local test session. No private-key serialization.
data class PeerText(val outgoing: Boolean, val topic: String, val body: String)
data class PeerView(
    val fingerprint: String?, val approved: Boolean, val confirmed: Boolean,
    val pending: Boolean, val messages: List<PeerText>
) {
    val ready get() = approved && confirmed
}

private val identifier = Regex("[0-9a-f]{32}")
private val bearer = Regex("[A-Za-z0-9_-]{43}")
private val random = SecureRandom()
private fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }
private fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
private fun BigInteger.coordinate() = (ByteArray(32) + toByteArray()).takeLast(32).toByteArray()
private fun hmac(key: ByteArray, data: ByteArray) = Mac.getInstance("HmacSHA256").run {
    init(SecretKeySpec(key, "HmacSHA256"))
    doFinal(data)
}

private class Packet(val id: String, val bytes: ByteArray)
private class Upload(val packet: Packet, val text: PeerText? = null, val approval: Boolean = false)

// The only destination is a loopback port. A setup code cannot supply a URL or redirect credentials.
private class Mailboxes(code: String, port: Int) {
    val mine: String
    val theirs: String
    private val reader: String
    private val writer: String
    private val base = "http://127.0.0.1:$port/v1"

    init {
        val fields = code.trim().split('.')
        require(port in 1..65535 && fields.size == 5 && fields[0] == "spr1")
        mine = fields[1]
        reader = fields[2]
        theirs = fields[3]
        writer = fields[4]
        require(identifier.matches(mine) && identifier.matches(theirs) && mine != theirs)
        require(bearer.matches(reader) && bearer.matches(writer) && reader != writer)
    }

    private fun request(method: String, path: String, packet: Packet? = null): Packet? {
        val connection = URL("$base/$path").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        val put = method == "PUT"
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 4000
            connection.readTimeout = 5000
            connection.requestMethod = method
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("Authorization", "Bearer " + if (put) writer else reader)
            connection.setRequestProperty("X-Slot", if (put) theirs else mine)
            if (method == "POST") connection.setRequestProperty("X-Envelope-ID", checkNotNull(packet).id)
            if (put) {
                val data = checkNotNull(packet).bytes
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/octet-stream")
                connection.setFixedLengthStreamingMode(data.size)
                connection.outputStream.use { it.write(data) }
            }
            val status = connection.responseCode
            if (status == 204 || (put && status == 201)) return null
            if (method != "GET" || status != 200) throw IOException("Mailbox request failed ($status)")
            val id = connection.getHeaderField("X-Envelope-ID") ?: throw IOException("Missing envelope ID")
            require(identifier.matches(id))
            val data = connection.inputStream.use { stream ->
                val buf = ByteArray(65537)
                var n = 0
                while (n < buf.size) {
                    val count = stream.read(buf, n, buf.size - n)
                    if (count < 0) break
                    n += count
                }
                require(n in 1..65536)
                buf.copyOf(n)
            }
            return Packet(id, data)
        } finally {
            connection.disconnect()
        }
    }

    fun upload(packet: Packet) { request("PUT", "envelopes/" + packet.id, packet) }
    fun next() = request("GET", "envelopes")
    fun acknowledge(packet: Packet) { request("POST", "ack", packet) }
}

class RelayPeer(setupCode: String, port: Int = 8787) {
    private val boxes = Mailboxes(setupCode, port)
    private val keys = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }
    private val publicKey = keys.public as ECPublicKey
    private val hello = publicKey.w.let { byteArrayOf(4) + it.affineX.coordinate() + it.affineY.coordinate() }
    private var pending: Upload? = Upload(Packet(randomBytes(16).hex(), byteArrayOf(1) + hello))
    private var fingerprint: String? = null
    private var secret: ByteArray? = null
    private val messages = mutableListOf<PeerText>()
    private val accepted = mutableMapOf<String, ByteArray>()
    private var approved = false
    private var confirmed = false

    @Synchronized fun view() = PeerView(fingerprint, approved, confirmed, pending != null, messages.toList())

    private fun establish(peer: ByteArray) {
        require(secret == null && peer.size == 65 && peer[0] == 4.toByte() && !peer.contentEquals(hello))
        val point = ECPoint(BigInteger(1, peer.copyOfRange(1, 33)), BigInteger(1, peer.copyOfRange(33, 65)))
        val spec = ECPublicKeySpec(point, publicKey.params)
        val other = KeyFactory.getInstance("EC").generatePublic(spec)
        val shared = KeyAgreement.getInstance("ECDH").run {
            init(keys.private)
            doPhase(other, true)
            generateSecret()
        }
        val a = boxes.mine.encodeToByteArray() + hello
        val b = boxes.theirs.encodeToByteArray() + peer
        val salt = sha256("Sprigs/pair/v1".encodeToByteArray() + if (boxes.mine < boxes.theirs) a + b else b + a)
        try {
            require(shared.size == 32)
            secret = hmac(salt, shared) // HKDF-Extract
            fingerprint = salt.hex().take(32).chunked(4).joinToString(" ")
        } finally {
            shared.fill(0)
        }
    }

    private fun crypt(id: String, nonce: ByteArray, data: ByteArray, sending: Boolean): ByteArray {
        val route = if (sending) "${boxes.mine}/${boxes.theirs}" else "${boxes.theirs}/${boxes.mine}"
        val aad = "Sprigs/envelope/v1/$route/$id".encodeToByteArray()
        val key = hmac(checkNotNull(secret), aad + byteArrayOf(1)) // HKDF-Expand, one SHA-256 block
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(if (sending) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad)
            return cipher.doFinal(data)
        } finally {
            key.fill(0)
        }
    }

    private fun seal(data: ByteArray): Packet {
        val id = randomBytes(16).hex()
        val nonce = randomBytes(12)
        return Packet(id, byteArrayOf(2) + nonce + crypt(id, nonce, data, true))
    }

    // Do not change state or show a sent bubble until PUT succeeds. A retry reuses the exact bytes.
    private fun flush() {
        val item = pending ?: return
        boxes.upload(item.packet)
        if (item.approval) approved = true
        item.text?.let { messages.add(it) }
        pending = null
    }

    @Synchronized fun approve() {
        check(!approved && pending == null && fingerprint != null)
        pending = Upload(seal(byteArrayOf(1)), approval = true)
        flush()
    }

    @Synchronized fun send(topic: String, body: String) {
        check(approved && confirmed && pending == null)
        val name = topic.encodeToByteArray(throwOnInvalidSequence = true)
        val text = body.encodeToByteArray(throwOnInvalidSequence = true)
        require(name.size <= 128 && text.size in 1..16384 && body.isNotBlank())
        val payload = byteArrayOf(2, name.size.toByte()) + name + text
        pending = Upload(seal(payload), PeerText(true, topic, body))
        flush()
    }

    private fun receive(packet: Packet) {
        val wire = packet.bytes
        val digest = sha256(wire)
        accepted[packet.id]?.let {
            require(it.contentEquals(digest))
            return // An earlier ACK was lost.
        }
        require(accepted.size < 256)
        when (wire.first().toInt()) {
            1 -> establish(wire.copyOfRange(1, wire.size))
            2 -> {
                require(wire.size in 30..16543)
                val data = crypt(packet.id, wire.copyOfRange(1, 13), wire.copyOfRange(13, wire.size), false)
                if (data.contentEquals(byteArrayOf(1))) {
                    require(!confirmed)
                    confirmed = true
                } else {
                    require(approved && confirmed && data.size >= 3 && data[0].toInt() == 2)
                    val split = 2 + (data[1].toInt() and 255)
                    require(split <= 130 && data.size - split in 1..16384)
                    val topic = data.decodeToString(2, split, throwOnInvalidSequence = true)
                    val text = data.decodeToString(split, data.size, throwOnInvalidSequence = true)
                    require(text.isNotBlank())
                    messages.add(PeerText(false, topic, text))
                }
            }
            else -> throw IllegalArgumentException("Invalid envelope")
        }
        accepted[packet.id] = digest
    }

    @Synchronized fun sync() {
        flush()
        repeat(32) {
            val packet = boxes.next() ?: return
            receive(packet)
            // This isolated lab acknowledges in-memory acceptance only. See protocol/PAIR.md.
            boxes.acknowledge(packet)
        }
    }
}
