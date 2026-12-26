package messaging.client

import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.*

/** The inbox worker can append ciphertext without access to the PIN or a decryption key. */
internal class HiddenHistory
private constructor(
    private val publicKey: String,
    private val salt: String,
    private val wrappedPrivateKey: String,
) {
    private class Header(
        val title: String,
        val alias: String,
        val draft: String,
        val reply: String,
    )

    private class Body(val text: String, val file: Attachment?, val voice: VoiceNote? = null)

    companion object {
        private fun derive(pin: String, salt: String): ByteArray {
            val spec = PBEKeySpec(pin.toCharArray(), decode(salt), 310000, 256)
            return try {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        }

        private fun encrypt(key: ByteArray, path: String, data: ByteArray): String {
            val iv = random(12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(path.encodeToByteArray())
            return try {
                encode(iv + cipher.doFinal(data))
            } finally {
                data.fill(0)
            }
        }

        private fun decrypt(key: ByteArray, path: String, value: String): ByteArray {
            val data = decode(value)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(128, data, 0, 12),
            )
            cipher.updateAAD(path.encodeToByteArray())
            return cipher.doFinal(data, 12, data.size - 12)
        }

        fun create(account: Account, pin: String): HiddenHistory {
            val pair =
                KeyPairGenerator.getInstance("RSA").apply { initialize(3072) }.generateKeyPair()
            val salt = encode(random(16))
            val key = derive(pin, salt)
            val pub = encode(pair.public.encoded)
            return try {
                HiddenHistory(
                    pub,
                    salt,
                    encrypt(key, "Sprigs/hidden/1/" + account.uid + "/" + pub, pair.private.encoded),
                )
            } finally {
                key.fill(0)
            }
        }
    }

    private fun rsa() = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")

    private fun oaep() =
        OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)

    fun seal(account: Account) {
        val key = random(32)
        val wrapped by lazy {
            val public =
                KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(decode(publicKey)))
            rsa().run {
                init(Cipher.ENCRYPT_MODE, public, oaep())
                encode(doFinal(key))
            }
        }
        fun record(path: String, item: Any) =
            wrapped + "." + encrypt(key, path, json.toJson(item).encodeToByteArray())
        try {
            for (chat in account.chats) {
                val card = chat.offered
                if (!chat.hidden || card == null) continue
                chat.sealedCard = record(account.uid + "/" + chat.id + "/card", card)
                chat.offered = null
            }
            for (chat in account.chats) {
                // A hidden contact's note is as revealing as its messages.
                if (!chat.hidden || chat.sealedNote != null) continue
                chat.sealedNote =
                    record(
                        account.uid + "/" + chat.id + "/note",
                        Header(
                            chat.note,
                            chat.nick,
                            json.toJson(SealedCard(chat.photo, chat.past)),
                            "",
                        ),
                    )
                chat.note = ""
                chat.nick = ""
                chat.photo = ""
                chat.past.clear()
            }
            for (chat in account.chats) for (topic in chat.topics) {
                if (!chat.hidden && !topic.hidden) continue
                val prefix = account.uid + "/" + chat.id
                if (topic.sealedTitle == null) {
                    topic.sealedTitle =
                        record(
                            prefix + "/topic/" + topic.id,
                            Header(topic.title, topic.alias, topic.draft, topic.replying),
                        )
                    topic.title = ""
                    topic.alias = ""
                    topic.draft = ""
                    topic.replying = ""
                }
                for (post in topic.posts) {
                    if (post.sealedBody != null || post.recalled) continue
                    post.sealedBody =
                        record(prefix + "/post/" + post.id, Body(post.text, post.file, post.voice))
                    post.text = ""
                    post.file = null
                    post.voice = null
                }
            }
        } finally {
            key.fill(0)
        }
    }

    // Only operate on a detached copy. A damaged record must fail the entire unlock.
    fun open(account: Account, pin: String) {
        val key = derive(pin, salt)
        val pk =
            try {
                decrypt(key, "Sprigs/hidden/1/" + account.uid + "/" + publicKey, wrappedPrivateKey)
            } finally {
                key.fill(0)
            }
        val privateKey =
            try {
                KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pk))
            } finally {
                pk.fill(0)
            }
        val keys = mutableMapOf<String, ByteArray>()
        fun <T> read(path: String, value: String, type: Class<T>): T {
            val wrapped = value.substringBefore('.')
            val aes =
                keys.getOrPut(wrapped) {
                    rsa().run {
                        init(Cipher.DECRYPT_MODE, privateKey, oaep())
                        doFinal(decode(wrapped))
                    }
                }
            val data = decrypt(aes, path, value.substringAfter('.'))
            return try {
                json.fromJson(data.decodeToString(), type)
            } finally {
                data.fill(0)
            }
        }
        try {
            for (chat in account.chats) {
                val card = chat.sealedCard ?: continue
                chat.offered = read(account.uid + "/" + chat.id + "/card", card, Card::class.java)
                chat.sealedCard = null
            }
            for (chat in account.chats) {
                val note = chat.sealedNote ?: continue
                val words = read(account.uid + "/" + chat.id + "/note", note, Header::class.java)
                chat.note = words.title
                chat.nick = words.alias
                if (words.draft.isNotEmpty())
                    json.fromJson(words.draft, SealedCard::class.java).let {
                        chat.photo = it.photo
                        chat.past.addAll(it.past)
                    }
                chat.sealedNote = null
                // It arrived locked, where nobody could see that it changes nothing.
                chat.offered?.let {
                    if (it.name == chat.name && (it.nameOnly || it.photo == chat.photo))
                        chat.offered = null
                }
            }
            for (chat in account.chats) for (topic in chat.topics) {
                if (!chat.hidden && !topic.hidden) continue
                val prefix = account.uid + "/" + chat.id
                val h =
                    read(
                        prefix + "/topic/" + topic.id,
                        checkNotNull(topic.sealedTitle),
                        Header::class.java,
                    )
                topic.title = h.title
                topic.alias = h.alias
                topic.draft = h.draft
                topic.replying = h.reply
                topic.sealedTitle = null
                for (post in topic.posts) {
                    if (post.recalled) continue
                    val b =
                        read(
                            prefix + "/post/" + post.id,
                            checkNotNull(post.sealedBody),
                            Body::class.java,
                        )
                    post.text = b.text
                    post.file = b.file
                    post.voice = b.voice
                    post.sealedBody = null
                }
            }
        } finally {
            keys.values.forEach { it.fill(0) }
        }
    }
}
