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

class MediaGone : java.io.IOException("The service no longer has this file")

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

private const val PART_SIZE = 512 * 1024
private val mediaId = Regex("[a-f0-9]{64}")

private fun aad(type: String, size: Int, index: Int) =
    "Sprigs/media/4/$size/$index/$type".encodeToByteArray()

internal class PendingFile(
    val digest: String,
    val type: String,
    val key: String = encode(random(32)),
    val started: Long = System.currentTimeMillis(),
    val chunks: MutableList<String> = mutableListOf(),
)

private val photoTypes =
    setOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/heic", "image/heif", "image/avif")

/** Bind a memory-only cache hit to every authenticated descriptor field, including chunk order. */
val Attachment.photoKey: String?
    get() =
        if (type.lowercase() in photoTypes && valid())
            "$type:$size:$key:$hash:" + chunks.orEmpty().joinToString()
        else null

class Attachment(
    val hash: String = "",
    val key: String = "",
    val type: String = "",
    val size: Int = 0,
    val chunks: List<String>? = null,
) {
    fun valid() =
        (if (chunks == null) hash.matches(mediaId)
        else
            hash.isEmpty() &&
                chunks.size == (size + PART_SIZE - 1) / PART_SIZE &&
                chunks.all { it.matches(mediaId) }) &&
            key.matches(Regex("[a-zA-Z0-9_-]{43}")) &&
            type.matches(Regex("[a-zA-Z0-9.+_-]+/[a-zA-Z0-9.+_-]+")) &&
            type.length <= 120 &&
            size in 1..LIMIT

    internal val parts
        get() = chunks ?: listOf(hash)

    /** [kept] holds parts on this device. With [keep] it gets every one that isn't there yet. */
    internal fun download(origin: String, token: () -> String, kept: Parts, keep: Boolean): ByteArray {
        require(valid())
        val out = ByteArrayOutputStream(size)
        for ((index, id) in parts.withIndex()) {
            val length = if (chunks == null) size else minOf(PART_SIZE, size - index * PART_SIZE)
            val here = kept.read(id)
            val payload = here ?: exchange(origin, token(), null, id, length + 28)
            require(payload.size == length + 28 && digest(payload) == id)
            if (keep && here == null) kept.write(id, payload)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(decode(key), "AES"),
                GCMParameterSpec(128, payload, 0, 12),
            )
            cipher.updateAAD(
                if (chunks == null) type.encodeToByteArray() else aad(type, size, index)
            )
            out.write(cipher.doFinal(payload, 12, length + 16))
        }
        return out.toByteArray()
    }

    private fun exchange(
        origin: String,
        token: String,
        payload: ByteArray?,
        hash: String = this.hash,
        limit: Int = LIMIT + 28,
    ): ByteArray {
        val connection =
            URL(relayOrigin(origin) + "/v3/media/" + hash).openConnection(Proxy.NO_PROXY)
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
            if (payload == null && connection.responseCode in listOf(404, 410)) throw MediaGone()
            if (connection.responseCode !in 200..204)
                throw java.io.IOException("Attachment unavailable")
            return if (payload == null) connection.inputStream.use { it.bounded(limit) }
            else ByteArray(0)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        internal fun uploadParts(
            relay: Relay,
            token: String,
            data: ByteArray,
            type: String,
            conversation: MlsConversation,
            save: () -> Unit,
        ): Attachment {
            require(data.size in 1..LIMIT && type.length <= 120)
            val digest = digest(data)
            val pending =
                conversation.upload?.takeIf {
                    it.digest == digest &&
                        it.type == type &&
                        System.currentTimeMillis() - it.started in 0..900000
                }
                    ?: PendingFile(digest, type).also {
                        conversation.upload = it
                        save()
                    }
            val key = SecretKeySpec(decode(pending.key), "AES")
            while (pending.chunks.size * PART_SIZE < data.size) {
                val index = pending.chunks.size
                val offset = index * PART_SIZE
                val nonce = random(12)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
                cipher.updateAAD(aad(type, data.size, index))
                val payload =
                    nonce + cipher.doFinal(data, offset, minOf(PART_SIZE, data.size - offset))
                val chunk = Attachment(digest(payload), pending.key, type, payload.size - 28)
                require(chunk.valid())
                chunk.exchange(relay.origin, token, payload)
                pending.chunks.add(chunk.hash)
                save()
            }
            conversation.upload = null
            return Attachment("", pending.key, type, data.size, pending.chunks.toList())
        }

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
            meta.exchange(relay.origin, token, payload)
            return meta
        }
    }
}
