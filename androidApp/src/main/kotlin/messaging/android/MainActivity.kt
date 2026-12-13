package messaging.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import messaging.MobileSession
import messaging.Conversation

internal val paperColors = lightColorScheme(
    primary = Color(0xFFA2380A), onPrimary = Color.White,
    surface = Color(0xFFFBFAF6), onSurface = Color(0xFF26221E),
    primaryContainer = Color(0xFF3B2E26), onPrimaryContainer = Color(0xFFFFFAF3),
    surfaceVariant = Color(0xFFEFEBE3), onSurfaceVariant = Color(0xFF26221E),
    secondaryContainer = Color(0xFFFFDFC8), onSecondaryContainer = Color(0xFF512509)
)
private val nightColors = darkColorScheme(
    primary = Color(0xFFFFA66B), onPrimary = Color(0xFF291C11),
    surface = Color(0xFF1E1A17), onSurface = Color(0xFFFBFAF6),
    primaryContainer = Color(0xFF5E3D2B), onPrimaryContainer = Color(0xFFFFFAF3),
    surfaceVariant = Color(0xFF332E29), onSurfaceVariant = Color(0xFFFBFAF6),
    secondaryContainer = Color(0xFF69351B), onSecondaryContainer = Color(0xFFFFDFC8)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) nightColors else paperColors) {
                WithRelayLab { open -> Demo(open) }
            }
        }
    }
}

class ChatModel : ViewModel() {
    val session = MobileSession()
    var expanded by mutableStateOf(false)
    var query by mutableStateOf("")
    var openTopics by mutableStateOf(setOf(session.chatId))
    internal var topicForm by mutableStateOf<TopicForm?>(null)
    var chat by mutableStateOf(session.current())
    var branch by mutableStateOf(session.timeline())
    var navigationId by mutableIntStateOf(session.navigationId)
    var error by mutableStateOf(false)
    fun sync() {
        chat = session.current()
        branch = session.timeline()
        navigationId = session.navigationId
        error = false
    }
    fun openChat(id: String, unreadOnly: Boolean = false) {
        if (unreadOnly) session.selectUnread(id) else session.selectChat(id)
        showSelection()
    }
    fun showSelection() {
        openTopics = openTopics + session.chatId
        expanded = true
        query = ""
        sync()
    }
}

@Composable
internal fun NameRow(chat: Conversation, model: ChatModel, header: Boolean = false) {
    val newest = stringResource(R.string.latest_unread)
    val action = when {
        chat.draftBranchId != null -> stringResource(R.string.resume_draft)
        chat.unread > 0 -> newest
        else -> stringResource(R.string.open_main)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            onClick = { model.openChat(chat.id) }, modifier = Modifier.weight(1f),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
        ) {
            if (!header) {
                val initials = chat.name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase()
                Surface(Modifier.size(34.dp), shape = CircleShape,
                    color = Color(0xFFF87832), contentColor = Color(0xFF24190E)) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(initials, style = MaterialTheme.typography.labelLarge, fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.width(10.dp))
            }
            Text(chat.name, Modifier.weight(1f).semantics { contentDescription = "${chat.name}, $action" },
                style = if (header) MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Serif)
                        else MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (chat.draftBranchId != null) Icon(painterResource(R.drawable.draft), null, Modifier.size(16.dp))
        }
        if (chat.unread > 0) {
            IconButton(onClick = { model.openChat(chat.id, unreadOnly = true) }) {
                Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(chat.unread.toString(), Modifier.padding(horizontal = 8.dp, vertical = 3.dp).semantics {
                        contentDescription = "${chat.name}, ${chat.unread}, $newest"
                    }, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (!header && model.query.isBlank()) {
            val open = chat.id in model.openTopics
            val label = stringResource(if (open) R.string.hide_topics else R.string.show_topics)
            IconButton(onClick = {
                model.openTopics = if (open) model.openTopics - chat.id else model.openTopics + chat.id
            }) {
                Icon(painterResource(if (open) R.drawable.expand else R.drawable.arrow),
                    "$label · ${chat.name}", Modifier.size(18.dp))
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
private fun Demo(openRelay: (() -> Unit)?, model: ChatModel = viewModel()) {
    val session=model.session
    val wide=calculatePaneScaffoldDirective(currentWindowAdaptiveInfo()).maxHorizontalPartitions > 1
    val chat=model.chat
    val branch=model.branch
    val navigationId = model.navigationId
    val showDetail = wide || model.expanded
    val form = model.topicForm
    if (form != null) {
        BackHandler { model.topicForm = null }
        NewTopicScreen(model, form)
        return
    }
    BackHandler(enabled=!wide && model.expanded) { model.expanded=false }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(12.dp)) {
            if (wide || !showDetail) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Image(painterResource(R.drawable.mark), null, Modifier.size(32.dp))
                    Text(session.productName, fontFamily = FontFamily.Serif, style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(R.string.sample), style = MaterialTheme.typography.labelSmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (key in listOf("personal", "work")) {
                        FilterChip(session.profile == key, onClick = {
                            if (key != session.profile) {
                                session.switchProfile(key)
                                model.query = ""
                                model.openTopics = setOf(session.chatId)
                                model.expanded = false
                                model.sync()
                            }
                        }, label = { Text(stringResource(if (key == "personal") R.string.personal else R.string.work)) })
                    }
                    if (openRelay != null) {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = openRelay) { Text(stringResource(R.string.relay_lab)) }
                    }
                }
            }
            Row(Modifier.fillMaxSize()) {
                if (wide || !model.expanded) {
                    InboxList(model, if (wide) Modifier.width(304.dp) else Modifier.fillMaxWidth(), showDetail)
                    if (wide) VerticalDivider(Modifier.padding(horizontal = 10.dp))
                }
                if (showDetail) {
                    LaunchedEffect(chat.id,branch.id) { session.read(); model.sync() }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!wide) TextButton(onClick = { model.expanded = false }) {
                                Text(stringResource(R.string.back))
                            }
                            NameRow(chat, model, header = true)
                        }
                        TopicActions(model)
                        HorizontalDivider()
                        key(chat.id,branch.id) {
                            val list=rememberLazyListState()
                            LaunchedEffect(branch.entries.size, navigationId) {
                                val index = branch.entries.indexOfFirst { it.id == session.entryToReveal }
                                if (index >= 0) list.scrollToItem(index)
                                else if (branch.entries.isNotEmpty()) list.scrollToItem(branch.entries.lastIndex)
                            }
                            LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(vertical = 12.dp)) {
                                items(branch.entries,key={it.id}) { entry ->
                                    Row(Modifier.fillMaxWidth().padding(4.dp),
                                        horizontalArrangement=if(entry.author=="you") Arrangement.End else Arrangement.Start) {
                                        val colors = MaterialTheme.colorScheme
                                        val mine = entry.author == "you"
                                        Surface(
                                            shape = MaterialTheme.shapes.medium,
                                            border = if (entry.id == session.entryToReveal)
                                                BorderStroke(2.dp, colors.primary) else null,
                                            color = if (mine) colors.primaryContainer else colors.surfaceVariant,
                                            contentColor = if (mine) colors.onPrimaryContainer else colors.onSurfaceVariant
                                        ) {
                                            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                                if (chat.owner != null && !mine) {
                                                    Text(session.authorName(entry.author), style = MaterialTheme.typography.labelLarge)
                                                }
                                                Text(entry.body)
                                                Text(entry.stamp, Modifier.align(Alignment.End), style = MaterialTheme.typography.labelSmall,
                                                    color = LocalContentColor.current.copy(alpha = 0.8f))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if(model.error) Text(stringResource(R.string.limit))
                        Row {
                            val focus = remember { FocusRequester() }
                            var editor by remember(navigationId) {
                                mutableStateOf(TextFieldValue(branch.draft, TextRange(branch.draft.length)))
                            }
                            LaunchedEffect(navigationId) { if (session.resumeDraft) focus.requestFocus() }
                            OutlinedTextField(editor, {
                                editor = it
                                session.edit(it.text)
                                model.sync()
                            }, Modifier.weight(1f).focusRequester(focus),
                                placeholder={Text(stringResource(R.string.message))},maxLines=4)
                            TextButton(enabled = editor.text.isNotBlank(), onClick={
                                val sent=session.submit(nowStamp())
                                if (sent) editor = TextFieldValue()
                                model.sync();model.error=!sent
                            }) { Text(stringResource(R.string.send)) }
                        }
                    }
                }
            }
        }
    }
}
