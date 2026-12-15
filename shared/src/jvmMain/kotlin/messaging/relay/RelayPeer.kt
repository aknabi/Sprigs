package messaging.relay

import java.io.IOException
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// See protocol/PAIR.md for the disposable peer and protocol/MOBILE.md for the durable mode.
data class PeerText(val outgoing: Boolean, val topic: String, val body: String)

data class PeerView(
    val fingerprint: String?,
    val approved: Boolean,
    val confirmed: Boolean,
    val pending: Boolean,
    val messages: List<PeerText>,
) {
    val ready
        get() = approved && confirmed
}

private val identifier = Regex("[0-9a-f]{32}")
private val bearer = Regex("[A-Za-z0-9_-]{43}")
private val random = SecureRandom()

private fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }

private fun ByteArray.hex() =
    joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

private fun BigInteger.coordinate() = (ByteArray(32) + toByteArray()).takeLast(32).toByteArray()

private fun hmac(key: ByteArray, data: ByteArray) =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(data)
    }

class Packet(val id: String, val bytes: ByteArray, val media: String? = null)

class Upload(
    val packet: Packet,
    val text: PeerText? = null,
    val approval: Boolean = false,
    val introduction: String? = null,
)

// The caller chooses a configured origin. Setup codes cannot redirect credentials.
private class Mailboxes(code: String, port: Int, origin: String, private val device: String) {
    val mine: String
    val theirs: String
    private val reader: String
    private val writer: String
    private val base = origin + "/v1"
    private val federated = code.startsWith("sprf.")

    init {
        val fields = code.trim().split('.')
        require(port in 1..65535 && fields.size == 5 && (fields[0] == "spr1" || federated))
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
            if (device.isNotEmpty()) connection.setRequestProperty("X-Device", device)
            connection.setRequestProperty("Authorization", "Bearer " + if (put) writer else reader)
            connection.setRequestProperty("X-Slot", if (put) theirs else mine)
            if (method == "POST")
                connection.setRequestProperty("X-Envelope-ID", checkNotNull(packet).id)
            if (put) {
                val data = checkNotNull(packet).bytes
                if (federated && packet.media != null) {
                    require(packet.media.matches(Regex("[a-f0-9]{64}")))
                    connection.setRequestProperty("X-Media", packet.media)
                }
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/octet-stream")
                connection.setFixedLengthStreamingMode(data.size)
                connection.outputStream.use { it.write(data) }
            }
            val status = connection.responseCode
            if (status == 204 || (put && status == 201)) return null
            if (method != "GET" || status != 200)
                throw IOException("Mailbox request failed ($status)")
            val id =
                connection.getHeaderField("X-Envelope-ID")
                    ?: throw IOException("Missing envelope ID")
            require(identifier.matches(id))
            val data =
                connection.inputStream.use { stream ->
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

    fun upload(packet: Packet) {
        request("PUT", "envelopes/" + packet.id, packet)
    }

    fun next() = request("GET", "envelopes")

    fun acknowledge(packet: Packet) {
        request("POST", "ack", packet)
    }
}

// Serialized only inside the protected device vault. Never log or send a checkpoint.
data class Checkpoint(
    val privateKey: ByteArray,
    val publicKey: ByteArray,
    val pending: Upload?,
    val fingerprint: String?,
    val secret: ByteArray?,
    val approved: Boolean,
    val confirmed: Boolean,
    val accepted: Map<String, ByteArray>,
    val theirName: String?,
    val sentName: String?,
    val ended: Boolean,
) {
    override fun toString() = "Protected checkpoint"
}

class RelayPeer(
    setupCode: String,
    port: Int = 8787,
    saved: Checkpoint? = null,
    private val checkpoint: ((Checkpoint) -> Unit)? = null,
    private val receiveText: ((PeerText) -> Unit)? = null,
    private val sentText: ((PeerText) -> Unit)? = null,
    origin: String = "http://127.0.0.1:$port",
    device: String = "",
) {
    private val boxes = Mailboxes(setupCode, port, origin, device)
    private val keys =
        if (saved != null)
            KeyFactory.getInstance("EC").run {
                KeyPair(
                    generatePublic(X509EncodedKeySpec(saved.publicKey)),
                    generatePrivate(PKCS8EncodedKeySpec(saved.privateKey)),
                )
            }
        else
            KeyPairGenerator.getInstance("EC").run {
                initialize(ECGenParameterSpec("secp256r1"))
                generateKeyPair()
            }
    private val publicKey = keys.public as ECPublicKey
    private val hello =
        publicKey.w.let { byteArrayOf(4) + it.affineX.coordinate() + it.affineY.coordinate() }
    private var pending: Upload? =
        if (saved != null) saved.pending
        else Upload(Packet(randomBytes(16).hex(), byteArrayOf(1) + hello))
    private var fingerprint: String? = saved?.fingerprint
    private var secret: ByteArray? = saved?.secret
    private val messages = mutableListOf<PeerText>()
    private val accepted = saved?.accepted?.toMutableMap() ?: mutableMapOf<String, ByteArray>()
    private var approved = saved?.approved ?: false
    private var confirmed = saved?.confirmed ?: false
    private var theirName = saved?.theirName
    private var sentName = saved?.sentName
    private var ended = saved?.ended ?: false

    fun snapshot() =
        Checkpoint(
            keys.private.encoded,
            keys.public.encoded,
            pending,
            fingerprint,
            secret,
            approved,
            confirmed,
            accepted.toMap(),
            theirName,
            sentName,
            ended,
        )

    private fun commit() {
        checkpoint?.invoke(snapshot())
    }

    private fun enqueue(item: Upload) {
        check(pending == null && !ended)
        pending = item
        commit()
        flush()
    }

    @Synchronized
    fun view() = PeerView(fingerprint, approved, confirmed, pending != null, messages.toList())

    private fun establish(peer: ByteArray) {
        require(
            secret == null && peer.size == 65 && peer[0] == 4.toByte() && !peer.contentEquals(hello)
        )
        val point =
            ECPoint(BigInteger(1, peer.copyOfRange(1, 33)), BigInteger(1, peer.copyOfRange(33, 65)))
        val spec = ECPublicKeySpec(point, publicKey.params)
        val other = KeyFactory.getInstance("EC").generatePublic(spec)
        val shared =
            KeyAgreement.getInstance("ECDH").run {
                init(keys.private)
                doPhase(other, true)
                generateSecret()
            }
        val a = boxes.mine.encodeToByteArray() + hello
        val b = boxes.theirs.encodeToByteArray() + peer
        val salt =
            sha256(
                "Sprigs/pair/v1".encodeToByteArray() +
                    if (boxes.mine < boxes.theirs) a + b else b + a
            )
        try {
            require(shared.size == 32)
            secret = hmac(salt, shared) // HKDF-Extract
            fingerprint = salt.hex().take(32).chunked(4).joinToString(" ")
        } finally {
            shared.fill(0)
        }
    }

    private fun crypt(id: String, nonce: ByteArray, data: ByteArray, sending: Boolean): ByteArray {
        val route =
            if (sending) "${boxes.mine}/${boxes.theirs}" else "${boxes.theirs}/${boxes.mine}"
        val aad = "Sprigs/envelope/v1/$route/$id".encodeToByteArray()
        val key = hmac(checkNotNull(secret), aad + byteArrayOf(1)) // HKDF-Expand, one SHA-256 block
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                if (sending) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(128, nonce),
            )
            cipher.updateAAD(aad)
            return cipher.doFinal(data)
        } finally {
            key.fill(0)
        }
    }

    private fun seal(data: ByteArray, media: String? = null): Packet {
        val id = randomBytes(16).hex()
        val nonce = randomBytes(12)
        return Packet(id, byteArrayOf(2) + nonce + crypt(id, nonce, data, true), media)
    }

    // Do not change state or show a sent bubble until PUT succeeds. A retry reuses the exact bytes.
    private fun flush() {
        val item = pending ?: return
        boxes.upload(item.packet)
        if (item.approval) approved = true
        item.introduction?.let { sentName = it }
        item.text?.let { if (sentText == null) messages.add(it) else sentText.invoke(it) }
        pending = null
        commit()
    }

    @Synchronized
    fun approve() {
        check(!approved && pending == null && fingerprint != null)
        enqueue(Upload(seal(byteArrayOf(1)), approval = true))
    }

    @Synchronized
    fun send(topic: String, body: String, media: String? = null) {
        check(approved && confirmed && pending == null)
        val name = topic.encodeToByteArray(throwOnInvalidSequence = true)
        val text = body.encodeToByteArray(throwOnInvalidSequence = true)
        require(name.size <= 128 && text.size in 1..16384 && body.isNotBlank())
        val payload = byteArrayOf(2, name.size.toByte()) + name + text
        enqueue(Upload(seal(payload, media), PeerText(true, topic, body)))
    }

    private fun receive(packet: Packet) {
        val wire = packet.bytes
        val digest = sha256(wire)
        accepted[packet.id]?.let {
            require(it.contentEquals(digest))
            return // An earlier ACK was lost.
        }
        require(accepted.size < (if (checkpoint == null) 256 else 16384))
        when (wire.first().toInt()) {
            1 -> establish(wire.copyOfRange(1, wire.size))
            2 -> {
                require(wire.size in 30..16543)
                val data =
                    crypt(
                        packet.id,
                        wire.copyOfRange(1, 13),
                        wire.copyOfRange(13, wire.size),
                        false,
                    )
                if (checkpoint != null && data.contentEquals(byteArrayOf(4))) {
                    ended = true
                } else if (checkpoint != null && data[0].toInt() == 3) {
                    require(data.size in 2..640)
                    val name = data.decodeToString(1, data.size, throwOnInvalidSequence = true)
                    require(name.isNotBlank() && name.none { it.isISOControl() })
                    theirName = name
                } else if (data.contentEquals(byteArrayOf(1))) {
                    require(!confirmed)
                    confirmed = true
                } else {
                    require(approved && confirmed && data.size >= 3 && data[0].toInt() == 2)
                    val split = 2 + (data[1].toInt() and 255)
                    require(split <= 130 && data.size - split in 1..16384)
                    val topic = data.decodeToString(2, split, throwOnInvalidSequence = true)
                    val text = data.decodeToString(split, data.size, throwOnInvalidSequence = true)
                    require(text.isNotBlank())
                    val event = PeerText(false, topic, text)
                    if (receiveText == null) messages.add(event) else receiveText.invoke(event)
                }
            }
            else -> throw IllegalArgumentException("Invalid envelope")
        }
        accepted[packet.id] = digest
        commit()
    }

    @Synchronized
    fun disconnect() {
        check(checkpoint != null)
        // Do not retry an unsent message, introduction or approval after a local block.
        pending = null
        if (secret != null && !ended) enqueue(Upload(seal(byteArrayOf(4))))
    }

    private fun introduce(name: String?) {
        if (checkpoint != null && name != null && sentName != name && secret != null && !ended) {
            val bytes = name.encodeToByteArray(throwOnInvalidSequence = true)
            require(bytes.size in 1..639)
            enqueue(Upload(seal(byteArrayOf(3) + bytes), introduction = name))
        }
    }

    @Synchronized
    fun sync(profileName: String? = null, signed: ((String, String) -> String)? = null) {
        fun profile(): String? {
            if (signed == null || profileName == null) return profileName
            val session = fingerprint ?: return null
            val cached = sentName
            if (
                cached != null &&
                    cached.startsWith("sp2.") &&
                    cached.endsWith(
                        "." +
                            java.util.Base64.getUrlEncoder()
                                .withoutPadding()
                                .encodeToString(profileName.encodeToByteArray())
                    )
            )
                return cached
            return signed(session, boxes.mine)
        }
        flush()
        introduce(profile())
        repeat(32) {
            val packet = boxes.next() ?: return
            receive(packet)
            // The durable client has committed the event, deduplication marker and any fan-out.
            boxes.acknowledge(packet)
            if (ended) return
            introduce(profile())
        }
    }
}
