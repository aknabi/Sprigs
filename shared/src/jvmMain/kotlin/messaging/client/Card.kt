package messaging.client

import java.text.Normalizer
import java.util.Base64

/** A shared photo is a JPEG of at most this many bytes, so a card fits one message. */
const val CARD_PHOTO = 8000
private const val CARD_SIDE = 512
private const val HISTORY = 100

/**
 * The name and photo people share about themselves. A card never travels by itself: its owner sends
 * it, and it shows only after the other person accepts. It proves nothing, and touches no key.
 */
class Card(
    val name: String = "",
    val photo: String = "",
    val at: Long = 0,
    /** Names this very card, so an answer can't reach a newer one. */
    val id: String = "",
    /** A name signed for the whole connection, as earlier releases send it. The photo stays. */
    val nameOnly: Boolean = false,
) {
    internal fun body() = json.toJson(mapOf("name" to name, "photo" to photo))

    val image: ByteArray?
        get() = if (photo.isEmpty()) null else Base64.getDecoder().decode(photo)

    companion object {
        // Marks nobody sees could make one name pass for another. Joiners stay, because Persian
        // and many emoji need them.
        private fun invisible(c: Int) =
            Character.getType(c) == Character.FORMAT.toInt() && c != 0x200c && c != 0x200d

        private fun plain(name: String) =
            Normalizer.normalize(name, Normalizer.Form.NFKC)
                .replace(Regex("\\p{Cf}"), "")
                .replace(Regex("\\s+"), " ")
                .lowercase()

        /** Both read as the same name. Letters that only look alike are not recognized. */
        fun same(a: String, b: String) = plain(a) == plain(b)

        fun validName(name: String) =
            name.length in 1..40 &&
                name == name.trim() &&
                name.none { it.isISOControl() } &&
                name.codePoints().noneMatch(::invisible) &&
                name.encodeToByteArray().size <= 120

        fun validPhoto(photo: String) =
            photo.isEmpty() ||
                photo.length <= (CARD_PHOTO + 2) / 3 * 4 &&
                    photo.startsWith("/9j/") &&
                    runCatching { Base64.getDecoder().decode(photo) }
                        .getOrNull()
                        ?.takeIf { it.size <= CARD_PHOTO }
                        ?.let(::jpegSize)
                        ?.let { (w, h) -> w in 1..CARD_SIDE && h in 1..CARD_SIDE } == true

        /**
         * The size a JPEG states, or null. It is read before anything decodes the picture, because
         * a few bytes can claim a huge one.
         */
        internal fun jpegSize(data: ByteArray): Pair<Int, Int>? {
            fun at(i: Int) = data.getOrNull(i)?.toInt()?.and(0xff) ?: -1
            fun two(i: Int) = if (at(i) < 0 || at(i + 1) < 0) -1 else at(i) * 256 + at(i + 1)
            if (two(0) != 0xffd8) return null
            var size: Pair<Int, Int>? = null
            var i = 2
            while (at(i) == 0xff) {
                while (at(i) == 0xff) i++
                val mark = at(i++)
                val length = two(i)
                if (mark !in 0xc0..0xfe || mark in 0xd0..0xd9 || length < 2) return null
                if (i + length > data.size) return null
                if (mark == 0xda) return size
                if (mark <= 0xcf && mark != 0xc4 && mark != 0xc8 && mark != 0xcc) {
                    if (size != null || mark > 0xc2 || length < 8 || at(i + 2) != 8) return null
                    size = two(i + 5) to two(i + 3)
                }
                i += length
            }
            return null
        }

        /** Anything but a small, complete card is refused. */
        internal fun read(body: String, at: Long): Card? =
            runCatching {
                    val data = com.google.gson.JsonParser.parseString(body).asJsonObject
                    val name = data.get("name").asJsonPrimitive
                    val photo = data.get("photo").asJsonPrimitive
                    require(name.isString && photo.isString)
                    Card(name.asString, photo.asString, at, id())
                }
                .getOrNull()
                ?.takeIf { validName(it.name) && validPhoto(it.photo) }
    }
}

/** What this profile last handed over for one contact. */
class Told(
    val name: String = "",
    val photo: Boolean = false,
    val at: Long = 0,
    internal val event: String = "",
    /** Still on this device. Whether the other person uses it is never reported back. */
    val waits: Boolean = false,
)

/** One line of the local history. It names no key, because names and photos never change one. */
class NameChange(
    val at: Long = 0,
    val kind: String = "",
    val from: String = "",
    val to: String = "",
    val photo: Boolean = false,
    val count: Int = 0,
) {
    companion object {
        const val NAME = "name"
        const val PHOTO = "photo"
        const val SENT = "sent"
        const val CONTACT = "contact"
        const val CONTACT_PHOTO = "contactPhoto"
    }
}

internal fun MutableList<NameChange>.log(item: NameChange) {
    add(0, item)
    while (size > HISTORY) removeAt(size - 1)
}

/** The parts of a contact's card that are sealed together with the note of a hidden chat. */
internal class SealedCard(val photo: String = "", val past: List<NameChange> = emptyList())
