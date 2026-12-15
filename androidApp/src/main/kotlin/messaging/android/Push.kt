package messaging.android

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import kotlinx.coroutines.*
import messaging.client.*
import org.unifiedpush.android.connector.*
import org.unifiedpush.android.connector.data.*

class EndAlertsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Delivery.endAll(this)
        finish()
    }
}

// A notification provider has no authority to display alerts. Ignore its payload.
class UnifiedWake : PushService() {
    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) =
        Push.token(this, "unified", endpoint.url)

    override fun onMessage(message: PushMessage, instance: String) {
        if (Push.choice(this) == "unified") Delivery.wake(this)
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) =
        Push.failed(this, "unified")

    override fun onUnregistered(instance: String) = Push.failed(this, "unified")
}

internal object Push {
    var provider by mutableStateOf("")
    var ready by mutableStateOf(false)

    private data class Renewal(val origins: Set<String>, val after: Long)

    private val next = mutableMapOf<Boolean, Renewal>()

    private fun scope() = CoroutineScope(Delivery.worker)

    fun choice(c: Context) = Delivery.prefs(c).getString("provider", "").orEmpty()

    private fun store(c: Context) = DeviceVault(c, false, "endpoint.")

    fun start(c: Context) {
        if (!Delivery.enabled(c)) return
        provider = choice(c)
        when (provider) {
            "unified" -> runCatching { UnifiedPush.register(c) }.onFailure { failed(c, "unified") }
            "fcm" -> FirebaseSupport.start(c)
            else ->
                if (FirebaseSupport.available(c) && !Delivery.prefs(c).contains("provider"))
                    choose(c, "fcm")
        }
    }

    fun choose(context: Context, value: String, distributor: String? = null) {
        val c = context.applicationContext
        val old = choice(c)
        Delivery.prefs(c).edit {
            putString("provider", value)
            putBoolean("remove.false", true)
            putBoolean("remove.true", true)
        }
        provider = value
        ready = false
        if (old == "unified" && value != "unified") runCatching { UnifiedPush.unregister(c) }
        if (old == "fcm" && value != "fcm") FirebaseSupport.stop(c)
        scope().launch {
            next.clear()
            runCatching { store(c).save(byteArrayOf()) }
            for (work in listOf(false, true)) runCatching {
                refresh(c, Delivery.get(c, work), work)
            }
        }
        if (distributor != null) UnifiedPush.saveDistributor(c, distributor)
        if (value.isNotEmpty()) start(c)
    }

    fun failed(c: Context, source: String) {
        if (choice(c) == source) ready = false
    }

    fun token(context: Context, source: String, value: String) {
        val c = context.applicationContext
        if (value.length !in 1..2048) return
        scope().launch {
            if (choice(c) != source || !Delivery.enabled(c)) return@launch
            runCatching {
                    store(c).save((source + "\n" + value).encodeToByteArray())
                    next.clear()
                    val work = Delivery.prefs(c).getBoolean("work", false)
                    refresh(c, Delivery.get(c, work), work)
                }
                .onFailure { failed(c, source) }
        }
    }

    // Called only on Delivery.worker. A provider failure never pauses ordinary messaging.
    fun refresh(c: Context, engine: Messenger, work: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val prefs = Delivery.prefs(c)
        val field = "remove." + work
        val name = choice(c)
        if (name.isEmpty() && !prefs.getBoolean(field, false)) return
        // An added or resumed relay cannot inherit the previous set's hour-long delay.
        val origins = engine.pushOrigins
        val last = next[work]
        if (last != null && now < last.after && origins == last.origins) return
        next[work] = Renewal(origins, now + 60000)
        val ok =
            runCatching {
                    val target = store(c).load()?.decodeToString().orEmpty()
                    val register =
                        name.isNotEmpty() && Delivery.enabled(c) && target.startsWith(name + "\n")
                    if (!register && !prefs.getBoolean(field, false)) return
                    if (
                        !engine.registerPush(
                            if (register) name else null,
                            target.substringAfter('\n'),
                            replacing = prefs.getBoolean(field, false),
                        )
                    )
                        return@runCatching false
                    prefs.edit { remove(field) }
                    register
                }
                .getOrDefault(false)
        if (ok) next[work] = Renewal(origins, now + 3600000)
        if (work == prefs.getBoolean("work", false)) ready = ok
    }
}

@Composable
internal fun PushChoices() {
    val c = LocalContext.current
    val choices = remember { UnifiedPush.getDistributors(c) }
    val google = remember { FirebaseSupport.available(c) }
    var show by remember { mutableStateOf(false) }
    if (google || choices.isNotEmpty()) {
        val provider = Push.provider
        val label =
            when (provider) {
                "unified" -> "UnifiedPush"
                "fcm" -> "Firebase"
                else -> stringResource(R.string.periodic)
            }
        TextButton({ show = true }) { Text(stringResource(R.string.delivery_method, label)) }
        if (provider.isNotEmpty())
            Small(
                stringResource(if (Push.ready) R.string.feature_review else R.string.push_fallback)
            )
        if (show)
            AlertDialog(
                onDismissRequest = { show = false },
                title = { Text(stringResource(R.string.method)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Small(stringResource(R.string.push_disclosure))
                        TextButton({
                            Push.choose(c, "")
                            show = false
                        }) {
                            Text(stringResource(R.string.periodic))
                        }
                        if (google)
                            TextButton({
                                Push.choose(c, "fcm")
                                show = false
                            }) {
                                Text("Firebase")
                            }
                        for (d in choices) TextButton({
                            Push.choose(c, "unified", d)
                            show = false
                        }) {
                            Text("UnifiedPush · " + d)
                        }
                    }
                },
                confirmButton = {},
            )
    }
}

@Composable
internal fun EndAlerts() {
    val c = LocalContext.current
    TextButton(onClick = { Delivery.endAll(c) }) { Text(stringResource(R.string.stop_timers)) }
}

@Composable
internal fun TimerOption(vm: ClientModel, c: Chat, t: Topic?) {
    val ctx = LocalContext.current
    val until = t?.alertUntil ?: c.alertUntil
    var now by remember(until) { mutableLongStateOf(System.currentTimeMillis()) }
    var show by remember(c.id, t?.id) { mutableStateOf(false) }
    LaunchedEffect(until) {
        while (until > now) {
            delay(minOf(30000, until - now))
            now = System.currentTimeMillis()
        }
    }
    val title = stringResource(if (t == null) R.string.timer_chat else R.string.timer_topic)
    if (until > now) {
        Small(
            stringResource(
                R.string.until,
                title,
                android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date(until)),
            )
        )
        Option(R.string.timer_off) { vm.perform { temporaryAlerts(c.id, t?.id, 0) } }
    } else {
        TextButton({ show = true }) { Text(title) }
    }
    if (show)
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (
                        !Delivery.enabled(ctx) ||
                            !ctx.getSystemService(android.app.NotificationManager::class.java)
                                .areNotificationsEnabled()
                    ) {
                        Small(stringResource(R.string.alert_first))
                    } else {
                        Small(stringResource(R.string.timer_info))
                        for (h in listOf(1, 4, 12, 24)) TextButton({
                            show = false
                            val epoch = Delivery.prefs(ctx).getLong("alertEpoch", 0)
                            vm.perform { temporaryAlerts(c.id, t?.id, h, epoch) }
                        }) {
                            Text(
                                androidx.compose.ui.res.pluralStringResource(
                                    R.plurals.alert_hours,
                                    h,
                                    h,
                                )
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton({ show = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
}
