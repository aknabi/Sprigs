package messaging.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import messaging.client.*

private enum class HandleAction {
    REPLY,
    INVITE,
    RETRY,
    REVIEW,
    BLOCK,
    DISMISS,
}

@Composable
internal fun HandleScreen(vm: ClientModel, state: InboxView) {
    val page = vm.page
    val relay = state.relays.firstOrNull { it.selected } ?: return
    Header(
        vm,
        stringResource(
            when (page) {
                Page.MY_HANDLE -> R.string.my_handle
                Page.FIND_HANDLE -> R.string.find_handle
                else -> R.string.first_contacts
            }
        ),
    )
    key(page, relay.origin) {
        var data by remember { mutableStateOf<HandleInbox?>(null) }
        var notice by remember { mutableIntStateOf(0) }
        fun refresh(action: Messenger.() -> Unit = {}, success: Int = 0) {
            var next: HandleInbox? = null
            notice = 0
            vm.runAction({
                action()
                next = handleInbox()
            }) {
                data = next
                notice = success
            }
        }
        LaunchedEffect(Unit) { if (!relay.paused) refresh() }
        ScrollForm {
            Small(relay.origin)
            if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (relay.paused) {
                Small(stringResource(R.string.service_paused))
                Option(R.string.relays) { vm.page(Page.RELAYS) }
                return@ScrollForm
            }
            val info = data
            if (info == null) {
                if (!vm.busy) Secondary(R.string.handle_refresh) { refresh() }
                return@ScrollForm
            }
            if (!info.live) Small(stringResource(R.string.handle_unavailable))
            if (notice != 0) Text(stringResource(notice), color = MaterialTheme.colorScheme.primary)
            when (page) {
                Page.MY_HANDLE -> {
                    HandlePreferences(info, !vm.busy && info.live) { name, mode ->
                        refresh({ claimHandle(name, mode, info) }, R.string.handle_saved)
                    }
                    Secondary(R.string.first_contacts, !vm.busy) { vm.page(Page.FIRST_CONTACTS) }
                }
                Page.FIND_HANDLE -> FindHandle(vm, info, !vm.busy && info.live)
                else -> {
                    if (info.notes.isEmpty()) Title(stringResource(R.string.handle_empty))
                    else Small(stringResource(R.string.handle_consent))
                    for (note in info.notes) key(note.id) {
                        RequestCard(note, !vm.busy, info.live) { action, message ->
                            when (action) {
                                HandleAction.RETRY ->
                                    refresh({ retryResponse(note) }, R.string.handle_reply_sent)
                                HandleAction.REPLY ->
                                    refresh(
                                        { replyToRequest(note, message) },
                                        R.string.handle_reply_sent,
                                    )
                                HandleAction.DISMISS,
                                HandleAction.BLOCK ->
                                    refresh({ dismissRequest(note, action == HandleAction.BLOCK) })
                                else -> {
                                    var id = ""
                                    vm.runAction({
                                        id =
                                            if (action == HandleAction.REVIEW)
                                                acceptInvitation(note)
                                            else inviteFromRequest(note)
                                    }) {
                                        vm.selection = id
                                        vm.page(Page.REQUEST)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (page == Page.FIRST_CONTACTS || vm.error != 0 || !info.live)
                Secondary(R.string.handle_refresh, !vm.busy) { refresh() }
        }
    }
}

@Composable
private fun NameField(value: String, enabled: Boolean, change: (String) -> Unit) {
    OutlinedTextField(
        value,
        { if (it.length <= 25) change(it) },
        Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.handle_field)) },
        placeholder = { Text("@petra") },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        singleLine = true,
        enabled = enabled,
    )
}

@Composable
internal fun HandlePreferences(
    info: HandleInbox,
    enabled: Boolean,
    save: (String, String) -> Unit,
) {
    val mine = info.mine
    var name by remember(mine) { mutableStateOf(mine ?: "") }
    var mode by remember(info) { mutableStateOf(info.mode) }
    val normalized = runCatching { normalizedHandle(name) }.getOrNull()
    if (mine == null) {
        NameField(name, enabled) { name = it }
        Small(stringResource(R.string.handle_rules))
        Small(stringResource(R.string.handle_permanent))
    } else SelectionContainer { Title("@" + mine) }
    Small(
        stringResource(
            if (info.shared) R.string.handle_scope_shared else R.string.handle_scope_local
        )
    )
    Section(R.string.handle_who)
    Column(Modifier.selectableGroup()) {
        for ((key, label) in
            listOf(
                "closed" to R.string.handle_closed,
                "requests" to R.string.handle_requests,
                "public" to R.string.handle_public,
            )) {
            Row(
                Modifier.fillMaxWidth()
                    .selectable(mode == key, enabled, Role.RadioButton) { mode = key }
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(mode == key, null, enabled = enabled)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(label))
            }
        }
    }
    Small(
        stringResource(
            when (mode) {
                "public" -> R.string.handle_public_help
                "requests" -> R.string.handle_requests_help
                else -> R.string.handle_closed_help
            }
        )
    )
    Primary(
        if (mine == null) R.string.handle_claim else R.string.save,
        enabled && normalized != null && (mine == null || info.mode != mode),
    ) {
        save(checkNotNull(normalized), mode)
    }
}

@Composable
private fun NoteField(value: String, enabled: Boolean, change: (String) -> Unit) {
    OutlinedTextField(
        value,
        { if (it.length <= 360) change(it) },
        Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(stringResource(R.string.handle_note)) },
        maxLines = 5,
        supportingText = { Text(value.length.toString() + " / 360") },
    )
}

@Composable
private fun FindHandle(vm: ClientModel, inbox: HandleInbox, enabled: Boolean) {
    var name by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var result by remember(inbox) { mutableStateOf<HandleResult?>(null) }
    var sent by remember(inbox) { mutableStateOf(false) }
    LaunchedEffect(vm.error) {
        if (vm.error == R.string.handle_review || vm.error == R.string.handle_changed) result = null
    }
    val card = result
    if (sent && card != null) {
        Title("@" + card.name)
        Small(stringResource(R.string.handle_sent))
        Primary(R.string.first_contacts, enabled) { vm.page(Page.FIRST_CONTACTS) }
        Secondary(R.string.handle_again, enabled) {
            sent = false
            result = null
            name = ""
        }
    } else {
        Small(stringResource(if (inbox.shared) R.string.find_shared else R.string.find_local))
        NameField(name, enabled) {
            name = it
            result = null
            note = ""
            vm.error = 0
        }
        if (card == null) {
            Small(stringResource(R.string.handle_explain))
            if (vm.error == R.string.handle_missing || !inbox.shared)
                TextButton({
                    vm.sponsorID = ""
                    vm.page(Page.RELAYS)
                }) {
                    Text(stringResource(R.string.relays))
                }
            val normalized = runCatching { normalizedHandle(name) }.getOrNull()
            Primary(R.string.handle_find, enabled && normalized != null) {
                var found: HandleResult? = null
                vm.runAction({ found = findHandle(checkNotNull(normalized)) }) { result = found }
            }
        } else {
            Title("@" + card.name)
            card.homeOrigin?.let { Small(it) }
            Small(
                stringResource(
                    when {
                        card.sameRelay -> R.string.reach_same
                        card.federated -> R.string.reach_federated
                        else -> R.string.reach_other
                    }
                )
            )
            Small(stringResource(R.string.handle_identity))
            if (card.canWrite) NoteField(note, enabled) { note = it }
            else Small(stringResource(R.string.handle_requests_help))
            Primary(
                if (card.canWrite) R.string.handle_send_note else R.string.handle_send,
                enabled && (!card.canWrite || note.isNotBlank()),
            ) {
                val text = if (card.canWrite) note.trim() else ""
                vm.runAction({ introduce(card, text) }) {
                    sent = true
                    note = ""
                }
            }
        }
    }
}

@Composable
private fun RequestCard(
    item: FirstContact,
    enabled: Boolean,
    live: Boolean,
    act: (HandleAction, String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var block by remember { mutableStateOf(false) }
    HorizontalDivider()
    if (!item.verified) Text(stringResource(R.string.handle_invalid))
    else {
        Small(stringResource(if (item.isReply) R.string.handle_answer else R.string.handle_from))
        Title(item.name)
        if (item.text.isNotBlank()) Text(item.text)
        if (!item.canInvite && !item.isReply) Small(stringResource(R.string.reach_other))
        if (item.hasInvitation)
            Primary(R.string.handle_accept, enabled && live) { act(HandleAction.REVIEW, "") }
        if (item.pending != null) {
            Primary(
                if (item.pending == ReplyStage.CLEANUP) R.string.handle_finish
                else R.string.handle_retry,
                enabled && live,
            ) {
                act(HandleAction.RETRY, "")
            }
        } else if (!item.isReply) {
            NoteField(text, enabled && live) { text = it }
            Primary(R.string.handle_reply, enabled && live && text.isNotBlank()) {
                act(HandleAction.REPLY, text.trim())
            }
            if (item.canInvite && text.isBlank())
                Secondary(R.string.handle_invite, enabled && live) { act(HandleAction.INVITE, "") }
        }
    }
    Row {
        TextButton({ act(HandleAction.DISMISS, "") }, enabled = enabled) {
            Text(stringResource(R.string.handle_dismiss))
        }
        TextButton({ block = true }, enabled = enabled) {
            Text(stringResource(R.string.handle_block), color = MaterialTheme.colorScheme.error)
        }
    }
    if (block)
        AlertDialog(
            onDismissRequest = { block = false },
            title = { Text(stringResource(R.string.handle_block)) },
            text = { Text(stringResource(R.string.handle_confirm)) },
            confirmButton = {
                TextButton({
                    block = false
                    act(HandleAction.BLOCK, "")
                }) {
                    Text(stringResource(R.string.handle_block))
                }
            },
            dismissButton = {
                TextButton({ block = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
}
