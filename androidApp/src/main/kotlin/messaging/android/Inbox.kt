package messaging.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date
import messaging.client.*

internal enum class ChatFilter(val label: Int) {
    ALL(R.string.filter_all),
    UNREAD(R.string.filter_unread),
    GROUPS(R.string.groups),
    DRAFTS(R.string.filter_drafts);

    fun includes(chat: Chat) =
        when (this) {
            ALL -> true
            UNREAD -> chat.unread > 0
            GROUPS -> chat.group
            DRAFTS -> chat.topics.any { it.draft.isNotBlank() }
        }
}

@Composable
internal fun Inbox(vm: ClientModel, state: InboxView) {
    val privateMode = state.access != Access.NORMAL
    val requests = state.requests.filter { it.phase != Phase.BLOCKED }
    val empty = state.chats.isEmpty() && requests.isEmpty()
    if (privateMode) {
        Header(vm, stringResource(R.string.hidden_chats))
    } else {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 70.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Brand()
            Spacer(Modifier.weight(1f))
            val newLabel = stringResource(R.string.new_chat)
            val settings = stringResource(R.string.settings)
            if (!empty)
                IconButton(
                    onClick = { vm.page(Page.ADD) },
                    Modifier.semantics { contentDescription = newLabel },
                ) {
                    Text("+", fontSize = 30.sp, color = MaterialTheme.colorScheme.primary)
                }
            IconButton(
                { vm.page(Page.SETTINGS) },
                Modifier.semantics { contentDescription = settings },
            ) {
                Portrait(state.name, vm.look, 40)
            }
        }
        val open = stringResource(R.string.profiles_open, vm.look.beside(state.name))
        Row(
            Modifier.fillMaxWidth()
                .clickable(enabled = !vm.busy) { vm.page(Page.PROFILES) }
                .heightIn(min = 48.dp)
                .semantics { contentDescription = open },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                vm.look.beside(state.name),
                Modifier.weight(1f),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(painterResource(R.drawable.expand), null, Modifier.size(18.dp))
        }
        quietLine(state.quiet)?.let { line ->
            TextButton({ vm.page(Page.QUIET) }, enabled = !vm.busy) { Text(line) }
        }
        val list = state.pending()
        if (!list.empty) {
            val label =
                if (list.todo == 0) stringResource(R.string.pending_title)
                else stringResource(R.string.pending_count, list.todo)
            TextButton({ vm.page(Page.PENDING) }, enabled = !vm.busy) { Text(label) }
        }
        vm.guests?.let { (_, name) ->
            TextButton({ vm.guests = null }) {
                Text(
                    stringResource(
                        R.string.guests_only,
                        name.ifEmpty { stringResource(R.string.source_invite) },
                    )
                )
            }
        }
        if (state.offline)
            Small(stringResource(R.string.partial_offline), Modifier.padding(bottom = 8.dp))
        if (empty) {
            Column(
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 52.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Portrait(state.name, vm.look, 70)
                Title(stringResource(R.string.empty_title))
                Small(stringResource(R.string.empty_intro))
                Spacer(Modifier.height(6.dp))
                Primary(R.string.invite, !vm.busy) { vm.connect(null) }
                Secondary(R.string.redeem, !vm.busy) { vm.page(Page.ENTER) }
                TextButton({ vm.page(Page.FIND_HANDLE) }, enabled = !vm.busy) {
                    Text(stringResource(R.string.find_handle))
                }
                if (state.relays.any { it.selected && (it.status != "active" || it.paused) })
                    TextButton({
                        vm.sponsorID = ""
                        vm.page(Page.RELAYS)
                    }) {
                        Text(stringResource(R.string.private_service))
                    }
                if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            return
        }
    }
    val query = vm.inboxQuery.trim()
    val main = stringResource(R.string.main)
    val filtered =
        state.chats.filter { c ->
            vm.chatFilter.includes(c) &&
                vm.guests?.let { (id, _) -> c.through(id) } != false &&
                (query.isEmpty() || c.find(query, main) != null)
        }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 32.dp)) {
        if (!empty)
            item {
                OutlinedTextField(
                    vm.inboxQuery,
                    { vm.inboxQuery = it },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = shape,
                    placeholder = { Text(stringResource(R.string.search)) },
                    trailingIcon =
                        if (query.isEmpty()) null
                        else {
                            { IconButton({ vm.inboxQuery = "" }) { Text("×", fontSize = 24.sp) } }
                        },
                )
            }
        if (state.chats.isNotEmpty())
            item {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    for (filter in ChatFilter.entries) FilterChip(
                        selected = vm.chatFilter == filter,
                        onClick = { vm.chatFilter = filter },
                        label = { Text(stringResource(filter.label)) },
                        shape = CircleShape,
                    )
                }
            }
        if (empty && privateMode)
            item {
                Small(stringResource(R.string.private_empty), Modifier.padding(vertical = 26.dp))
            }
        if (requests.isNotEmpty() && query.isEmpty() && vm.chatFilter == ChatFilter.ALL) {
            item { Section(R.string.requests) }
            items(requests, key = { it.id }) { request ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable {
                            vm.selection = request.id
                            vm.page(Page.REQUEST)
                        }
                        .heightIn(min = 64.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (request.name.isNotEmpty()) Avatar(request.name)
                    else
                        Surface(
                            Modifier.size(42.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Box(contentAlignment = Alignment.Center) { Text("+", fontSize = 24.sp) }
                        }
                    Column(Modifier.weight(1f)) {
                        Text(
                            request.name.ifBlank { stringResource(R.string.pending) },
                            fontWeight = FontWeight.SemiBold,
                        )
                        Small(
                            when (request.phase) {
                                Phase.VERIFY -> stringResource(R.string.verify_contact)
                                Phase.WAITING -> stringResource(R.string.waiting)
                                Phase.CLOSED -> stringResource(R.string.closed)
                                else ->
                                    request.invite?.let(::prettyCode)
                                        ?: stringResource(R.string.waiting_invite)
                            }
                        )
                    }
                    Icon(painterResource(R.drawable.arrow), null, Modifier.size(18.dp))
                }
            }
        }
        items(filtered, key = { it.id }) { chat -> Person(vm, chat) }
        if (filtered.isEmpty() && (query.isNotEmpty() || vm.chatFilter != ChatFilter.ALL))
            item {
                Small(
                    stringResource(
                        if (query.isNotEmpty()) R.string.empty_search
                        else
                            when (vm.chatFilter) {
                                ChatFilter.UNREAD -> R.string.caught_up
                                ChatFilter.DRAFTS -> R.string.no_drafts
                                else -> R.string.no_groups
                            }
                    ),
                    Modifier.padding(top = 22.dp),
                )
            }
        if (privateMode)
            item {
                Spacer(Modifier.height(36.dp))
                // Both empty states expose the same controls. No count or existing-PIN indicator.
                TextButton(onClick = { vm.pin(PinMode.ALTERNATE) }) {
                    Text(stringResource(R.string.pin_alt))
                }
            }
    }
}

@Composable
private fun Person(vm: ClientModel, c: Chat) {
    val expand = c.id in vm.expanded || vm.inboxQuery.isNotBlank()
    val preferred = c.preferred()
    val unread = c.unread
    val recent =
        if (unread > 0 || preferred.draft.isNotBlank()) preferred
        else c.topics.filterNot { it.archived }.maxByOrNull { it.recent } ?: preferred
    val message = recent.latestUnread ?: recent.latestPost
    val prefix = if (recent.id == MAIN) "" else recent.title + " · "
    // Say why someone was found if neither name shows it.
    val found =
        if (vm.inboxQuery.isBlank()) null
        else c.find(vm.inboxQuery.trim(), stringResource(R.string.main))
    val said = if (found == Found.VOICE) c.spoken(vm.inboxQuery.trim()) else null
    val preview =
        when {
            found == Found.INVITE -> stringResource(R.string.source_label, c.via.orEmpty())
            found == Found.NOTE -> stringResource(R.string.found_note)
            found == Found.VOICE ->
                stringResource(R.string.found_voice, said?.second?.voice?.words.orEmpty())
            c.closed -> stringResource(R.string.closed)
            !c.joined -> stringResource(R.string.group_invite)
            preferred.draft.isNotBlank() ->
                stringResource(R.string.draft) + " · " + prefix + preferred.draft
            message == null -> stringResource(R.string.start_chat)
            message.text.startsWith("sprigs://relay/") -> stringResource(R.string.relay_request)
            else ->
                prefix +
                    (if (c.group && !message.mine) message.writer + " · " else "") +
                    message.shown()
        }
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 72.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f)
                    .clickable { if (said == null) vm.open(c) else vm.openAt(c, said.first, said.second) }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Avatar(c.called, 46, c.photo)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            c.called,
                            Modifier.weight(1f),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (recent.recent > 0)
                            Text(
                                if (android.text.format.DateUtils.isToday(recent.recent))
                                    DateFormat.getTimeInstance(DateFormat.SHORT)
                                        .format(Date(recent.recent))
                                else
                                    DateFormat.getDateInstance(DateFormat.SHORT)
                                        .format(Date(recent.recent)),
                                fontSize = 11.sp,
                                color = LocalContentColor.current.copy(alpha = .65f),
                            )
                    }
                    Text(
                        preview,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color =
                            if (unread > 0 || !c.joined || preferred.draft.isNotBlank())
                                MaterialTheme.colorScheme.primary
                            else LocalContentColor.current.copy(alpha = .67f),
                    )
                }
            }
            if (unread > 0) {
                val description = stringResource(R.string.latest_unread)
                IconButton(
                    { vm.open(c, c.preferred(true), true) },
                    Modifier.semantics { contentDescription = description },
                ) {
                    Surface(color = citrus, contentColor = ink, shape = CircleShape) {
                        Text(
                            unread.toString(),
                            Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            if (c.joined && c.topics.size > 1 && vm.inboxQuery.isBlank())
                IconButton(
                    { vm.expanded = if (expand) vm.expanded - c.id else vm.expanded + c.id },
                    Modifier.size(48.dp),
                ) {
                    Icon(
                        painterResource(if (expand) R.drawable.expand else R.drawable.arrow),
                        stringResource(if (expand) R.string.hide_topics else R.string.show_topics),
                        Modifier.size(18.dp),
                    )
                }
        }
        if (expand && c.joined && c.topics.size > 1)
            for (topic in c.topics) {
                if (topic.archived && vm.inboxQuery.isBlank()) continue
                if (
                    vm.inboxQuery.isNotBlank() &&
                        c.find(vm.inboxQuery.trim(), "").let { it == null || it == Found.TOPIC } &&
                        !topic.label().contains(vm.inboxQuery, true)
                )
                    continue
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { vm.open(c, topic) }
                        .padding(start = 58.dp, end = 16.dp)
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        topic.label(),
                        Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (topic.draft.isNotBlank())
                        Icon(
                            painterResource(R.drawable.draft),
                            stringResource(R.string.draft),
                            Modifier.size(16.dp),
                        )
                    if (topic.muted)
                        Icon(
                            painterResource(R.drawable.bell_off),
                            stringResource(R.string.muted),
                            Modifier.size(16.dp),
                        )
                    if (topic.unread > 0)
                        Text(
                            topic.unread.toString(),
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                }
            }
        HorizontalDivider(
            Modifier.padding(start = 58.dp),
            color = LocalContentColor.current.copy(alpha = .1f),
        )
    }
}
