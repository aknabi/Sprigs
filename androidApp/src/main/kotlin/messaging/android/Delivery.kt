package messaging.android

import android.Manifest
import android.app.*
import android.app.job.*
import android.content.*
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import messaging.client.*

// Foreground and JobScheduler share the same serialized writer and revision counter.
internal object Delivery {
    val worker = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    @Volatile var foreground = false
    private val managers = mutableMapOf<String, Messenger>()
    private val stores = mutableMapOf<String, List<ClosableVault>>()

    /** Encrypted storage by profile and purpose. Tests replace it and forget open profiles. */
    var vault: (Context, String, String) -> ProfileVault = ::DeviceVault
        set(value) {
            field = value
            managers.clear()
            stores.clear()
        }

    /** Kept files as the service had them. Each opens only with the key in its message. */
    private fun parts(c: Context, profile: String) =
        FolderParts(java.io.File(c.noBackupFilesDir, "kept-$profile"))

    /** Revokes open codes before a removal. Tests replace it. */
    var withdraw: (Messenger) -> List<Long> = Messenger::withdrawInvitations

    fun get(source: Context, profile: String): Messenger {
        val context = source.applicationContext
        // After a refused save it is ahead of its storage, so it is read again.
        if (managers[profile]?.refused == true) reload(profile)
        return managers.getOrPut(profile) {
            val main = ClosableVault(vault(context, profile, ""))
            val windows = ClosableVault(vault(context, profile, "windows."))
            stores[profile] = listOf(main, windows)
            Messenger(
                main,
                kept = parts(context, profile),
                defaultRelay = BuildConfig.DEFAULT_RELAY,
                alerts =
                    AlertWindows(
                        windows,
                        epoch = { prefs(context).getLong("alertEpoch", 0) },
                        elapsed = android.os.SystemClock::elapsedRealtime,
                        boot = {
                            android.provider.Settings.Global.getInt(
                                context.contentResolver,
                                android.provider.Settings.Global.BOOT_COUNT,
                                -1,
                            )
                        },
                        clearPosted = { clearTemporary(context) },
                        cancelEverywhere = { endAll(context) },
                    ),
            )
        }
    }

    /** Read a profile again after a failed save, so memory is never ahead of its storage. */
    fun reload(profile: String) {
        managers.remove(profile)
        stores.remove(profile)?.forEach { it.close() }
    }

    /** Erase one profile. Runs on [worker], after its relay registration was withdrawn. */
    fun erase(source: Context, profile: String) {
        val c = source.applicationContext
        // Whoever still has this client can no longer bring its files back.
        reload(profile)
        Push.forget(c, profile)
        vault(c, profile, "").erase()
        vault(c, profile, "windows.").erase()
        vault(c, profile, "look.").erase()
        parts(c, profile).erase()
        val mgr = c.getSystemService(NotificationManager::class.java)
        for (id in listOf(300, 301)) mgr.cancel(Profiles.tag(profile), id)
        Profiles.remove(c, profile)
    }

    fun prefs(context: Context) = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)

    fun enabled(c: Context) = prefs(c).getBoolean("delivery", false)

    fun clearTemporary(c: Context) {
        val mgr = c.getSystemService(NotificationManager::class.java)
        for (id in Profiles.list(c)) mgr.cancel(Profiles.tag(id), 301)
    }

    // Serialized with the final permission check, never behind a network poll.
    @Synchronized
    fun endAll(c: Context) {
        val preferences = prefs(c)
        preferences.edit(commit = true) {
            putLong("alertEpoch", preferences.getLong("alertEpoch", 0) + 1)
        }
        clearTemporary(c)
    }

    /** Wake one profile only. Syncing all of them would show relays that they belong together. */
    fun wake(c: Context, profile: String? = null) {
        if (!enabled(c)) return
        val scheduler = c.getSystemService(JobScheduler::class.java)
        // Enqueue hints. Replacing a running job could cancel it between ACK and display.
        scheduler.enqueue(
            JobInfo.Builder(302, ComponentName(c, DeliveryJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setOverrideDeadline(5000L)
                .build(),
            JobWorkItem(Intent().putExtra(Profiles.EXTRA, profile)),
        )
    }

    @Synchronized
    fun notify(c: Context, decision: DeliveryDecision, profile: String = Profiles.PERSONAL) {
        val visible = { foreground && profile == Profiles.current(c) }
        if (visible() || !enabled(c)) return
        val mgr = c.getSystemService(NotificationManager::class.java)
        if (!mgr.areNotificationsEnabled()) return
        if (
            Build.VERSION.SDK_INT >= 33 &&
                c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED
        )
            return
        fun build(channel: String) =
            Notification.Builder(c, channel)
                .setSmallIcon(R.drawable.mark)
                .setContentTitle(c.getString(R.string.product_name))
                .setContentText(c.getString(R.string.alert_body))
                .setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setContentIntent(
                    PendingIntent.getActivity(
                        c,
                        profile.hashCode(),
                        Profiles.alert(c, profile),
                        PendingIntent.FLAG_IMMUTABLE,
                    )
                )
        channels(c)
        if (decision.ordinaryCount > 0) {
            mgr.notify(Profiles.tag(profile), 300, build("incoming").setNumber(decision.ordinaryCount).build())
        }
        val remaining = decision.temporaryMillis()
        if (remaining > 0 && !visible()) {
            mgr.notify(
                Profiles.tag(profile),
                301,
                build("temporary").setLocalOnly(true).setTimeoutAfter(remaining).build(),
            )
        }
    }

    fun channels(c: Context) {
        val mgr = c.getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(
                "incoming",
                c.getString(R.string.alerts),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        )
        mgr.createNotificationChannel(
            NotificationChannel(
                    "temporary",
                    c.getString(R.string.temporary),
                    NotificationManager.IMPORTANCE_DEFAULT,
                )
                .apply { setShowBadge(false) }
        )
    }

    /**
     * On [worker]. Looks again when quiet time ends, if something is still waiting to be told. The
     * system may delay this while the device sleeps.
     */
    fun follow(c: Context) {
        if (!enabled(c)) return
        val now = System.currentTimeMillis()
        val due =
            Profiles.list(c)
                .mapNotNull { runCatching { get(c, it).followUp() }.getOrNull() }
                .minOrNull() ?: return
        val wait = maxOf(due - now, 0) + 1000
        c.getSystemService(JobScheduler::class.java)
            .schedule(
                JobInfo.Builder(303, ComponentName(c, DeliveryJob::class.java))
                    .setMinimumLatency(wait)
                    .setOverrideDeadline(wait + 60000)
                    .build()
            )
    }

    fun schedule(ctx: Context, on: Boolean) {
        val scheduler = ctx.getSystemService(JobScheduler::class.java)
        if (on) {
            val info =
                JobInfo.Builder(300, ComponentName(ctx, DeliveryJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(900000L)
                    .setPersisted(true)
                    .build()
            if (scheduler.schedule(info) != JobScheduler.RESULT_SUCCESS) return
        } else scheduler.cancel(300)
        prefs(ctx).edit { putBoolean("delivery", on) }
        if (!on) {
            scheduler.cancel(302)
            scheduler.cancel(303)
            endAll(ctx)
            val mgr = ctx.getSystemService(NotificationManager::class.java)
            for (id in Profiles.list(ctx)) mgr.cancel(Profiles.tag(id), 300)
            Push.choose(ctx, "")
        } else {
            channels(ctx)
            Push.start(ctx)
        }
    }
}

class DeliveryJob : JobService() {
    private val jobs = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        jobs[params.jobId] =
            CoroutineScope(Dispatchers.Main).launch {
                val push = params.jobId == 302
                do {
                    val batch = mutableListOf<JobWorkItem>()
                    if (push) {
                        while (batch.size < 64) batch.add(params.dequeueWork() ?: break)
                        // An empty dequeue with no outstanding work finishes the job.
                        if (batch.isEmpty()) {
                            jobs.remove(params.jobId)
                            return@launch
                        }
                    }
                    var retry = false
                    try {
                        withContext(Delivery.worker) {
                            val c = this@DeliveryJob
                            if (!Delivery.enabled(c)) return@withContext
                            val known = Profiles.list(c)
                            val named = batch.map { it.intent.getStringExtra(Profiles.EXTRA) }
                            val chosen =
                                if (!push || null in named) known
                                else known.filter { it in named }
                            for (profile in chosen) {
                                // The open inbox already syncs its own profile.
                                if (Delivery.foreground && profile == Profiles.current(c)) continue
                                try {
                                    val engine = Delivery.get(c, profile)
                                    val before = engine.view()
                                    if (before.name.isBlank() || before.access != Access.NORMAL)
                                        continue
                                    val decision = engine.syncForAlerts()
                                    if (engine.view().offline) retry = true
                                    if (isActive) Delivery.notify(c, decision, profile)
                                    Push.refresh(c, engine, profile)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    // One damaged or offline profile must not silence the others.
                                    retry = true
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        retry = true
                    }
                    val app = applicationContext
                    if (retry || !push) {
                        jobs.remove(params.jobId)
                        jobFinished(params, retry)
                        // Only now. Scheduling a job again while it runs would stop it.
                        withContext(Delivery.worker) { runCatching { Delivery.follow(app) } }
                        return@launch
                    }
                    withContext(Delivery.worker) { runCatching { Delivery.follow(app) } }
                    for (item in batch) params.completeWork(item)
                } while (isActive)
            }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        return true
    }
}

@Composable
internal fun Alerts() {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(Delivery.enabled(ctx)) }
    fun set(value: Boolean) {
        Delivery.schedule(ctx, value)
        enabled = Delivery.enabled(ctx)
    }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { set(it) }
    ListItem(
        headlineContent = { Text(stringResource(R.string.alerts)) },
        supportingContent = { Small(stringResource(R.string.alert_hint)) },
        trailingContent = {
            Switch(
                enabled,
                {
                    if (it && Build.VERSION.SDK_INT >= 33)
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else set(it)
                },
            )
        },
    )
    if (enabled) PushChoices()
}
