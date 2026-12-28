package messaging.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import kotlinx.coroutines.launch
import messaging.client.*

@Composable
internal fun ColumnScope.Conversation(vm: ClientModel, state: InboxView) {
    val chat = vm.current
    val topic = vm.currentTopic
    if (chat == null || topic == null) {
        Header(vm, stringResource(R.string.closed))
        return
    }
    LaunchedEffect(vm.profile, chat.id, topic.id) {
        vm.record(NavigationEvent.CONVERSATION)
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(vm)
        Row(
            Modifier.weight(1f).clickable { vm.page(Page.DETAILS) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Avatar(chat.called, 38, chat.photo)
            Text(
                chat.called,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val details = stringResource(R.string.details)
        IconButton(
            { vm.page(Page.DETAILS) },
            modifier = Modifier.semantics { contentDescription = details },
        ) {
            Text("•••", letterSpacing = 2.sp)
        }
    }
    if (!chat.joined && !chat.closed) {
        if (chat.deliveryPaused) {
            Small(stringResource(R.string.service_paused))
            return
        }
        ScrollForm {
            Section(R.string.group_invite)
            Small(
                chat.members.firstOrNull()?.name.orEmpty() + " · " + stringResource(R.string.owner)
            )
            Small(stringResource(if (chat.isMls) R.string.mls_join_hint else R.string.group_info))
            if (chat.awaitingWelcome) Small(stringResource(R.string.mls_wait))
            else Primary(R.string.join, !vm.busy) { vm.runAction({ join(chat.id) }) }
            Secondary(R.string.decline, !vm.busy) { vm.runAction({ leave(chat.id) }) { vm.home() } }
        }
        return
    }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            { vm.popup = Popup.TOPICS },
            Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 4.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    topic.label(),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!chat.closed) Sender(chat.knows.ifEmpty { state.name }, vm.look)
            }
            Icon(
                painterResource(R.drawable.expand),
                stringResource(R.string.topics),
                Modifier.size(18.dp),
            )
        }
        if (!chat.closed && !chat.deliveryPaused && (!vm.hidden || chat.hidden))
            TextButton({ vm.popup = Popup.NEW_TOPIC }) {
                Text("+ " + stringResource(R.string.new_topic))
            }
    }
    if (chat.deliveryOffline) Small(stringResource(R.string.offline))
    vm.notice?.let { key ->
        val sender = state.chats.firstOrNull { it.id == key.first }
        val destination =
            sender?.topics?.firstOrNull { it.id == key.second && it.unread > 0 && !it.muted }
        if (sender != null && destination != null && state.access == Access.NORMAL) {
            LaunchedEffect(key) {
                kotlinx.coroutines.delay(4200)
                if (vm.notice == key) vm.notice = null
            }
            Surface(
                Modifier.fillMaxWidth().clickable { vm.open(sender, destination, true) },
                shape = shape,
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    stringResource(R.string.new_message, sender.called, destination.label()),
                    Modifier.padding(12.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    val entries = topic.posts.filter {
            vm.query.isBlank() ||
                (!it.isVoice && it.text.contains(vm.query, true)) ||
                it.voice?.words?.contains(vm.query, true) == true
        }
    val history = key(chat.id, topic.id) { rememberLazyListState() }
    // A search result list owns its scroll position. Closing search restores the reader's place.
    val scroll = if (vm.searching) key(vm.query) { rememberLazyListState() } else history
    val scope = rememberCoroutineScope()
    val newest = entries.lastOrNull()
    val atEnd by remember(scroll) { derivedStateOf { !scroll.canScrollBackward } }
    val lastSeen by
        remember(scroll) {
            derivedStateOf { scroll.layoutInfo.visibleItemsInfo.firstOrNull()?.key }
        }
    val canRead = vm.reading
    // Keep an older message anchored while other people are writing. Only our own
    // sends and an explicit navigation change should pull us away from it.
    LaunchedEffect(history, vm.scrollRequest) {
        if (!vm.searching && entries.isNotEmpty()) {
            val index = entries.indexOfLast { it.id == vm.reveal }
            if (index >= 0) scroll.scrollToItem(entries.lastIndex - index)
            else scroll.scrollToItem(0)
        }
    }
    LaunchedEffect(scroll, newest?.id, lastSeen, canRead, atEnd, topic.unread) {
        if (canRead && topic.unread > 0 && newest != null && atEnd && lastSeen == newest.id)
            vm.readVisible(chat.id, topic.id, newest.id)
    }
    if (vm.searching)
        OutlinedTextField(
            vm.query,
            { vm.query = it },
            Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.search_text)) },
            shape = shape,
            trailingIcon = {
                IconButton({
                    vm.searching = false
                    vm.query = ""
                }) {
                    Text("×")
                }
            },
        )
    if (entries.isEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Small(
                stringResource(
                    if (vm.query.isEmpty()) R.string.start_chat else R.string.empty_search
                )
            )
        }
    } else
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = scroll,
                reverseLayout = true,
                verticalArrangement = Arrangement.spacedBy(9.dp),
                contentPadding = PaddingValues(vertical = 10.dp),
            ) {
                items(entries.asReversed(), key = { it.id }) { message ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement =
                            if (message.mine) Arrangement.End else Arrangement.Start,
                    ) {
                        val mine = message.mine
                        Surface(
                            Modifier.widthIn(max = 300.dp).clickable {
                                vm.post = message.id
                                vm.popup = Popup.ACTION
                            },
                            color =
                                if (mine) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant,
                            shape =
                                RoundedCornerShape(
                                    16.dp,
                                    16.dp,
                                    if (mine) 4.dp else 16.dp,
                                    if (mine) 16.dp else 4.dp,
                                ),
                            border =
                                if (vm.reveal == message.id) BorderStroke(1.dp, citrus) else null,
                        ) {
                            Column(Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
                                if (chat.group && !mine)
                                    Text(
                                        message.writer,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                if (!message.recalled)
                                    topic.quoted(message.replyTo)?.let { original ->
                                        Text(
                                            original.writer + " · " + original.shown(),
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            color = LocalContentColor.current.copy(alpha = .78f),
                                        )
                                        HorizontalDivider(
                                            Modifier.padding(vertical = 5.dp),
                                            color = LocalContentColor.current.copy(alpha = .22f),
                                        )
                                    }
                                val photo = message.file
                                if (!vm.hidden && !chat.deliveryPaused && !message.recalled && photo?.photoKey != null) {
                                    key(vm.profile, chat.id, topic.id, message.id, photo.photoKey) {
                                        InlinePhoto(
                                            message.text,
                                            vm.reading,
                                            automatic = vm.photoDownloads.automatic,
                                            cached = vm.cachedPhoto(photo) != null,
                                            open = {
                                                vm.post = message.id
                                                vm.popup = Popup.PHOTO
                                            },
                                        ) { automatic ->
                                            vm.photo(chat.id, topic.id, message.id, photo, automatic)
                                        }
                                    }
                                }
                                if (message.isVoice) VoiceBubble(vm, chat, topic, message)
                                else Text(
                                    if (message.recalled || message.voice?.cleaned == true) message.shown()
                                    else if (message.file != null) "▤ " + message.text
                                    else if (message.text.startsWith("sprigs://relay/"))
                                        stringResource(R.string.relay_request)
                                    else message.text,
                                    fontSize = 16.sp,
                                    lineHeight = 22.sp,
                                )
                                Text(
                                    DateFormat.getTimeInstance(DateFormat.SHORT)
                                        .format(Date(message.time)) +
                                        (if (message.voice?.keep == true)
                                            " · " + stringResource(R.string.voice_kept)
                                        else "") +
                                        (if (message.deliveryUnconfirmed)
                                            " · " + stringResource(R.string.mls_unconfirmed)
                                        else if (message.pending)
                                            " · " + stringResource(R.string.pending_send)
                                        else ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalContentColor.current.copy(alpha = .78f),
                                    modifier = Modifier.align(Alignment.End),
                                )
                            }
                        }
                    }
                }
            }
            if (!atEnd && !vm.searching) {
                val latest = stringResource(R.string.latest_chat)
                FilledTonalButton(
                    onClick = {
                        vm.reveal = null
                        scope.launch { scroll.scrollToItem(0) }
                    },
                    modifier =
                        Modifier.align(Alignment.BottomCenter).semantics {
                            contentDescription = latest
                        },
                ) {
                    Icon(painterResource(R.drawable.expand), null, Modifier.size(18.dp))
                    Text(if (topic.unread > 0) "  " + topic.unread else latest)
                }
            }
        }
    if (!chat.closed && !chat.deliveryPaused)
        topic.quoted(topic.replying)?.let { original ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        original.writer,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        original.shown(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton({ vm.perform { reply(chat.id, topic.id, "") } }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
    if (chat.closed) Small(stringResource(R.string.closed), Modifier.padding(12.dp))
    else if (chat.replacing) Small(stringResource(R.string.renew_wait), Modifier.padding(12.dp))
    else if (chat.deliveryPaused)
        Small(stringResource(R.string.service_paused), Modifier.padding(12.dp))
    else {
        val place = Place(vm.profile, chat.id, topic.id)
        // Leaving this topic turns the microphone off. What was said waits here.
        DisposableEffect(place) { onDispose { vm.voices.leave() } }
        if (vm.voices.problem != 0) Small(stringResource(vm.voices.problem))
        if (vm.voices.place == place || place in vm.voices.drafts) VoicePanel(vm, place)
        else Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LaunchedEffect(place) { vm.record(NavigationEvent.COMPOSER_READY) }
            key(chat.id, topic.id) { Attach(vm, chat, topic) }
            OutlinedTextField(
                vm.draft,
                { if (it.length <= 12000) vm.edit(it) },
                Modifier.weight(1f),
                shape = shape,
                maxLines = 4,
                placeholder = { Text(stringResource(R.string.send_hint)) },
            )
            // One button, for whichever makes sense.
            if (vm.draft.isBlank()) RecordButton(vm, place)
            else FilledIconButton(
                { vm.sendNow(vm.draft) },
                enabled = vm.draft.isNotBlank() && !vm.busy,
                modifier = Modifier.size(48.dp),
                colors =
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = citrus,
                        contentColor = ink,
                    ),
            ) {
                Icon(
                    painterResource(R.drawable.send_arrow),
                    stringResource(R.string.send),
                    Modifier.size(25.dp),
                )
            }
        }
    }
}
