package messaging.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import messaging.Conversation
import messaging.Timeline
import java.time.LocalTime
import java.time.format.DateTimeFormatter

internal fun nowStamp(): String = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))

@Composable
internal fun InboxList(model: ChatModel, modifier: Modifier, showDetail: Boolean) {
    val session = model.session
    val main = stringResource(R.string.main)
    val results = remember(model.query, model.chat, main) { session.search(model.query, main) }
    LazyColumn(modifier) {
        item {
            OutlinedTextField(
                value = model.query, onValueChange = { model.query = it }, singleLine = true,
                label = { Text(stringResource(R.string.search)) }, modifier = Modifier.fillMaxWidth()
            )
        }
        if (results.isEmpty()) item {
            Text(stringResource(R.string.empty_search), Modifier.padding(12.dp))
        }
        for (group in listOf(false, true)) {
            val matches = results.filter { (it.chat.owner != null) == group }
            if (matches.isEmpty()) continue
            item {
                Text(stringResource(if (group) R.string.groups else R.string.people),
                    Modifier.padding(start = 12.dp, top = 18.dp),
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            }
            items(matches, key = { it.chat.id }) { result ->
                Column {
                    NameRow(result.chat, model)
                    if (model.query.isNotBlank() || result.chat.id in model.openTopics) {
                        result.branches.forEach { topic ->
                            NavigationDrawerItem(
                                label = { TopicLabel(topic, main) },
                                selected = showDetail && model.chat.id == result.chat.id && model.branch.id == topic.id,
                                onClick = {
                                    session.openBranch(result.chat.id, topic.id)
                                    model.showSelection()
                                },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.padding(start = 36.dp).heightIn(min = 48.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TopicLabel(topic: Timeline, main: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (topic.id == "main") main else topic.title, Modifier.weight(1f),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (topic.draftOrder > 0) Icon(painterResource(R.drawable.draft), stringResource(R.string.draft),
            Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        if (topic.muted) Icon(painterResource(R.drawable.bell_off), stringResource(R.string.muted), Modifier.size(16.dp))
        if (topic.unread > 0) Text(topic.unread.toString(), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun TopicActions(model: ChatModel) {
    val session = model.session
    val chat = model.chat
    val branch = model.branch
    val main = stringResource(R.string.main)
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            TextButton(onClick = { menu = true }) {
                Text(if (branch.id == "main") main else branch.title, Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Icon(painterResource(R.drawable.expand), null, Modifier.size(17.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                chat.branches.forEach { item ->
                    DropdownMenuItem(text = { TopicLabel(item, main) }, onClick = {
                        menu = false
                        session.selectBranch(item.id)
                        model.sync()
                    })
                }
            }
        }
        IconButton(onClick = { session.toggleMute(); model.sync() }) {
            Icon(painterResource(if (branch.muted) R.drawable.bell_off else R.drawable.bell),
                stringResource(if (branch.muted) R.string.unmute else R.string.mute))
        }
        TextButton(onClick = { model.topicForm = TopicForm(chat) }) { Text(stringResource(R.string.new_topic)) }
    }
}

// Keep the unsent form in memory through rotation without putting text in saved instance state.
internal data class TopicForm(
    val chat: Conversation,
    val title: String = "",
    val message: String = "",
    val invalid: Boolean = false
)

@Composable
internal fun NewTopicScreen(model: ChatModel, form: TopicForm) {
    val main = stringResource(R.string.main)
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 540.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(stringResource(R.string.new_topic), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.audience) + " · " + form.chat.name, style = MaterialTheme.typography.titleMedium)
                if (form.chat.owner != null) Text(stringResource(R.string.group_audience))
                OutlinedTextField(
                    form.title, { model.topicForm = form.copy(title = it, invalid = false) },
                    Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.topic_title)) }
                )
                OutlinedTextField(
                    form.message, { model.topicForm = form.copy(message = it, invalid = false) },
                    Modifier.fillMaxWidth(), minLines = 3, maxLines = 6,
                    label = { Text(stringResource(R.string.first_message)) }
                )
                if (form.invalid) Text(stringResource(R.string.topic_error), color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { model.topicForm = null }) { Text(stringResource(R.string.cancel)) }
                    Button(onClick = {
                        if (model.session.createTopic(form.chat.id, form.title, main, form.message, nowStamp())) {
                            model.topicForm = null
                            model.showSelection()
                        } else model.topicForm = form.copy(invalid = true)
                    }, enabled = form.title.isNotBlank() && form.message.isNotBlank()) {
                        Text(stringResource(R.string.send))
                    }
                }
            }
        }
    }
}
