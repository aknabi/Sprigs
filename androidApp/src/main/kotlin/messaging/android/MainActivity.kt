package messaging.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import messaging.MobileSession
import messaging.Conversation
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val paperColors = lightColorScheme(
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
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) nightColors else paperColors) { Demo() }
        }
    }
}

class ChatModel : ViewModel() {
    val session = MobileSession()
    var expanded by mutableStateOf(false)
    var chat by mutableStateOf(session.current())
    var branch by mutableStateOf(session.timeline())
    var navigationId by mutableStateOf(session.navigationId)
    var error by mutableStateOf(false)
    fun sync() {
        chat = session.current()
        branch = session.timeline()
        navigationId = session.navigationId
        error = false
    }
    fun openChat(id: String, unreadOnly: Boolean = false) {
        if (unreadOnly) session.selectUnread(id) else session.selectChat(id)
        expanded = true
        sync()
    }
}

@Composable
private fun NameRow(chat: Conversation, model: ChatModel, header: Boolean = false) {
    val newest = stringResource(R.string.latest_unread)
    val action = when {
        chat.draftBranchId != null -> stringResource(R.string.resume_draft)
        chat.unread > 0 -> newest
        else -> stringResource(R.string.open_main)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { model.openChat(chat.id) }, modifier = Modifier.weight(1f)) {
            Text(chat.name, Modifier.weight(1f).semantics { contentDescription = "${chat.name}, $action" },
                style = if (header) MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Serif)
                        else MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (chat.draftBranchId != null) Text("✎")
        }
        if (chat.unread > 0) {
            FilledTonalButton(onClick = { model.openChat(chat.id, unreadOnly = true) },
                contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text(chat.unread.toString(), Modifier.semantics {
                    contentDescription = "${chat.name}, ${chat.unread}, $newest"
                })
            }
        }
    }
}

@Composable
private fun Demo(model: ChatModel = viewModel()) {
    val session=model.session
    val wide=calculatePaneScaffoldDirective(currentWindowAdaptiveInfo()).maxHorizontalPartitions > 1
    val chat=model.chat
    val branch=model.branch
    val navigationId = model.navigationId
    BackHandler(enabled=!wide && model.expanded) { model.expanded=false }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(12.dp)) {
            Text(session.productName,fontFamily=FontFamily.Serif,style=MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.sample))
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                for (key in listOf("personal","work")) {
                    FilterChip(session.profile==key, onClick={
                        session.switchProfile(key);model.expanded=false;model.sync()
                    },label={Text(stringResource(if (key=="personal") R.string.personal else R.string.work))})
                }
            }
            Row(Modifier.fillMaxSize()) {
                if (wide || !model.expanded) {
                    val contacts = session.conversations()
                    LazyColumn(if(wide) Modifier.width(240.dp) else Modifier.fillMaxWidth()) {
                        items(contacts,key={it.id}) { contact ->
                            NameRow(contact, model)
                        }
                    }
                }
                if (wide || model.expanded) {
                    LaunchedEffect(chat.id,branch.id) { session.read(); model.sync() }
                    Column(Modifier.weight(1f)) {
                        if (!wide) TextButton(onClick={model.expanded=false}) { Text(stringResource(R.string.back)) }
                        NameRow(chat, model, header = true)
                        LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            items(chat.branches,key={it.id}) { tab ->
                                FilterChip(tab.id==branch.id, onClick={session.selectBranch(tab.id);model.sync()},
                                    label = {
                                        val title = if (tab.id == "main") stringResource(R.string.main) else tab.title
                                        val label = if (tab.unread > 0) "$title (${tab.unread})" else title
                                        if (tab.draftOrder > 0) {
                                            val draft = stringResource(R.string.draft)
                                            Text("$label ✎", Modifier.semantics { contentDescription = "$label, $draft" })
                                        } else Text(label)
                                    })
                            }
                        }
                        key(chat.id,branch.id) {
                            val list=rememberLazyListState()
                            LaunchedEffect(branch.entries.size, navigationId) {
                                val index = branch.entries.indexOfFirst { it.id == session.entryToReveal }
                                if (index >= 0) list.scrollToItem(index)
                                else if (branch.entries.isNotEmpty()) list.scrollToItem(branch.entries.lastIndex)
                            }
                            LazyColumn(Modifier.weight(1f),state=list) {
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
                                            Text(entry.body,Modifier.padding(12.dp))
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
                            TextButton(onClick={
                                val sent=session.submit(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))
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
