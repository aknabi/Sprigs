package messaging.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.database.sqlite.SQLiteDatabase
import java.security.MessageDigest
import java.nio.ByteBuffer
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import messaging.client.Vault

internal interface ProfileVault : Vault {
    fun erase()
}

/** Ends every use of a profile that was erased. A later save would otherwise recreate its file. */
internal class ClosableVault(private val vault: Vault) : Vault {
    private var closed = false

    @Synchronized
    fun close() {
        closed = true
    }

    @Synchronized
    override fun load(): ByteArray? {
        check(!closed)
        return vault.load()
    }

    @Synchronized
    override fun save(bytes: ByteArray) {
        check(!closed)
        vault.save(bytes)
    }
}

/** Installation-local encrypted storage, excluded from Android backup and device transfer. */
internal class DeviceVault(
    context: Context,
    profile: String = Profiles.PERSONAL,
    purpose: String = "",
) : ProfileVault {
    init {
        require(Profiles.valid(profile))
    }

    private val name = purpose + profile
    private val file = File(context.noBackupFilesDir, "$name.v4.sqlite")
    private val legacy = File(context.noBackupFilesDir, "$name.v1")
    private val alias = "sprigs.$name.v4"
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)
            ?: run {
                check(
                    !file.exists()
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

    private fun store(): EncryptedPages {
        check(!legacy.exists() && !File(legacy.path + ".bak").exists()) {
            "Use a separate profile for 0.4"
        }
        return EncryptedPages(file, key)
    }

    override fun load(): ByteArray? {
        if (!file.exists() && !legacy.exists() && !File(legacy.path + ".bak").exists()) return null
        return store().read()
    }

    override fun save(bytes: ByteArray) {
        try {
            store().write(bytes)
        } finally {
            bytes.fill(0)
        }
    }

    /**
     * A file that can't be deleted keeps its key, so the profile still opens. Once the key is gone,
     * whatever the storage retains of the file is unreadable.
     */
    override fun erase() {
        SQLiteDatabase.deleteDatabase(file)
        check(!file.exists())
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
    }
}

/** Encrypted pages, including the length and digest manifest. Page 0 authenticates the
 * complete ordered set. The caller serializes access across workers and UI sessions. */
internal class EncryptedPages(private val file: File, private val key: SecretKey) {
    private val size = 16384

    private fun open(): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, null).apply {
        execSQL("CREATE TABLE IF NOT EXISTS pages (n INTEGER PRIMARY KEY, body BLOB NOT NULL)")
    }

    private fun aad(n: Int) = "sprigs/pages/4/$n".encodeToByteArray()

    private fun seal(n: Int, bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad(n))
        check(cipher.iv.size == 12)
        return cipher.iv + cipher.doFinal(bytes)
    }

    private fun unseal(n: Int, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(aad(n))
        return cipher.doFinal(data, 12, data.size - 12)
    }

    fun read(): ByteArray? {
        if (!file.exists()) return null
        open().use { db ->
            db.rawQuery("SELECT n,body FROM pages ORDER BY n", null).use { rows ->
                check(rows.moveToFirst() && rows.getInt(0) == 0)
                val manifest = ByteBuffer.wrap(unseal(0, rows.getBlob(1)))
                val length = manifest.int
                require(length >= 0 && (length.toLong() + size - 1) / size * 32 == manifest.remaining().toLong())
                val result = ByteArray(length)
                val sha = MessageDigest.getInstance("SHA-256")
                var n = 0
                while (manifest.hasRemaining()) {
                    val start = n * size
                    n++
                    check(rows.moveToNext() && rows.getInt(0) == n)
                    val page = unseal(n, rows.getBlob(1))
                    check(page.size == minOf(size, length - start))
                    check(MessageDigest.isEqual(sha.digest(page), ByteArray(32).also { manifest.get(it) }))
                    page.copyInto(result, start)
                    page.fill(0)
                }
                check(!rows.moveToNext())
                return result
            }
        }
    }

    fun write(data: ByteArray) {
        val count = if (data.isEmpty()) 0 else (data.size - 1) / size + 1
        val manifest = ByteBuffer.allocate(4 + count * 32).putInt(data.size)
        val sha = MessageDigest.getInstance("SHA-256")
        open().use { db ->
            db.beginTransaction()
            try {
                val previous = db.rawQuery("SELECT body FROM pages WHERE n=0", null).use {
                    if (it.moveToFirst()) ByteBuffer.wrap(unseal(0, it.getBlob(0))).apply { int } else null
                }
                fun put(n: Int, bytes: ByteArray) {
                    db.execSQL("INSERT OR REPLACE INTO pages VALUES(?,?)", arrayOf(n, seal(n, bytes)))
                }
                for (n in 1..count) {
                    val page = data.copyOfRange((n - 1) * size, minOf(n * size, data.size))
                    val hash = sha.digest(page)
                    manifest.put(hash)
                    if (previous == null || !previous.hasRemaining() ||
                        !MessageDigest.isEqual(hash, ByteArray(32).also { previous.get(it) })) put(n, page)
                    page.fill(0)
                }
                db.delete("pages", "n>?", arrayOf(count.toString()))
                put(0, manifest.array())
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }
}
