package messaging.client

import java.security.*
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal fun decode(value: String) = Base64.getUrlDecoder().decode(value)

internal fun digest(data: ByteArray) =
    MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

internal class SigningKey(val pub: String, val secret: String) {
    companion object {
        fun generate(): SigningKey {
            val pair =
                KeyPairGenerator.getInstance("EC")
                    .apply { initialize(ECGenParameterSpec("secp256r1")) }
                    .generateKeyPair()
            return SigningKey(encode(pair.public.encoded), encode(pair.private.encoded))
        }

        fun verify(publicKey: String, text: String, signature: String): Boolean =
            runCatching {
                    val bytes = decode(publicKey)
                    val pk =
                        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
                            as ECPublicKey
                    require(
                        pk.params.curve.field.fieldSize == 256 &&
                            bytes.size == 91 &&
                            encode(pk.encoded) == publicKey
                    )
                    Signature.getInstance("SHA256withECDSA").run {
                        initVerify(pk)
                        update(text.encodeToByteArray())
                        verify(decode(signature))
                    }
                }
                .getOrDefault(false)
    }

    fun sign(text: String): String {
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(decode(secret)))
        return Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(text.encodeToByteArray())
            encode(sign())
        }
    }

    val id
        get() = digest(decode(pub))

    fun card(session: String, sender: String, label: String): String {
        val name = encode(label.encodeToByteArray())
        val proof = sign("Sprigs/profile/v2/$session/$sender/$name")
        return "sp2.$pub.$proof.$name"
    }
}

internal fun checkCard(card: String, session: String, sender: String): Pair<String, String> {
    val p = card.split('.')
    require(p.size == 4 && p.first() == "sp2")
    require(SigningKey.verify(p[1], "Sprigs/profile/v2/$session/$sender/" + p[3], p[2]))
    val name = decode(p[3]).decodeToString(throwOnInvalidSequence = true)
    require(name.isNotBlank() && name.length <= 40 && name.none { it.isISOControl() })
    return p[1] to name
}

// A transfer archive is an encrypted, point-in-time device move, never a live second writer.
class Transfer(val file: ByteArray, val recovery: String)

internal object Archive {
    private val prefix = "SPRIGS1".encodeToByteArray()

    fun seal(account: Account): Transfer {
        val key = random(32)
        val nonce = random(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(prefix)
        val bytes = json.toJson(account).encodeToByteArray()
        try {
            return Transfer(prefix + nonce + cipher.doFinal(bytes), encode(key))
        } finally {
            bytes.fill(0)
            key.fill(0)
        }
    }

    fun open(bytes: ByteArray, recovery: String): Account {
        require(
            bytes.size in 36..(64 * 1024 * 1024) && bytes.copyOfRange(0, 7).contentEquals(prefix)
        )
        val key = decode(recovery.trim())
        require(key.size == 32 && encode(key) == recovery.trim())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, bytes, 7, 12),
        )
        key.fill(0)
        cipher.updateAAD(prefix)
        val plain = cipher.doFinal(bytes, 19, bytes.size - 19)
        try {
            val account = json.fromJson(plain.decodeToString(), Account::class.java)
            require(account.version == 1 && account.name.isNotBlank())
            val signing = checkNotNull(account.signing)
            val nonce = encode(random(32))
            require(SigningKey.verify(signing.pub, nonce, signing.sign(nonce)))
            return account
        } finally {
            plain.fill(0)
        }
    }
}
