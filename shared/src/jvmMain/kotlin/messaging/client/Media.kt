package messaging.client

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

const val LIMIT = 8 * 1024 * 1024

class DownloadLimited : java.io.IOException("Relay media download limit reached")

fun InputStream.bounded(max: Int = LIMIT): ByteArray {
    val buffer = ByteArray(32768)
    val out = ByteArrayOutputStream()
    while (true) {
        val n = read(buffer)
        if (n < 0) break
        require(n > 0 && out.size() + n <= max)
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

class Attachment(
    val hash: String = "",
    val key: String = "",
    val type: String = "",
    val size: Int = 0,
) {
    fun valid() =
        hash.matches(Regex("[a-f0-9]{64}")) &&
            key.matches(Regex("[a-zA-Z0-9_-]{43}")) &&
            type.matches(Regex("[a-zA-Z0-9.+_-]+/[a-zA-Z0-9.+_-]+")) &&
            type.length <= 120 &&
            size in 1..LIMIT

    internal fun download(relay: Relay, token: String): ByteArray {
        require(valid())
        val payload = exchange(relay, token, null)
        require(payload.size == size + 28 && digest(payload) == hash)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(decode(key), "AES"),
            GCMParameterSpec(128, payload, 0, 12),
        )
        cipher.updateAAD(type.encodeToByteArray())
        return cipher.doFinal(payload, 12, payload.size - 12)
    }

    private fun exchange(relay: Relay, token: String, payload: ByteArray?): ByteArray {
        val connection =
            URL(relayOrigin(relay.origin) + "/v3/media/" + hash).openConnection(Proxy.NO_PROXY)
                as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 5000
            connection.readTimeout = 16000
            connection.setRequestProperty("X-Device", token)
            if (payload != null) {
                connection.requestMethod = "PUT"
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(payload.size)
                connection.outputStream.use { it.write(payload) }
            }
            if (payload == null && connection.responseCode == 429) throw DownloadLimited()
            if (connection.responseCode !in 200..204)
                throw java.io.IOException("Attachment unavailable")
            return if (payload == null) connection.inputStream.use { it.bounded(LIMIT + 28) }
            else ByteArray(0)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        internal fun upload(
            relay: Relay,
            token: String,
            data: ByteArray,
            type: String,
        ): Attachment {
            require(data.size in 1..LIMIT)
            val key = random(32)
            val nonce = random(12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(128, nonce),
            )
            cipher.updateAAD(type.encodeToByteArray())
            val payload = nonce + cipher.doFinal(data)
            val meta = Attachment(digest(payload), encode(key), type, data.size)
            require(meta.valid())
            meta.exchange(relay, token, payload)
            return meta
        }
    }
}
