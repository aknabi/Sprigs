package messaging.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import messaging.relay.PeerView
import messaging.relay.RelayPeer

internal class LabModel : ViewModel() {
    var open by mutableStateOf(false)
    var setup by mutableStateOf("")
    var topic by mutableStateOf("")
    var draft by mutableStateOf("")
    var state by mutableStateOf<PeerView?>(null)
    var busy by mutableStateOf(false)
    var failed by mutableStateOf(false)
    private var peer: RelayPeer? = null

    fun connect() {
        if (busy || peer != null) return
        val code = setup
        run { RelayPeer(code).also { peer = it; it.sync() } }
        setup = ""
    }

    fun sync() = run { peer?.sync() }
    fun approve() = run { peer?.approve() }
    fun send() {
        val content = draft
        val label = topic.trim()
        run { peer?.send(label, content) }
    }

    fun reset() {
        if (busy) return
        peer = null
        state = null
        setup = ""
        topic = ""
        draft = ""
        failed = false
    }

    private fun run(action: () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        viewModelScope.launch {
            val initialDraft = draft
            val before = state?.messages?.count { it.outgoing } ?: 0
            try {
                withContext(Dispatchers.IO) { action() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true // Do not surface exceptions containing HTTP details.
            } finally {
                val current = peer?.view()
                state = current
                if ((current?.messages?.count { it.outgoing } ?: 0) > before && draft == initialDraft) draft = ""
                busy = false
            }
        }
    }
}

@Composable
internal fun WithRelayLab(content: @Composable ((() -> Unit)?) -> Unit) {
    val lab: LabModel = viewModel()
    if (!lab.open) {
        content { lab.open = true }
        return
    }
    BackHandler { lab.open = false }
    RelayScreen(lab)
}

@Composable
internal fun RelayScreen(lab: LabModel) {
    val state = lab.state
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    LaunchedEffect(lifecycle, state != null, lab) {
        while (lab.state != null) {
            withContext(Dispatchers.IO) { delay(2500) }
            if (lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true &&
                lab.state != null && !lab.failed && !lab.busy) lab.sync()
        }
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { lab.open = false }) { Text(stringResource(R.string.back)) }
                Text(stringResource(R.string.relay_lab), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (state != null) TextButton(onClick = lab::reset, enabled = !lab.busy) {
                    Text(stringResource(R.string.end_test))
                }
            }
            Text(stringResource(R.string.lab_notice), style = MaterialTheme.typography.bodySmall)
            if (lab.failed) Text(stringResource(R.string.lab_error), color = MaterialTheme.colorScheme.error)
            if (state == null) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(lab.setup, { lab.setup = it }, Modifier.fillMaxWidth(),
                        singleLine = true, label = { Text(stringResource(R.string.setup_code)) },
                        visualTransformation = PasswordVisualTransformation(), enabled = !lab.busy)
                    Button(onClick = lab::connect, enabled = lab.setup.isNotBlank() && !lab.busy) {
                        Text(stringResource(R.string.connect_relay))
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(when {
                        state.pending -> R.string.retry_upload
                        state.ready -> R.string.connected
                        state.fingerprint == null -> R.string.wait_for_peer
                        state.approved -> R.string.wait_for_approval
                        else -> R.string.verify
                    }), Modifier.weight(1f))
                    TextButton(onClick = lab::sync, enabled = !lab.busy) { Text(stringResource(R.string.sync)) }
                }
                if (!state.ready) {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.fingerprint?.let { code ->
                            Text(code, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
                            if (!state.approved) {
                                Button(onClick = lab::approve, enabled = !lab.busy && !state.pending) {
                                    Text(stringResource(R.string.approve_peer))
                                }
                            }
                        }
                    }
                } else {
                    val list = rememberLazyListState()
                    LaunchedEffect(state.messages.size) {
                        if (state.messages.isNotEmpty()) list.scrollToItem(state.messages.lastIndex)
                    }
                    LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.messages) { message ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement =
                                if (message.outgoing) Arrangement.End else Arrangement.Start) {
                                Surface(shape = MaterialTheme.shapes.medium,
                                    color = if (message.outgoing) MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surfaceVariant) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(message.topic.ifEmpty { stringResource(R.string.main) },
                                            style = MaterialTheme.typography.labelSmall)
                                        Text(message.body)
                                    }
                                }
                            }
                        }
                    }
                    OutlinedTextField(lab.topic, { lab.topic = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(stringResource(R.string.optional_topic)) }, enabled = !state.pending)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(lab.draft, { lab.draft = it }, Modifier.weight(1f), maxLines = 4,
                            label = { Text(stringResource(R.string.message)) }, enabled = !state.pending)
                        Button(onClick = lab::send, enabled = !lab.busy && !state.pending && lab.draft.isNotBlank()) {
                            Text(stringResource(R.string.send))
                        }
                    }
                }
            }
        }
    }
}
