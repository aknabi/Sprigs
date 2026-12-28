package messaging.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import messaging.client.*

@Composable
internal fun Details(vm: ClientModel, state: InboxView) {
    val c = vm.current
    val t = vm.currentTopic
    Header(vm, stringResource(R.string.details))
    if (c == null || t == null) return
    ScrollForm {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Avatar(c.called, 56, c.photo)
            Title(c.called)
        }
        if (!c.group) {
            ContactFacts(vm, state, c)
            if (state.access == Access.NORMAL && !c.hidden && c.local) {
                if (!c.closed && !c.replacing && !c.deliveryPaused)
                    Option(R.string.contact_preview) { vm.page(Page.SEND_CARD) }
                ContactHistory(c)
            }
            if (c.safety.isNotEmpty()) {
                Section(R.string.safety_code)
                SafetyCode(c.safety)
            }
            if (c.local || vm.hidden == c.hidden) {
                Section(R.string.contact_private)
                if (c.local) Nickname(vm, c)
                if (vm.hidden == c.hidden) PrivateNote(vm, c)
            }
        }
        Section(R.string.contact_chat)
        if (t.id != MAIN) Text(t.label(), fontWeight = FontWeight.Bold)
        Option(R.string.search_text) {
            vm.page(Page.CHAT)
            vm.searching = true
        }
        TopicOptions(vm, c, t)
        Option(if (t.muted) R.string.unmute else R.string.mute) { vm.perform { mute(c.id, t.id) } }
        if (c.hidden) TimerOption(vm, c, null)
        if (
            (c.hidden || t.hidden || t.muted) &&
                (!c.hidden || c.alertUntil <= System.currentTimeMillis())
        )
            TimerOption(vm, c, t)
        if (!c.hidden && t.id != MAIN) {
            Option(if (vm.hidden) R.string.unhide_topic else R.string.hide_topic) { vm.hide(true) }
        }
        if (!vm.hidden || c.hidden)
            Option(if (vm.hidden) R.string.unhide_chat else R.string.hide_chat) { vm.hide(false) }
        if (c.group) {
            Section(R.string.members)
            if (c.owner) {
                Text(c.knows.ifEmpty { state.name } + " · " + stringResource(R.string.owner))
                if (!vm.hidden && !c.deliveryPaused && !c.mlsDirect)
                    Option(R.string.invite_member) { vm.page(Page.MEMBER) }
            }
            for (member in c.members) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // The name the group sees, with this reader's own beside it.
                    val nick =
                        if (c.owner) state.chats.find { it.id == member.id }?.nick.orEmpty() else ""
                    Avatar(nick.ifEmpty { member.name }, 36)
                    Text(
                        if (nick.isEmpty()) member.name else nick + " · " + member.name,
                        Modifier.weight(1f),
                    )
                    if (!member.active) Small(stringResource(R.string.invited))
                    if (c.owner && !c.deliveryPaused)
                        TextButton({
                            vm.target = member.id
                            vm.popup = Popup.EXPEL
                        }) {
                            Text(stringResource(R.string.remove_member))
                        }
                    else if (member.id == "owner") Small(stringResource(R.string.owner))
                }
            }
            Small(stringResource(if (c.isMls) R.string.mls_join_hint else R.string.group_info))
        } else if (!vm.hidden) {
            Section(R.string.contact_connection)
            if (!c.closed) Renewal(vm, state, c)
            BrowserLink(vm, state, c)
            if (!c.closed && !c.deliveryPaused)
                Option(R.string.sponsor) {
                    vm.sponsorID = c.id
                    vm.page(Page.RELAYS)
                }
        }
        Losses(vm, c, t)
    }
}

/** Last and apart from everything ordinary, because it takes something away. */
@Composable
private fun Losses(vm: ClientModel, c: Chat, t: Topic) {
    val clearable =
        (t.posts.isNotEmpty() || t.draft.isNotEmpty()) && t.posts.none { it.pending }
    if (!c.group && vm.hidden && !clearable) return
    HorizontalDivider(Modifier.padding(top = 20.dp), color = MaterialTheme.colorScheme.error)
    Section(if (c.group) R.string.contact_leave else R.string.contact_remove)
    if (!c.group && !vm.hidden) Small(stringResource(R.string.contact_boundaries))
    if (clearable) ClearTopic(vm, c, t)
    if (c.group)
        Option(if (c.owner) R.string.end_group else R.string.leave, true) { vm.popup = Popup.LEAVE }
    else if (!vm.hidden) {
        Option(R.string.block, true) { vm.popup = Popup.BLOCK }
        Option(R.string.remove, true) { vm.popup = Popup.REMOVE }
    }
}

@Composable
internal fun GroupEditor(vm: ClientModel, state: InboxView) {
    val group = if (vm.page == Page.MEMBER) vm.current else null
    var secure by remember(group?.id) {
        mutableStateOf(group?.isMls ?: messaging.foundation.Engine.available)
    }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var direct by remember(secure, selected) { mutableStateOf(false) }
    val candidates =
        state.chats.filter {
            !it.group &&
                !it.closed &&
                !it.deliveryPaused &&
                (!secure || !it.federated) &&
                (group == null || group.origin == it.origin) &&
                group?.members?.none { m -> m.id == it.id } != false
        }
    var name by remember { mutableStateOf("") }
    Header(vm, stringResource(if (group == null) R.string.new_group else R.string.invite_member))
    ScrollForm {
        if (group == null) {
            OutlinedTextField(
                name,
                { name = it.take(48) },
                Modifier.fillMaxWidth(),
                singleLine = true,
                shape = shape,
                label = { Text(stringResource(R.string.group_name)) },
            )
            if (messaging.foundation.Engine.available) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(secure, {
                        secure = it
                        if (secure) selected = selected - state.chats.filter { c -> c.federated }.map { c -> c.id }.toSet()
                    })
                    Text(stringResource(R.string.mls_option))
                }
            }
            Small(stringResource(if (secure) R.string.mls_hint else R.string.group_info))
        }
        Section(R.string.choose_people)
        if (candidates.isEmpty()) Small(stringResource(R.string.no_candidates))
        for (person in candidates) {
            val checked = person.id in selected
            Row(
                Modifier.fillMaxWidth()
                    .clickable {
                        if (group == null)
                            selected = if (checked) selected - person.id else selected + person.id
                        else
                            vm.runAction({ inviteMember(group.id, person.id) }) {
                                vm.page(Page.DETAILS)
                            }
                    }
                    .heightIn(min = 52.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(person.called, photo = person.photo)
                Text(person.called, Modifier.weight(1f))
                if (group == null) Checkbox(checked, null)
            }
        }
        if (group == null && secure && selected.size == 1) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(direct, { direct = it })
                Text(stringResource(R.string.mls_direct))
            }
        }
        if (group == null) {
            // Contacts can know different names of this profile. A group has one.
            val known = candidates.filter { it.id in selected }.map { it.knows }.distinct()
            Small(stringResource(R.string.group_name_seen, known.singleOrNull() ?: state.name))
        }
        if (group == null)
            Primary(R.string.create_group, !vm.busy && selected.isNotEmpty() && name.isNotBlank()) {
                var id = ""
                val title = name
                val people = selected
                vm.runAction({
                    id = createGroup(title, people, secure, direct)
                }) {
                    vm.state?.chats?.find { it.id == id }?.let { vm.open(it) }
                }
            }
    }
}

@Composable
internal fun PopupScreen(vm: ClientModel, state: InboxView) {
    val ctx = LocalContext.current
    val c = vm.current ?: return
    val t = vm.currentTopic ?: return
    val message = t.posts.find { it.id == vm.post }
    fun close() {
        vm.popup = null
        vm.error = 0
    }
    val popup = vm.popup ?: return
    val label =
        when (popup) {
            Popup.TOPICS -> R.string.topics
            Popup.NEW_TOPIC -> R.string.new_topic
            Popup.ACTION -> R.string.actions
            Popup.PHOTO -> {
                val file = message?.file
                if (message == null || file == null || message.recalled || c.deliveryPaused ||
                    vm.hidden || file.photoKey == null
                ) {
                    LaunchedEffect(Unit) { close() }
                } else key(vm.profile, c.id, t.id, message.id, file.photoKey) {
                    val bytes = remember { vm.cachedPhoto(file) }
                    // If the original was evicted, offer an explicit download in the file menu.
                    if (bytes == null) LaunchedEffect(Unit) { vm.popup = Popup.ACTION }
                    else PhotoViewer(vm, message.text, bytes, ::close)
                }
                return
            }
            Popup.MOVE -> R.string.move
            Popup.REMOVE -> R.string.remove
            Popup.BLOCK -> R.string.block
            Popup.EXPEL -> R.string.remove_member
            Popup.LEAVE -> if (c.owner) R.string.end_group else R.string.leave
        }
    Dialog(onDismissRequest = ::close) {
        Surface(
            shape = shape,
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .45f)),
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(label),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                when (popup) {
                    Popup.TOPICS,
                    Popup.MOVE ->
                        for (topic in c.topics) {
                            if (popup == Popup.MOVE && topic.id == t.id) continue
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        if (popup == Popup.MOVE && message != null) {
                                            vm.runAction({
                                                manage(c.id, t.id, message.id, "move", topic.id)
                                            }) {
                                                close()
                                            }
                                        } else vm.open(c, topic)
                                    }
                                    .heightIn(min = 46.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    topic.label() +
                                        if (topic.archived)
                                            " · " + stringResource(R.string.archived_topic)
                                        else "",
                                    Modifier.weight(1f),
                                    color =
                                        if (topic.id == t.id) MaterialTheme.colorScheme.primary
                                        else LocalContentColor.current,
                                )
                                if (topic.draft.isNotBlank()) Small(stringResource(R.string.draft))
                                if (topic.unread > 0) Text("  " + topic.unread)
                            }
                        }
                    Popup.NEW_TOPIC -> {
                        var title by remember { mutableStateOf("") }
                        var messageText by remember { mutableStateOf("") }
                        Small(
                            c.name +
                                " · " +
                                stringResource(
                                    if (c.group) R.string.group_audience else R.string.topic_info
                                )
                        )
                        val name = topicTitle(title)
                        val available =
                            name != null && c.topics.none { it.title.equals(name, true) }
                        OutlinedTextField(
                            title,
                            { title = it },
                            isError = title.isNotEmpty() && !available,
                            supportingText = {
                                if (title.isNotEmpty() && !available)
                                    Text(stringResource(R.string.topic_invalid))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text(stringResource(R.string.topic_title)) },
                            shape = shape,
                        )
                        OutlinedTextField(
                            messageText,
                            { messageText = it.take(12000) },
                            Modifier.fillMaxWidth(),
                            maxLines = 5,
                            label = { Text(stringResource(R.string.first_message)) },
                            shape = shape,
                        )
                        Primary(R.string.send, !vm.busy && available && messageText.isNotBlank()) {
                            vm.sendNow(messageText, title)
                        }
                    }
                    Popup.ACTION ->
                        if (message != null) {
                            if (message.file != null && !message.recalled && !c.deliveryPaused)
                                FileActions(vm, c, t, message)
                            VoiceOptions(vm, c, t, message)
                            if (
                                message.text.startsWith("sprigs://relay/") &&
                                    !message.mine &&
                                    !vm.hidden
                            )
                                Option(R.string.relay_request) {
                                    vm.inputCode = message.text
                                    vm.sponsorID = ""
                                    vm.page(Page.RELAYS)
                                }
                            if (!message.recalled && !c.closed && !c.deliveryPaused)
                                Option(R.string.reply) {
                                    vm.runAction({ reply(c.id, t.id, message.id) }) { close() }
                                }
                            if (!message.recalled && state.access == Access.NORMAL)
                                if (!message.isVoice) Option(R.string.copy) {
                                    ctx.copyLabel(message.text)
                                    close()
                                }
                            if (
                                !message.recalled && message.mine && !c.closed && !c.deliveryPaused
                            ) {
                                if (c.topics.size > 1)
                                    Option(R.string.move) { vm.popup = Popup.MOVE }
                                Option(R.string.recall, true) {
                                    vm.runAction({ manage(c.id, t.id, message.id, "recall") }) {
                                        close()
                                    }
                                }
                            }
                            Option(R.string.delete, true) {
                                vm.runAction({ manage(c.id, t.id, message.id, "delete") }) {
                                    close()
                                }
                            }
                        }
                    else -> {
                        Small(
                            when (popup) {
                                Popup.EXPEL ->
                                    c.members.firstOrNull { it.id == vm.target }?.name.orEmpty()
                                Popup.LEAVE ->
                                    stringResource(
                                        if (c.owner) R.string.end_info else R.string.leave_info
                                    )
                                Popup.BLOCK -> stringResource(R.string.block_info)
                                else -> stringResource(R.string.remove_info)
                            }
                        )
                        Primary(label, !vm.busy) {
                            val person = vm.target
                            vm.runAction({
                                when (popup) {
                                    Popup.EXPEL -> expel(c.id, person)
                                    Popup.LEAVE -> leave(c.id)
                                    else -> remove(c.id, popup == Popup.BLOCK)
                                }
                            }) {
                                if (popup == Popup.EXPEL) close() else vm.home()
                            }
                        }
                    }
                }
                ErrorLine(vm)
                TextButton(onClick = ::close, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
    }
}

@Composable
private fun TopicOptions(vm: ClientModel, c: Chat, t: Topic) {
    var rename by remember(c.id, t.id) { mutableStateOf(false) }
    if (t.id != MAIN) {
        Option(R.string.rename_topic) { rename = true }
        if (t.archived || (t.draft.isBlank() && t.unread == 0)) {
            Option(if (t.archived) R.string.restore_topic else R.string.archive_topic) {
                vm.runAction({ archiveTopic(c.id, t.id, !t.archived) }) { vm.home() }
            }
        }
    }
    if (rename) {
        var label by remember { mutableStateOf(t.title) }
        AlertDialog(
            onDismissRequest = { rename = false },
            title = { Text(stringResource(R.string.rename_topic)) },
            text = {
                Column {
                    OutlinedTextField(label, { label = it.take(64) }, singleLine = true)
                    Small(stringResource(R.string.rename_hint))
                    ErrorLine(vm)
                }
            },
            confirmButton = {
                TextButton(
                    { vm.runAction({ renameTopic(c.id, t.id, label) }) { rename = false } },
                    enabled = !vm.busy && (label.isBlank() || topicTitle(label) != null),
                ) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton({ rename = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun ClearTopic(vm: ClientModel, c: Chat, t: Topic) {
    var clear by remember(c.id, t.id) { mutableStateOf(false) }
    Option(R.string.clear_history, true) { clear = true }
    if (clear) {
        AlertDialog(
            onDismissRequest = { clear = false },
            title = { Text(stringResource(R.string.clear_history)) },
            text = { Text(stringResource(R.string.clear_hint)) },
            confirmButton = {
                TextButton(
                    {
                        vm.runAction({ clearTopic(c.id, t.id) }) {
                            vm.draft = ""
                            clear = false
                        }
                    },
                    enabled = !vm.busy,
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton({ clear = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun Renewal(vm: ClientModel, state: InboxView, c: Chat) {
    val relay = state.relays.firstOrNull { it.selected } ?: return
    var show by remember(c.id) { mutableStateOf(false) }
    var code by remember(c.id) { mutableStateOf("") }
    val pending = state.requests.firstOrNull { it.replaces == c.id }
    if (c.renewalDue) Small(stringResource(R.string.session_limit))
    Option(R.string.renew_connection) {
        if (pending != null) {
            vm.selection = pending.id
            vm.page(Page.REQUEST)
        } else show = true
    }
    fun begin(input: String?) {
        var next = ""
        vm.runAction({ next = reconnect(c.id, input) }) {
            vm.selection = next
            vm.page(Page.REQUEST)
        }
    }
    if (show)
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(stringResource(R.string.renew_connection)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(relay.origin)
                    Small(stringResource(R.string.renew_hint))
                    OutlinedTextField(
                        code,
                        { code = it.take(400) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.renew_code)) },
                    )
                    ErrorLine(vm)
                }
            },
            confirmButton = {
                TextButton(
                    { begin(code.takeIf { it.isNotBlank() }) },
                    enabled =
                        !vm.busy && !relay.paused && (code.isBlank() || parseInvitation(code)?.reusable == false),
                ) {
                    Text(
                        stringResource(
                            if (code.isBlank()) R.string.invite else R.string.renew_connection
                        )
                    )
                }
            },
            dismissButton = {
                TextButton({ show = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
}
