package messaging.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal enum class PhotoPolicy(val label: Int) {
    AUTOMATIC(R.string.photo_automatic),
    WIFI(R.string.photo_wifi),
    MANUAL(R.string.photo_manual);

    fun allows(wifi: Boolean) = this == AUTOMATIC || (this == WIFI && wifi)
}

/** A device preference. No list of networks, people or profiles is recorded. */
internal class PhotoDownloads(context: Context) {
    private val prefs = Delivery.prefs(context)
    private val network = context.getSystemService(ConnectivityManager::class.java)
    var policy by mutableStateOf(
        PhotoPolicy.entries.find { it.name == prefs.getString("photoDownloads", null) }
            ?: PhotoPolicy.AUTOMATIC
    )
        private set
    private var wifi by mutableStateOf(false)
    val automatic get() = policy.allows(wifi)

    fun choose(mode: PhotoPolicy) {
        policy = mode
        prefs.edit().putString("photoDownloads", mode.name).apply()
    }

    private fun currentWifi(): Boolean {
        val link = network.activeNetwork ?: return false
        val caps = network.getNetworkCapabilities(link) ?: return false
        return caps.isWifi()
    }

    private fun NetworkCapabilities.isWifi() =
        hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)

    // Recheck the real route after waiting for another photo or the session worker.
    fun canStart() = policy.allows(policy == PhotoPolicy.WIFI && currentWifi())

    @Composable
    fun ObserveNetwork() {
        if (policy != PhotoPolicy.WIFI) return
        DisposableEffect(this) {
            var watching = true
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(link: Network, caps: NetworkCapabilities) {
                    if (watching) wifi = caps.isWifi()
                }

                override fun onLost(link: Network) {
                    if (watching) wifi = false
                }
            }
            val registered = try {
                network.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
                true
            } catch (_: RuntimeException) {
                false
            }
            wifi = registered && currentWifi()
            onDispose {
                watching = false
                if (registered) network.unregisterNetworkCallback(callback)
                wifi = false
            }
        }
    }
}

@Composable
internal fun PhotoDownloadOption(downloads: PhotoDownloads) {
    var showing by remember { mutableStateOf(false) }
    Option(R.string.photo_downloads) { showing = true }
    if (!showing) return
    AlertDialog(
        onDismissRequest = { showing = false },
        title = { Text(stringResource(R.string.photo_downloads)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Text(stringResource(R.string.photo_download_info))
                for (mode in PhotoPolicy.entries) {
                    val chosen = mode == downloads.policy
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .selectable(chosen, role = Role.RadioButton) { downloads.choose(mode) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(chosen, null)
                        Text(stringResource(mode.label))
                    }
                }
            }
        },
        confirmButton = {
            TextButton({ showing = false }) { Text(stringResource(R.string.close)) }
        },
    )
}
