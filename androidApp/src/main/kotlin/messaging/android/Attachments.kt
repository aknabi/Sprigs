package messaging.android

import android.media.*
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import kotlinx.coroutines.*
import messaging.client.*

internal class MediaBytes(val bytes: ByteArray) : MediaDataSource() {
    override fun getSize() = bytes.size.toLong()

    override fun close() {}

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position < 0 || position >= bytes.size) return -1
        val length = minOf(size, bytes.size - position.toInt())
        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + length)
        return length
    }
}

@Composable
private fun Play(bytes: ByteArray) {
    val player = remember(bytes) { MediaPlayer() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var playing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                runCatching { player.pause() }
                playing = false
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player.release()
        }
    }
    TextButton({
        runCatching {
                if (playing) {
                    player.pause()
                    playing = false
                } else {
                    player.reset()
                    player.setDataSource(MediaBytes(bytes))
                    player.setOnCompletionListener { playing = false }
                    player.setOnErrorListener { _, _, _ ->
                        playing = false
                        failed = true
                        true
                    }
                    player.setOnPreparedListener { it.start() }
                    player.prepareAsync()
                    playing = true
                }
            }
            .onFailure { failed = true }
    }) {
        Text(stringResource(if (playing) R.string.stop else R.string.play))
    }
    if (failed) Small(stringResource(R.string.media_error))
}

private class Selection(val data: ByteArray, val name: String, val mime: String)

@Composable
private fun Preview(item: Selection) {
    Text(item.name, style = MaterialTheme.typography.titleMedium)
    Small(item.mime + " · " + ((item.data.size + 1023) / 1024) + " KiB")
    if (item.mime.startsWith("image/", ignoreCase = true)) {
        val image by produceState<android.graphics.Bitmap?>(null, item) {
            value = withContext(Dispatchers.Default) { photoBitmap(item.data, 960) }
        }
        image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().heightIn(max = 210.dp)) }
    } else if (item.mime.startsWith("audio/")) Play(item.data)
}

@Composable
internal fun rememberFileSaver(vm: ClientModel, name: String, bytes: ByteArray): () -> Unit {
    val context = LocalContext.current
    val owner = remember { vm.profile }
    val save =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            if (uri != null && !vm.hidden && !vm.locked && owner == vm.profile)
                vm.runAction({
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
                }) {
                    vm.popup = null
                }
        }
    return { save.launch(name.replace(Regex("[^a-zA-Z0-9._ -]"), "_").take(96)) }
}

@Composable
internal fun FileActions(vm: ClientModel, c: Chat, t: Topic, m: Post) {
    val meta = m.file ?: return
    var item by remember(vm.profile, c.id, t.id, m.id, meta.photoKey) {
        mutableStateOf(vm.cachedPhoto(meta)?.let { Selection(it, m.text, meta.type) })
    }
    val current = item
    if (current == null)
        Option(R.string.preview_file) {
            var data = ByteArray(0)
            vm.runAction({ data = download(c.id, t.id, m.id) }) {
                item = Selection(data, m.text, meta.type)
            }
        }
    else {
        Preview(current)
        if (!vm.hidden) {
            val save = rememberFileSaver(vm, m.text, current.data)
            Option(R.string.save_file) { save() }
        }
    }
}

@Composable
internal fun Attach(vm: ClientModel, c: Chat, t: Topic) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }
    var draft by remember(c.id, t.id) { mutableStateOf<Selection?>(null) }
    var capture by remember(c.id, t.id) { mutableStateOf<File?>(null) }
    DisposableEffect(c.id, t.id) { onDispose { capture?.delete() } }
    val camera =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            val file = capture
            capture = null
            if (file != null) {
                try {
                    if (success && !vm.hidden) {
                        require(file.length() in 1..LIMIT.toLong())
                        val data = file.inputStream().use { it.bounded() }
                        require(
                            data.size >= 3 && data[0] == (-1).toByte() && data[1] == (-40).toByte()
                        )
                        draft = Selection(data, "Photo.jpg", "image/jpeg")
                    }
                } catch (_: Exception) {
                    vm.error = R.string.media_error
                } finally {
                    file.delete()
                }
            }
        }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null)
                scope.launch {
                    try {
                        draft =
                            withContext(Dispatchers.IO) {
                                val reader = ctx.contentResolver
                                val mime = reader.getType(uri) ?: "application/octet-stream"
                                val name =
                                    reader
                                        .query(
                                            uri,
                                            arrayOf(OpenableColumns.DISPLAY_NAME),
                                            null,
                                            null,
                                            null,
                                        )
                                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                                Selection(
                                    reader.openInputStream(uri)!!.use { it.bounded() },
                                    name ?: "File",
                                    mime,
                                )
                            }
                    } catch (_: Exception) {
                        vm.error = R.string.media_error
                    }
                }
        }
    IconButton(onClick = { picking = true }, modifier = Modifier.width(38.dp)) {
        Text("+", fontSize = 28.sp, color = MaterialTheme.colorScheme.primary)
    }
    if (picking)
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.attach)) },
            text = {
                Column {
                    Small(stringResource(R.string.file_limit))
                    Option(R.string.pick_photo) {
                        picking = false
                        picker.launch(arrayOf("image/*", "video/*"))
                    }
                    if (!vm.hidden)
                        Option(R.string.take_photo) {
                            picking = false
                            runCatching {
                                    val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
                                    val file = File.createTempFile("photo-", ".jpg", dir)
                                    capture = file
                                    camera.launch(
                                        FileProvider.getUriForFile(
                                            ctx,
                                            ctx.packageName + ".camera",
                                            file,
                                        )
                                    )
                                }
                                .onFailure {
                                    capture?.delete()
                                    capture = null
                                    vm.error = R.string.media_error
                                }
                        }
                    Option(R.string.pick_file) {
                        picking = false
                        picker.launch(arrayOf("*/*"))
                    }
                }
            },
            confirmButton = {
                TextButton({ picking = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    draft?.let { file ->
        AlertDialog(
            onDismissRequest = { if (!vm.busy) draft = null },
            title = { Text(c.called + " · " + t.label()) },
            text = {
                Column {
                    Preview(file)
                    ErrorLine(vm)
                }
            },
            confirmButton = {
                TextButton(
                    {
                        var sent = ""
                        vm.runAction({ sent = attach(c.id, t.id, file.name, file.mime, file.data) }) {
                            vm.sentPhoto(sent, file.data)
                            draft = null
                        }
                    },
                    enabled = !vm.busy,
                ) {
                    Text(stringResource(R.string.send))
                }
            },
            dismissButton = {
                TextButton({ draft = null }, enabled = !vm.busy) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
