package messaging.client

import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

const val VOICE_LIMIT = 120_000
const val VOICE_BARS = 40
val VOICE_SPEEDS = listOf(1f, 1.5f, 2f)

/** After how many days cleanup may remove a voice message. Off unless one of them was chosen. */
val VOICE_DAYS = listOf(7, 30, 90)

/** What this device knows about a voice message. Never sent, and sealed with a hidden one. */
class VoiceNote(
    /** [voiceWave] of the audio, or empty until it was played here once. */
    val wave: String = "",
    val seconds: Double = 0.0,
    /** What this device wrote out by itself. */
    val words: String = "",
    /** Its encrypted parts stay here, and cleanup leaves it alone. */
    val keep: Boolean = false,
    /** Cleanup took its key. It can't be played here any more. */
    val cleaned: Boolean = false,
) {
    fun with(
        wave: String = this.wave,
        seconds: Double = this.seconds,
        words: String = this.words,
        keep: Boolean = this.keep,
    ) = VoiceNote(wave, seconds, words, keep, cleaned)
}

val Post.isVoice
    get() = !recalled && file?.type?.startsWith("audio/") == true

/** The loudest moment of each part as one hex digit. The loudest of all is f. */
fun voiceWave(count: Int, size: Int, sample: (Int) -> Float): String {
    val peaks =
        List(count) { i ->
            val from = (i.toLong() * size / count).toInt()
            val to = ((i + 1L) * size / count).toInt()
            (from until to).maxOfOrNull { abs(sample(it)) } ?: 0f
        }
    val top = peaks.maxOrNull() ?: 0f
    return peaks.joinToString("") {
        (if (top > 0) (it.toDouble() / top * 15).roundToInt() else 0).toString(16)
    }
}

/**
 * Encrypted parts of kept files, as the service had them. Each opens only with the key in its
 * message, so a hidden message protects its file as well.
 */
interface Parts {
    fun read(hash: String): ByteArray?

    fun write(hash: String, data: ByteArray)

    fun remove(hash: String)

    fun list(): List<String>

    fun size(hash: String): Long
}

/** Nothing is kept. */
internal object NoParts : Parts {
    override fun read(hash: String): ByteArray? = null

    override fun write(hash: String, data: ByteArray) = throw java.io.IOException("No storage")

    override fun remove(hash: String) {}

    override fun list() = emptyList<String>()

    override fun size(hash: String) = 0L
}

class FolderParts(private val folder: File) : Parts {
    private fun file(hash: String) =
        File(folder, hash.also { require(it.matches(Regex("[a-f0-9]{64}"))) })

    override fun read(hash: String) = file(hash).takeIf { it.isFile }?.readBytes()

    override fun write(hash: String, data: ByteArray) {
        folder.mkdirs()
        val fresh = File.createTempFile("part", ".tmp", folder)
        try {
            fresh.writeBytes(data)
            if (!fresh.renameTo(file(hash))) throw java.io.IOException("Not stored")
        } finally {
            fresh.delete()
        }
    }

    override fun remove(hash: String) {
        file(hash).delete()
    }

    override fun list() =
        folder.list().orEmpty().filter { it.matches(Regex("[a-f0-9]{64}")) }

    override fun size(hash: String) = file(hash).length()

    fun erase() {
        folder.deleteRecursively()
        check(!folder.exists())
    }
}
