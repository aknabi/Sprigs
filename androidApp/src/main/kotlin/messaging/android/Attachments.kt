package messaging.android

import android.Manifest
import android.graphics.BitmapFactory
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

private class MediaBytes(val bytes: ByteArray) : MediaDataSource() {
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
    if (item.mime.startsWith("image/")) {
        val image =
            remember(item) {
                val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(item.data, 0, item.data.size, opt)
                if (opt.outWidth in 1..16000 && opt.outHeight in 1..16000) {
                    opt.inJustDecodeBounds = false
                    while (
                        maxOf(opt.outHeight, opt.outWidth) / opt.inSampleSize.coerceAtLeast(1) > 960
                    ) opt.inSampleSize = opt.inSampleSize.coerceAtLeast(1) * 2
                    BitmapFactory.decodeByteArray(item.data, 0, item.data.size, opt)
                        ?.asImageBitmap()
                } else null
            }
        if (image != null) Image(image, null, Modifier.fillMaxWidth().heightIn(max = 210.dp))
    } else if (item.mime.startsWith("audio/")) Play(item.data)
}

@Composable
internal fun FileActions(vm: ClientModel, c: Chat, t: Topic, m: Post) {
    val ctx = LocalContext.current
    val meta = m.file ?: return
    var item by remember(m.id) { mutableStateOf<Selection?>(null) }
    val save =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            if (uri != null && item != null && !vm.hidden)
                vm.runAction({
                    ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(item!!.data) }
                }) {
                    vm.popup = null
                }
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
        if (!vm.hidden)
            Option(R.string.save_file) {
                save.launch(m.text.replace(Regex("[^a-zA-Z0-9._ -]"), "_").take(96))
            }
    }
}

@Suppress("DEPRECATION")
@Composable
internal fun Attach(vm: ClientModel, c: Chat, t: Topic) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }
    var draft by remember(c.id, t.id) { mutableStateOf<Selection?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var path by remember { mutableStateOf<File?>(null) }
    val life = LocalLifecycleOwner.current.lifecycle
    fun finish(keep: Boolean) {
        val active = recorder ?: return
        recorder = null
        val temp = path
        try {
            active.stop()
            if (keep && temp != null) draft = Selection(temp.readBytes(), "Voice.m4a", "audio/mp4")
        } catch (_: Exception) {
            if (keep) vm.error = R.string.media_error
        } finally {
            active.release()
            temp?.delete()
            path = null
        }
    }
    fun start() {
        picking = false
        try {
            val file = File.createTempFile("voice-", ".m4a", ctx.cacheDir)
            path = file
            recorder = MediaRecorder()
            recorder!!.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(64000)
                setMaxDuration(120000)
                setOnInfoListener { _, what, _ ->
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) finish(true)
                }
                setOutputFile(file.path)
                prepare()
                start()
            }
        } catch (_: Exception) {
            finish(false)
            path?.delete()
            vm.error = R.string.media_error
        }
    }
    DisposableEffect(life) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) finish(false)
        }
        life.addObserver(observer)
        onDispose {
            life.removeObserver(observer)
            finish(false)
        }
    }
    val mic =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (it) start() else vm.error = R.string.media_error
        }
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
                    Option(R.string.voice) {
                        picking = false
                        mic.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            },
            confirmButton = {
                TextButton({ picking = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    if (recorder != null)
        AlertDialog(
            onDismissRequest = { finish(false) },
            title = { Text(stringResource(R.string.recording)) },
            confirmButton = {
                TextButton({ finish(true) }) { Text(stringResource(R.string.stop)) }
            },
            dismissButton = {
                TextButton({ finish(false) }) { Text(stringResource(R.string.cancel)) }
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
                        vm.runAction({ attach(c.id, t.id, file.name, file.mime, file.data) }) {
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
