package messaging.android

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Only these events may enter the in-memory report. No timestamps, identifiers or free text. */
internal enum class NavigationEvent {
    FOREGROUND, BACKGROUND, INBOX, ROW_TAP, UNREAD_TAP, TOPIC_TAP,
    SELECTION, CONVERSATION, COMPOSER_READY
}

internal class NavigationReport {
    var enabled by mutableStateOf(false)
        private set
    private val events = mutableStateListOf<NavigationEvent>()

    fun setRecording(record: Boolean) {
        enabled = record
        events.clear()
    }

    fun record(event: NavigationEvent) {
        if (!enabled) return
        if (events.size == 64) events.removeAt(0)
        events.add(event)
    }

    fun preview(): String = if (!enabled) "" else buildString {
        appendLine("Sprigs Android ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("Android API ${Build.VERSION.SDK_INT}")
        events.forEach { appendLine(it.name) }
    }
}

@Composable
internal fun NavigationReportOption(report: NavigationReport) {
    var showing by remember { mutableStateOf(false) }
    Option(R.string.navigation_report) { showing = true }
    if (!showing) return
    val context = LocalContext.current
    val preview = report.preview()
    AlertDialog(
        onDismissRequest = { showing = false },
        title = { Text(stringResource(R.string.navigation_report)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.navigation_scope))
                Secondary(if (report.enabled) R.string.navigation_stop else R.string.navigation_start) {
                    report.setRecording(!report.enabled)
                }
                if (report.enabled) Text(preview, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton({ showing = false }) { Text(stringResource(R.string.close)) }
        },
        dismissButton = {
            if (report.enabled)
                TextButton({
                    // Share exactly the string that was displayed before the chooser opened.
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, preview)
                    }
                    context.startActivity(Intent.createChooser(intent, null))
                }) { Text(stringResource(R.string.navigation_share)) }
        },
    )
}
