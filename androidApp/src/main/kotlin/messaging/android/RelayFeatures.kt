package messaging.android

import android.app.NotificationManager
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import messaging.client.RelayReport
import org.unifiedpush.android.connector.UnifiedPush

@Composable
internal fun RelayFeatures(vm: ClientModel, origin: String, active: Boolean) {
    val context = LocalContext.current
    val enabled =
        Delivery.enabled(context) &&
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    val provider = if (enabled && active) Push.choice(context) else ""
    key(vm.profile, origin, active, provider) {
        var checking by remember { mutableStateOf(true) }
        var expanded by remember { mutableStateOf(false) }
        var report by remember { mutableStateOf<RelayReport?>(null) }
        LaunchedEffect(checking) {
            if (checking) {
                report = vm.report(origin, provider)
                checking = false
            }
        }
        val info = report
        if (checking) Small(stringResource(R.string.feature_check))
        else if (info == null) {
            Small(stringResource(R.string.feature_unknown))
            TextButton({ checking = true }) { Text(stringResource(R.string.check_relay)) }
        } else {
            PushSummary(info, enabled, provider)
            if (provider.isNotEmpty() && provider in info.push && provider != info.registered)
                TextButton({ checking = true }) { Text(stringResource(R.string.check_relay)) }
            val shared = info.directory == "shared" && info.peers.isNotEmpty()
            Small(
                stringResource(
                    when {
                        info.directory == "off" -> R.string.feature_off
                        info.directory == "stale" -> R.string.handle_unavailable
                        shared -> R.string.find_shared
                        else -> R.string.find_local
                    }
                )
            )
            Small(
                stringResource(
                    if (shared && info.federated) R.string.feature_federated
                    else R.string.feature_chat
                )
            )
            val starter = BuildConfig.DEFAULT_RELAY
            if (shared && starter.startsWith("https://") && origin.trimEnd('/') != starter)
                Small(
                    stringResource(
                        if (info.lists(starter)) R.string.feature_includes
                        else R.string.feature_excludes,
                        starter,
                    )
                )
            if (shared) {
                TextButton({ expanded = !expanded }) {
                    Text(
                        stringResource(
                            if (expanded) R.string.feature_hide else R.string.feature_peers
                        )
                    )
                }
                if (expanded) info.peers.forEach { Small(it) }
            }
        }
    }
}

@Composable
private fun PushSummary(info: RelayReport, enabled: Boolean, provider: String) {
    val context = LocalContext.current
    val available =
        remember(info) {
            buildList {
                if ("fcm" in info.push && FirebaseSupport.available(context)) add("Firebase")
                if ("unified" in info.push && UnifiedPush.getDistributors(context).isNotEmpty())
                    add("UnifiedPush")
            }
        }
    val offered = available.joinToString(" / ")
    val text =
        when {
            "simulated" in info.push -> R.string.feature_simulated
            "unified" in info.push && available.isEmpty() -> R.string.feature_distributor
            available.isEmpty() -> R.string.feature_none
            !enabled -> R.string.feature_disabled
            provider.isNotEmpty() && provider == info.registered -> R.string.feature_registered
            provider.isNotEmpty() && provider in info.push -> R.string.feature_unconfirmed
            else -> R.string.feature_available
        }
    Small(stringResource(text, offered))
    if (enabled && (provider.isEmpty() || provider != info.registered))
        Small(stringResource(R.string.periodic))
}
