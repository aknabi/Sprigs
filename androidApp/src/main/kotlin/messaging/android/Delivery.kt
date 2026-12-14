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

    fun get(context: Context, work: Boolean) =
        managers.getOrPut(work) {
            Messenger(
                DeviceVault(context.applicationContext, work),
                defaultRelay = BuildConfig.DEFAULT_RELAY,
            )
        }

    fun prefs(context: Context) = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)

    fun enabled(c: Context) = prefs(c).getBoolean("delivery", false)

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
        if (!on) ctx.getSystemService(NotificationManager::class.java).cancel(300)
    }
}

class DeliveryJob : JobService() {
    private var current: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        current =
            CoroutineScope(Dispatchers.Main).launch {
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
                        engine.sync()
                        val after = engine.view()
                        retry = after.offline
                        if (
                            Delivery.foreground ||
                                !Delivery.enabled(this@DeliveryJob) ||
                                after.newAlertSince(before, "", "") == null
                        )
                            return@withContext
                        val total =
                            after.chats.sumOf {
                                it.topics.filter { t -> !t.muted }.sumOf { t -> t.unread }
                            }
                        if (total == 0) return@withContext
                        val mgr = getSystemService(NotificationManager::class.java)
                        if (!mgr.areNotificationsEnabled()) return@withContext
                        mgr.createNotificationChannel(
                            NotificationChannel(
                                "incoming",
                                getString(R.string.alerts),
                                NotificationManager.IMPORTANCE_DEFAULT,
                            )
                        )
                        val tap =
                            PendingIntent.getActivity(
                                this@DeliveryJob,
                                0,
                                Intent(this@DeliveryJob, MainActivity::class.java),
                                PendingIntent.FLAG_IMMUTABLE,
                            )
                        val alert =
                            Notification.Builder(this@DeliveryJob, "incoming")
                                .setSmallIcon(R.drawable.mark)
                                .setContentTitle(getString(R.string.product_name))
                                .setContentText(getString(R.string.alert_body))
                                .setAutoCancel(true)
                                .setNumber(total)
                                .setVisibility(Notification.VISIBILITY_SECRET)
                                .setContentIntent(tap)
                                .build()
                        if (
                            Build.VERSION.SDK_INT < 33 ||
                                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                                    android.content.pm.PackageManager.PERMISSION_GRANTED
                        )
                            mgr.notify(300, alert)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    retry = true
                }
                jobFinished(params, retry)
            }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        current?.cancel()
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
}
