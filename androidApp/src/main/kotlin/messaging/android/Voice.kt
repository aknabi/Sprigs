package messaging.android

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import kotlinx.coroutines.*
import messaging.client.*

/** Where a recording belongs. It never moves to another chat, topic or profile. */
internal data class Place(val profile: String, val chat: String, val topic: String)

internal class VoiceDraft(val data: ByteArray, val wave: String, val seconds: Double) {
    val id = java.util.UUID.randomUUID().toString()
}

internal fun clock(seconds: Double) =
    String.format(Locale.ROOT, "%d:%02d", seconds.toInt() / 60, seconds.toInt() % 60)

// Recordings pass through a file. One can be left if the app was killed meanwhile.
private var swept = false

private fun sweep(app: Application) {
    if (swept) return
    swept = true
    app.cacheDir.listFiles { _, name -> name.startsWith("voice-") }.orEmpty().forEach { it.delete() }
}

/** One recording and one sound at a time. What waits for review outlasts a rotation. */
internal class Voices(private val app: Application, private val scope: CoroutineScope) {
    // Recording
    var place by mutableStateOf<Place?>(null)
        private set

    var waiting by mutableStateOf(false)
        private set

    var levels by mutableStateOf(List(VOICE_BARS) { 0f })
        private set

    var elapsed by mutableDoubleStateOf(0.0)
        private set

    /** Finished ones wait in memory, each where it was made. */
    val drafts = mutableStateMapOf<Place, VoiceDraft>()
    var problem by mutableIntStateOf(0)
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var timing: Job? = null
    private val heard = mutableListOf<Float>()

    init {
        sweep(app)
    }

    /** Before the system asks for permission. Leaving meanwhile takes this back. */
    fun ask(here: Place) {
        finish(true)
        stop()
        problem = 0
        waiting = true
        place = here
    }

    fun answered(here: Place, allowed: Boolean) {
        // Permission can come long after its question was left.
        if (place != here || !waiting) return
        if (!allowed) return fail()
        val target = File.createTempFile("voice-", ".m4a", app.cacheDir)
        file = target
        try {
            @Suppress("DEPRECATION")
            val next = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(app) else MediaRecorder()
            recorder = next
            next.setAudioSource(MediaRecorder.AudioSource.MIC)
            next.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            next.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            next.setAudioEncodingBitRate(64000)
            next.setAudioSamplingRate(44100)
            next.setMaxDuration(VOICE_LIMIT)
            next.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) finish(true)
            }
            next.setOnErrorListener { _, _, _ -> finish(true) }
            next.setOutputFile(target.path)
            next.prepare()
            next.start()
        } catch (_: Exception) {
            recorder?.release()
            recorder = null
            target.delete()
            file = null
            return fail()
        }
        waiting = false
        heard.clear()
        levels = List(VOICE_BARS) { 0f }
        elapsed = 0.0
        val begun = android.os.SystemClock.elapsedRealtime()
        timing =
            scope.launch {
                while (isActive) {
                    delay(100)
                    val level = (recorder ?: break).maxAmplitude / 32767f
                    heard.add(level)
                    levels = levels.drop(1) + level
                    elapsed = (android.os.SystemClock.elapsedRealtime() - begun) / 1000.0
                }
            }
    }

    private fun fail() {
        place = null
        waiting = false
        problem = R.string.voice_unavailable
    }

    /** Turns the microphone off at once. */
    fun finish(keep: Boolean) {
        val here = place ?: return
        place = null
        waiting = false
        timing?.cancel()
        val active = recorder ?: return
        recorder = null
        val source = file
        file = null
        try {
            active.stop()
            if (keep && source != null) {
                val data = source.inputStream().use { it.bounded() }
                check(data.isNotEmpty() && elapsed >= .3)
                drafts[here] =
                    VoiceDraft(data, voiceWave(VOICE_BARS, heard.size) { heard[it] }, elapsed)
            }
        } catch (_: Exception) {
            // Stopping right after the start throws too. There is nothing to review then.
            if (keep) problem = R.string.voice_nothing
        } finally {
            active.release()
            source?.delete()
        }
    }

    // Playing
    var id by mutableStateOf("")
        private set

    var playing by mutableStateOf(false)
        private set

    var loading by mutableStateOf(false)
        private set

    var position by mutableDoubleStateOf(0.0)
        private set

    var seconds by mutableDoubleStateOf(0.0)
        private set

    var speed by mutableFloatStateOf(VOICE_SPEEDS.first())
        private set

    /** The message that couldn't be played, and why. */
    var trouble by mutableStateOf<Pair<String, Int>?>(null)
    private var player: MediaPlayer? = null
    private var work: Job? = null

    fun stop() {
        work?.cancel()
        player?.release()
        player = null
        id = ""
        playing = false
        loading = false
        position = 0.0
    }

    fun toggle(next: String, learn: (String, Double) -> Unit, load: suspend () -> ByteArray) {
        trouble = null
        val now = player
        if (id == next && now != null) {
            if (now.isPlaying) now.pause() else begin(now)
            follow()
            return
        }
        stop()
        id = next
        loading = true
        work =
            scope.launch {
                try {
                    val data = load()
                    val sound = withContext(Dispatchers.Default) { decodeSound(data) }
                    // Only the newest press counts.
                    if (id != next) return@launch
                    learn(sound.wave, sound.seconds)
                    val fresh = MediaPlayer()
                    player = fresh
                    fresh.setDataSource(MediaBytes(data))
                    fresh.setOnCompletionListener {
                        if (player === fresh) {
                            fresh.seekTo(0)
                            position = 0.0
                            playing = false
                        }
                    }
                    fresh.setOnErrorListener { _, _, _ ->
                        if (player === fresh) broken(next, R.string.voice_broken)
                        true
                    }
                    withContext(Dispatchers.IO) { fresh.prepare() }
                    if (player !== fresh) return@launch
                    seconds = fresh.duration / 1000.0
                    loading = false
                    begin(fresh)
                    follow()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: MediaGone) {
                    broken(next, R.string.voice_gone)
                } catch (_: DownloadLimited) {
                    broken(next, R.string.media_limited)
                } catch (_: RelayPaused) {
                    broken(next, R.string.service_paused)
                } catch (_: Exception) {
                    broken(next, R.string.voice_broken)
                }
            }
    }

    private fun broken(which: String, why: Int) {
        if (id != which) return
        stop()
        trouble = which to why
    }

    private fun begin(now: MediaPlayer) {
        // Setting a speed starts a prepared player by itself.
        now.playbackParams = now.playbackParams.setSpeed(speed)
        now.start()
    }

    private fun follow() {
        work?.cancel()
        playing = player?.isPlaying == true
        work =
            scope.launch {
                while (isActive) {
                    val now = player ?: return@launch
                    position = now.currentPosition / 1000.0
                    playing = now.isPlaying
                    if (!playing) return@launch
                    delay(100)
                }
            }
    }

    fun seek(to: Double) {
        val now = player ?: return
        now.seekTo((to * 1000).toInt().coerceIn(0, now.duration))
        position = to
    }

    fun faster() {
        speed = VOICE_SPEEDS[(VOICE_SPEEDS.indexOf(speed) + 1) % VOICE_SPEEDS.size]
        player?.takeIf { it.isPlaying }?.let { it.playbackParams = it.playbackParams.setSpeed(speed) }
    }

    // Writing out
    var writing by mutableStateOf("")
        private set

    var unwritten by mutableStateOf("")
        private set

    private var scribe: Job? = null

    fun write(
        which: String,
        language: Locale,
        load: suspend () -> ByteArray,
        done: (String) -> Unit,
    ) {
        if (writing.isNotEmpty()) return
        stop()
        writing = which
        unwritten = ""
        scribe =
            scope.launch {
                try {
                    val data = load()
                    val sound = withContext(Dispatchers.Default) { decodeSound(data) }
                    val words = withTimeout(300_000) { OfflineSpeech.write(app, sound, language) }
                    if (words.isEmpty()) unwritten = which else done(words.take(12000))
                } catch (e: TimeoutCancellationException) {
                    unwritten = which
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    unwritten = which
                } finally {
                    writing = ""
                }
            }
    }

    fun cancelWriting() {
        scribe?.cancel()
    }

    /** Another topic, page or app. What was recorded so far waits where it was made. */
    fun leave() {
        finish(true)
        stop()
        cancelWriting()
        problem = 0
    }

    /** A lock, a hidden inbox or another profile. Nothing of it stays. */
    fun forget() {
        finish(false)
        stop()
        cancelWriting()
        drafts.clear()
        problem = 0
        trouble = null
    }
}

private fun Context.mayRecord() =
    checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

@Composable
private fun Bars(heights: List<Float>, played: Float, modifier: Modifier) {
    val done = MaterialTheme.colorScheme.primary
    val rest = LocalContentColor.current.copy(alpha = .4f)
    Canvas(modifier.height(30.dp)) {
        val step = size.width / heights.size
        val wide = (step * .6f).coerceAtMost(4.dp.toPx())
        heights.forEachIndexed { i, height ->
            val tall = (size.height * height).coerceAtLeast(3.dp.toPx())
            drawRoundRect(
                if (i < played * heights.size) done else rest,
                Offset(i * step, (size.height - tall) / 2),
                Size(wide, tall),
                CornerRadius(wide / 2),
            )
        }
    }
}

/** Play, position and speed. The same for a message and for a recording under review. */
@Composable
internal fun VoiceControls(
    voices: Voices,
    id: String,
    wave: String,
    seconds: Double,
    learn: (String, Double) -> Unit,
    load: suspend () -> ByteArray,
) {
    val here = voices.id == id
    val total = if (here && voices.seconds > 0) voices.seconds else seconds
    val at = if (here) voices.position else 0.0
    val heights =
        remember(wave) {
            if (wave.length == VOICE_BARS) wave.map { .1f + it.digitToInt(16) * .06f }
            else List(VOICE_BARS) { .2f }
        }
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(
                { voices.toggle(id, learn, load) },
                Modifier.size(48.dp),
                enabled = !(here && voices.loading),
            ) {
                val on = here && voices.playing
                Icon(
                    painterResource(if (on) R.drawable.pause else R.drawable.play),
                    stringResource(if (on) R.string.voice_pause else R.string.voice_play),
                )
            }
            val label = stringResource(R.string.voice_position)
            val spoken = clock(at) + " / " + clock(total)
            Bars(
                heights,
                if (total > 0) (at / total).toFloat() else 0f,
                Modifier.weight(1f)
                    .semantics {
                        contentDescription = label
                        stateDescription = spoken
                        progressBarRangeInfo =
                            ProgressBarRangeInfo(at.toFloat(), 0f..total.toFloat().coerceAtLeast(.1f))
                        if (here)
                            setProgress {
                                voices.seek(it.toDouble())
                                true
                            }
                    }
                    .pointerInput(here, total) {
                        if (here)
                            detectTapGestures { voices.seek((it.x / size.width) * total) }
                    }
                    .pointerInput(here, total) {
                        if (here)
                            detectHorizontalDragGestures { change, _ ->
                                voices.seek(
                                    (change.position.x / size.width).coerceIn(0f, 1f) * total
                                )
                            }
                    },
            )
            if (total > 0)
                Text(
                    if (here) spoken else clock(total),
                    Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelSmall,
                )
            val pace = java.text.NumberFormat.getInstance().format(voices.speed) + "×"
            val rate = stringResource(R.string.voice_speed, pace)
            TextButton(
                voices::faster,
                Modifier.widthIn(min = 48.dp).semantics { contentDescription = rate },
                contentPadding = PaddingValues(0.dp),
            ) {
                Text(pace, color = LocalContentColor.current)
            }
        }
        voices.trouble?.takeIf { it.first == id }?.let {
            Text(stringResource(it.second), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Records while there is nothing to send. Hands-free, so nothing has to be held. */
@Composable
internal fun RecordButton(vm: ClientModel, place: Place) {
    val ctx = LocalContext.current
    val voices = vm.voices
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            voices.answered(place, it && !vm.locked)
        }
    FilledIconButton(
        {
            voices.ask(place)
            if (ctx.mayRecord()) voices.answered(place, true)
            else ask.launch(Manifest.permission.RECORD_AUDIO)
        },
        Modifier.size(48.dp),
        enabled = !vm.busy,
        colors =
            IconButtonDefaults.filledIconButtonColors(containerColor = citrus, contentColor = ink),
    ) {
        Icon(painterResource(R.drawable.mic), stringResource(R.string.voice), Modifier.size(25.dp))
    }
}

/** Takes the place of the message field while something is recorded or waits for review. */
@Composable
internal fun VoicePanel(vm: ClientModel, place: Place) {
    val voices = vm.voices
    if (voices.place == place) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton({ voices.finish(false) }) { Text(stringResource(R.string.voice_discard)) }
            if (voices.waiting) Text(stringResource(R.string.voice_waiting), Modifier.weight(1f))
            else {
                val label = stringResource(R.string.voice_recording)
                Bars(
                    voices.levels,
                    1f,
                    Modifier.weight(1f).semantics {
                        contentDescription = label
                        liveRegion = LiveRegionMode.Polite
                    },
                )
                Text(
                    clock(voices.elapsed) + " / " + clock(VOICE_LIMIT / 1000.0),
                    style = MaterialTheme.typography.labelMedium,
                )
                Button(
                    { voices.finish(true) },
                    shape = shape,
                    colors = ButtonDefaults.buttonColors(containerColor = citrus, contentColor = ink),
                ) {
                    Text(stringResource(R.string.stop))
                }
            }
        }
        return
    }
    val draft = voices.drafts[place] ?: return
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        VoiceControls(voices, draft.id, draft.wave, draft.seconds, { _, _ -> }) { draft.data }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(
                {
                    voices.stop()
                    voices.drafts.remove(place)
                },
                enabled = !vm.busy,
            ) {
                Text(stringResource(R.string.voice_discard))
            }
            Button(
                { vm.sendVoice(place, draft) },
                enabled = !vm.busy,
                shape = shape,
                colors = ButtonDefaults.buttonColors(containerColor = citrus, contentColor = ink),
            ) {
                Text(stringResource(R.string.send))
            }
        }
    }
}

/** A voice message in the history. Nothing is fetched before someone plays it. */
@Composable
internal fun VoiceBubble(vm: ClientModel, c: Chat, t: Topic, m: Post) {
    val ctx = LocalContext.current
    val voices = vm.voices
    val note = m.voice
    val load: suspend () -> ByteArray = { vm.fetchVoice(c.id, t.id, m.id) }
    VoiceControls(
        voices,
        m.id,
        note?.wave.orEmpty(),
        note?.seconds ?: 0.0,
        { wave, seconds ->
            if (note?.wave.isNullOrEmpty())
                vm.perform { noteVoice(c.id, t.id, m.id) { it.with(wave, seconds) } }
        },
        load,
    )
    val words = note?.words.orEmpty()
    if (words.isNotEmpty()) {
        val label = stringResource(R.string.voice_words, words)
        Text(words, Modifier.semantics { contentDescription = label })
        return
    }
    if (voices.writing == m.id) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.voice_writing),
                Modifier.weight(1f, false).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(voices::cancelWriting) { Text(stringResource(R.string.cancel)) }
        }
        return
    }
    // Once for the model. The answer takes a service of the system.
    LaunchedEffect(Unit) { vm.findLanguages() }
    fun write(language: Locale) =
        voices.write(m.id, language, load) { said ->
            vm.perform { noteVoice(c.id, t.id, m.id) { it.with(words = said) } }
        }
    var wanted by remember { mutableStateOf<Locale?>(null) }
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (it) wanted?.let(::write)
        }
    for (language in vm.languages)
        TextButton({
            // Android asks this of every recognizer, also of one that only gets a recording.
            wanted = language
            if (ctx.mayRecord()) write(language) else ask.launch(Manifest.permission.RECORD_AUDIO)
        }) {
            Text(
                stringResource(R.string.voice_write) +
                    if (vm.languages.size > 1) " · " + language.displayName else "",
                style = MaterialTheme.typography.bodySmall,
                color = LocalContentColor.current,
            )
        }
    if (voices.unwritten == m.id)
        Text(stringResource(R.string.voice_unwritten), style = MaterialTheme.typography.bodySmall)
}

/** What the list and quotes say instead of a file name. */
@Composable
internal fun Post.shown() =
    when {
        recalled -> stringResource(R.string.recalled)
        voice?.cleaned == true -> stringResource(R.string.voice_cleaned)
        isVoice -> {
            val length = voice?.seconds?.takeIf { it > 0 }?.let { " · " + clock(it) }.orEmpty()
            stringResource(R.string.voice_message) + length
        }
        else -> text
    }

@Composable
internal fun VoiceOptions(vm: ClientModel, c: Chat, t: Topic, m: Post) {
    if (!m.isVoice) return
    val keeps = m.voice?.keep == true
    Option(if (keeps) R.string.voice_unkeep else R.string.voice_keep) {
        vm.runAction({ keepVoice(c.id, t.id, m.id, !keeps) }) { vm.popup = null }
    }
    Small(stringResource(if (keeps) R.string.voice_unkeep_info else R.string.voice_keep_info))
    if (!m.voice?.words.isNullOrEmpty())
        Option(R.string.voice_forget) {
            vm.runAction({ noteVoice(c.id, t.id, m.id) { it.with(words = "") } }) {
                vm.popup = null
            }
        }
}

/** Off until someone turns it on, and it says what goes at once. */
@Composable
internal fun VoiceCleanup(vm: ClientModel, state: InboxView) {
    var asked by remember(vm.profile) { mutableStateOf<Pair<Int, Int>?>(null) }
    val scope = rememberCoroutineScope()
    Text(stringResource(R.string.voice_cleanup))
    Column {
        for (days in listOf(0) + VOICE_DAYS)
            Row(
                Modifier.fillMaxWidth()
                    .selectable(
                        state.voiceDays == days,
                        enabled = !vm.busy,
                        role = Role.RadioButton,
                    ) {
                        if (days == 0) vm.runAction({ setVoiceDays(0) })
                        else scope.launch { asked = days to vm.dueVoices(days) }
                    }
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RadioButton(state.voiceDays == days, null)
                Text(span(days))
            }
    }
    asked?.let { (days, due) ->
        AlertDialog(
            onDismissRequest = { asked = null },
            title = { Text(stringResource(R.string.voice_cleanup) + " · " + span(days)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.voice_cleanup_info))
                    Text(
                        if (due == 0) stringResource(R.string.voice_due_none)
                        else stringResource(R.string.voice_due, due),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            confirmButton = {
                TextButton({
                    asked = null
                    vm.runAction({ setVoiceDays(days) })
                }) {
                    Text(
                        if (due == 0) stringResource(R.string.voice_turn_on)
                        else stringResource(R.string.voice_remove_now, due)
                    )
                }
            },
            dismissButton = {
                TextButton({ asked = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun span(days: Int) =
    if (days == 0) stringResource(R.string.voice_never)
    else stringResource(R.string.voice_after, days)
