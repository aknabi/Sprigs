package messaging.android

import android.database.sqlite.SQLiteDatabase
import java.io.File
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EncryptedPagesTest {
    @Test fun changesShrinkRestartAndCorruption() {
        val file = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "pages.sqlite")
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = EncryptedPages(file, key)
        assertNull(store.read())
        val content = ByteArray(42000) { (it % 59).toByte() }
        store.write(content)
        content[17777] = 100
        store.write(content)
        assertArrayEquals(content, EncryptedPages(file, key).read())
        store.write(content.copyOf(100))
        assertArrayEquals(content.copyOf(100), store.read())
        SQLiteDatabase.openOrCreateDatabase(file, null).use {
            it.execSQL("UPDATE pages SET body=(SELECT body FROM pages WHERE n=0) WHERE n=1")
        }
        assertTrue(runCatching { store.read() }.isFailure)
    }
}
