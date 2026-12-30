package messaging.android

import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import java.io.File
import java.security.SecureRandom

/**
 * Independent profiles on one device. Each ID names its own encrypted store, Keystore key, alert
 * windows and push address. The first two IDs are the file names earlier releases already used, so
 * existing personal and work profiles open in place.
 */
internal object Profiles {
    const val PERSONAL = "account"
    const val WORK = "work"
    const val LIMIT = 8
    const val EXTRA = "messaging.android.PROFILE"
    /** An alias of the inbox that only this app can start. See [ClientModel.incoming]. */
    private const val ALERTS = "messaging.android.AlertLinks"
    private val format = Regex("account|work|[a-f0-9]{16}")

    fun valid(id: String) = format.matches(id)

    fun list(c: Context): List<String> {
        val prefs = Delivery.prefs(c)
        val saved = prefs.getString("profiles", null)
        if (saved != null)
            return saved.split(',').filter(::valid).distinct().ifEmpty { listOf(PERSONAL) }
        val work =
            prefs.getBoolean("work", false) || File(c.noBackupFilesDir, "$WORK.v4.sqlite").exists()
        return if (work) listOf(PERSONAL, WORK) else listOf(PERSONAL)
    }

    fun current(c: Context): String {
        val prefs = Delivery.prefs(c)
        val known = list(c)
        val id =
            prefs.getString("profile", null)
                ?: if (prefs.getBoolean("work", false)) WORK else PERSONAL
        return if (id in known) id else known.first()
    }

    /** Also keeps the old switch in step, so the previous release opens the same profile. */
    fun select(c: Context, id: String) {
        require(valid(id))
        val known = list(c)
        check(id in known || known.size < LIMIT)
        Delivery.prefs(c).edit(commit = true) {
            if (id !in known) putString("profiles", (known + id).joinToString(","))
            putString("profile", id)
            putBoolean("work", id == WORK)
        }
    }

    fun remove(c: Context, id: String) {
        val left = list(c) - id
        Delivery.prefs(c).edit(commit = true) {
            putString("profiles", left.joinToString(","))
            putString("profile", left.firstOrNull() ?: PERSONAL)
            putBoolean("work", left.firstOrNull() == WORK)
        }
    }

    fun newID() =
        ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** Earlier releases marked pending push removal with the old switch's value. */
    fun pushField(id: String) =
        "remove." +
            when (id) {
                PERSONAL -> "false"
                WORK -> "true"
                else -> id
            }

    /** Opens the inbox at the profile an alert belongs to. */
    fun alert(c: Context, id: String): Intent =
        Intent().setClassName(c, ALERTS).putExtra(EXTRA, id)

    /**
     * The profile named by one of our own alerts. Any app can start the inbox itself and add
     * extras, so those are never read. The system sets the component, and refuses the alias to
     * other apps.
     */
    fun ofAlert(intent: Intent): String? =
        if (intent.component?.className == ALERTS) intent.getStringExtra(EXTRA) else null

    /** UnifiedPush gives every instance its own address. Keep the original one for personal. */
    fun pushInstance(id: String) = if (id == PERSONAL) "default" else id

    fun ofPushInstance(instance: String) = if (instance == "default") PERSONAL else instance

    /** Notifications of the first profile keep their original identity without a tag. */
    fun tag(id: String) = if (id == PERSONAL) null else id
}
