package messaging.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import messaging.client.Vault

/** Installation-local encrypted storage, excluded from Android backup and device transfer. */
internal class DeviceVault(context: Context, work: Boolean = false, purpose: String = "") : Vault {
    private val file =
        AtomicFile(File(context.noBackupFilesDir, purpose + if (work) "work.v1" else "account.v1"))
    private val alias = purpose + if (work) "messaging.work.v1" else "messaging.device.v1"
    private val prefix = byteArrayOf(0x53, 0x50, 1)
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)
            ?: run {
                check(
                    !file.baseFile.exists()
                ) // Never silently replace a lost key for an existing account.
                val spec =
                    KeyGenParameterSpec.Builder(
                            alias,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
                KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                    .apply { init(spec) }
                    .generateKey()
            }
    }

    override fun load(): ByteArray? {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        val data = file.readFully()
        require(data.size >= 31 && data.copyOfRange(0, 3).contentEquals(prefix))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 3, 12))
        cipher.updateAAD(prefix)
        return cipher.doFinal(data, 15, data.size - 15)
    }

    override fun save(bytes: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(prefix)
        check(cipher.iv.size == 12)
        val protected =
            try {
                cipher.doFinal(bytes)
            } finally {
                bytes.fill(0)
            }
        val out = file.startWrite()
        try {
            out.write(prefix)
            out.write(cipher.iv)
            out.write(protected)
            out.fd.sync()
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
}
