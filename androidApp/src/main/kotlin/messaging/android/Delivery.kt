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
    private val managers = mutableMapOf<Boolean, Messenger>()

    fun get(source: Context, work: Boolean): Messenger {
        val context = source.applicationContext
        return managers.getOrPut(work) {
            Messenger(
                DeviceVault(context.applicationContext, work),
                defaultRelay = BuildConfig.DEFAULT_RELAY,
                alerts =
                    AlertWindows(
                        DeviceVault(context.applicationContext, work, "windows."),
                        epoch = { prefs(context.applicationContext).getLong("alertEpoch", 0) },
                        elapsed = android.os.SystemClock::elapsedRealtime,
                        boot = {
                            android.provider.Settings.Global.getInt(
                                context.applicationContext.contentResolver,
                                android.provider.Settings.Global.BOOT_COUNT,
                                -1,
                            )
                        },
                        clearPosted = { clearTemporary(context.applicationContext) },
                        cancelEverywhere = { endAll(context.applicationContext) },
                    ),
            )
        }
    }

    fun prefs(context: Context) = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)

    fun enabled(c: Context) = prefs(c).getBoolean("delivery", false)

    fun clearTemporary(c: Context) = c.getSystemService(NotificationManager::class.java).cancel(301)

    // Serialized with the final permission check, never behind a network poll.
    @Synchronized
    fun endAll(c: Context) {
        val preferences = prefs(c)
        preferences.edit(commit = true) {
            putLong("alertEpoch", preferences.getLong("alertEpoch", 0) + 1)
        }
        clearTemporary(c)
    }

    fun wake(c: Context) {
        if (!enabled(c)) return
        val scheduler = c.getSystemService(JobScheduler::class.java)
        // Enqueue hints. Replacing a running job could cancel it between ACK and display.
        scheduler.enqueue(
            JobInfo.Builder(302, ComponentName(c, DeliveryJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setOverrideDeadline(5000L)
                .build(),
            JobWorkItem(Intent()),
        )
    }

    @Synchronized
    fun notify(c: Context, decision: DeliveryDecision) {
        if (foreground || !enabled(c)) return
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
                        0,
                        Intent(c, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    )
                )
        channels(c)
        if (decision.ordinaryCount > 0) {
            mgr.notify(300, build("incoming").setNumber(decision.ordinaryCount).build())
        }
        if (decision.temporaryMillis() > 0) {
            val remaining = decision.temporaryMillis()
            if (remaining > 0 && !foreground)
                mgr.notify(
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
            endAll(ctx)
            ctx.getSystemService(NotificationManager::class.java).cancel(300)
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
                            if (Delivery.foreground || !Delivery.enabled(this@DeliveryJob))
                                return@withContext
                            val engine =
                                Delivery.get(
                                    this@DeliveryJob,
                                    Delivery.prefs(this@DeliveryJob).getBoolean("work", false),
                                )
                            val before = engine.view()
                            if (before.name.isBlank() || before.access != Access.NORMAL)
                                return@withContext
                            val decision = engine.syncForAlerts()
                            retry = engine.view().offline
                            if (isActive) Delivery.notify(this@DeliveryJob, decision)
                            Push.refresh(
                                this@DeliveryJob,
                                engine,
                                Delivery.prefs(this@DeliveryJob).getBoolean("work", false),
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        retry = true
                    }
                    if (retry || !push) {
                        jobs.remove(params.jobId)
                        jobFinished(params, retry)
                        return@launch
                    }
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
