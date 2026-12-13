package messaging.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import messaging.MobileSession
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Demo() } }
    }
}

class ChatModel : ViewModel() {
    val session = MobileSession()
    var expanded by mutableStateOf(false)
    var room by mutableStateOf(session.current())
    var topic by mutableStateOf(session.timeline())
    var error by mutableStateOf(false)
    fun sync() {
        room = session.current()
        topic = session.timeline()
        error = false
    }
}

@Composable
private fun Demo(model: ChatModel = viewModel()) {
    val session=model.session
    val wide=calculatePaneScaffoldDirective(currentWindowAdaptiveInfo()).maxHorizontalPartitions > 1
    val room=model.room
    val topic=model.topic
    BackHandler(enabled=!wide && model.expanded) { model.expanded=false }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(12.dp)) {
            Text(session.productName,style=MaterialTheme.typography.headlineSmall)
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
                    LazyColumn(if(wide) Modifier.width(240.dp) else Modifier.fillMaxWidth()) {
                        items(session.conversations(),key={it.id}) { contact ->
                            TextButton(onClick={
                                session.selectRoom(contact.id);model.expanded=true;model.sync()
                            }) { Text(contact.name) }
                        }
                    }
                }
                if (wide || model.expanded) {
                    LaunchedEffect(room.id,topic.id) { session.read(); model.sync() }
                    Column(Modifier.weight(1f)) {
                        if (!wide) TextButton(onClick={model.expanded=false}) { Text(stringResource(R.string.back)) }
                        Text(room.name,style=MaterialTheme.typography.titleLarge)
                        LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            items(room.topics,key={it.id}) { tab ->
                                FilterChip(tab.id==topic.id, onClick={session.selectTopic(tab.id);model.sync()},
                                    label={ Text(if(tab.id=="main") stringResource(R.string.main) else tab.title) })
                            }
                        }
                        key(room.id,topic.id) {
                            val list=rememberLazyListState()
                            LaunchedEffect(topic.entries.size) {
                                if(topic.entries.isNotEmpty()) list.scrollToItem(topic.entries.lastIndex)
                            }
                            LazyColumn(Modifier.weight(1f),state=list) {
                                items(topic.entries,key={it.id}) { entry ->
                                    Row(Modifier.fillMaxWidth().padding(4.dp),
                                        horizontalArrangement=if(entry.author=="you") Arrangement.End else Arrangement.Start) {
                                        Surface(shape=MaterialTheme.shapes.medium,color=if(entry.author=="you")
                                            MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
                                            Text(entry.body,Modifier.padding(12.dp))
                                        }
                                    }
                                }
                            }
                        }
                        if(model.error) Text(stringResource(R.string.limit))
                        Row {
                            OutlinedTextField(topic.draft,{session.edit(it);model.sync()},Modifier.weight(1f),
                                placeholder={Text(stringResource(R.string.message))},maxLines=4)
                            TextButton(onClick={
                                val sent=session.submit(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))
                                model.sync();model.error=!sent
                            }) { Text(stringResource(R.string.send)) }
                        }
                    }
                }
            }
        }
    }
}
