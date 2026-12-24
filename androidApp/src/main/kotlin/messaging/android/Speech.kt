package messaging.android

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import messaging.client.VOICE_BARS
import messaging.client.voiceWave

/** One channel of a voice message, in memory only. */
internal class Sound(val samples: ShortArray, val rate: Int) {
    val seconds
        get() = samples.size.toDouble() / rate

    val wave
        get() = voiceWave(VOICE_BARS, samples.size) { samples[it] / 32768f }

    /** At the rate every recognizer takes. Averages what falls together, so nothing whistles. */
    fun forSpeech(): ShortArray {
        val size = (samples.size.toLong() * SPEECH_RATE / rate).toInt()
        return ShortArray(size) { i ->
            val from = (i.toLong() * rate / SPEECH_RATE).toInt()
            val to = ((i + 1L) * rate / SPEECH_RATE).toInt().coerceIn(from + 1, samples.size.coerceAtLeast(from + 1))
            var sum = 0L
            for (j in from until to) sum += samples.getOrElse(j) { 0 }
            (sum / (to - from)).toInt().toShort()
        }
    }
}

private const val SPEECH_RATE = 16000

// More than a pipe holds, so the last write ends only once the recognizer has read the message.
private const val SILENCE = SPEECH_RATE * 5

private const val LONGEST = 600

/** Decodes with the system's own codecs. Not on the main thread. */
internal fun decodeSound(bytes: ByteArray): Sound {
    val source = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        source.setDataSource(MediaBytes(bytes))
        val track =
            (0 until source.trackCount).first {
                source.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            }
        source.selectTrack(track)
        val input = source.getTrackFormat(track)
        val decoder = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME)!!)
        codec = decoder
        decoder.configure(input, null, null, 0)
        decoder.start()
        var rate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var out = ShortArray(rate * 30)
        var size = 0
        val info = MediaCodec.BufferInfo()
        var fed = false
        var idle = 0
        while (true) {
            if (!fed) {
                val slot = decoder.dequeueInputBuffer(10000)
                if (slot >= 0) {
                    val n = source.readSampleData(decoder.getInputBuffer(slot)!!, 0)
                    if (n < 0) {
                        decoder.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        fed = true
                    } else {
                        decoder.queueInputBuffer(slot, 0, n, source.sampleTime, 0)
                        source.advance()
                    }
                }
            }
            val slot = decoder.dequeueOutputBuffer(info, 10000)
            if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                rate = decoder.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = decoder.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val encoding =
                    if (decoder.outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING))
                        decoder.outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    else AudioFormat.ENCODING_PCM_16BIT
                check(encoding == AudioFormat.ENCODING_PCM_16BIT)
            }
            // A damaged file must not keep this waiting for ever.
            if (slot < 0) {
                check(++idle < 500)
                continue
            }
            idle = 0
            val pcm: ByteBuffer = decoder.getOutputBuffer(slot)!!
            pcm.position(info.offset).limit(info.offset + info.size)
            val shorts = pcm.order(ByteOrder.nativeOrder()).asShortBuffer()
            val count = shorts.remaining() / channels
            check(size + count <= rate * LONGEST)
            if (size + count > out.size) out = out.copyOf(maxOf(out.size * 2, size + count))
            for (i in 0 until count) out[size++] = shorts.get(i * channels)
            decoder.releaseOutputBuffer(slot, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        check(size > 0)
        return Sound(out.copyOf(size), rate)
    } finally {
        runCatching { codec?.stop() }
        codec?.release()
        source.release()
    }
}

/**
 * Speech to text by this device or not at all. Android can take a recording only since version 13,
 * and only its on-device recognizer promises that the audio stays here. A missing language is not
 * downloaded, because that would ask someone.
 */
internal object OfflineSpeech {
    fun possible(ctx: Context) =
        Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)

    /** The reader's own languages that are installed for it. On the main thread. */
    suspend fun languages(ctx: Context): List<Locale> {
        if (Build.VERSION.SDK_INT < 33 || !possible(ctx)) return emptyList()
        return runCatching { withTimeoutOrNull(5000) { installed(ctx) } }.getOrNull().orEmpty()
    }

    @RequiresApi(33)
    private suspend fun installed(ctx: Context): List<Locale> {
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        try {
            val list = ctx.resources.configuration.locales
            val own = (0 until list.size()).map { list[it] }.take(6)
            val support =
                suspendCancellableCoroutine { next ->
                    recognizer.checkRecognitionSupport(
                        request(own.first()),
                        ctx.mainExecutor,
                        object : RecognitionSupportCallback {
                            override fun onSupportResult(result: RecognitionSupport) {
                                if (next.isActive) next.resume(result.installedOnDeviceLanguages)
                            }

                            override fun onError(error: Int) {
                                if (next.isActive) next.resume(emptyList())
                            }
                        },
                    )
                }
            return own.filter { want ->
                    support.any { Locale.forLanguageTag(it).let { l ->
                        l.language == want.language && (l.country.isEmpty() || l.country == want.country)
                    } }
                }
                .take(3)
        } finally {
            recognizer.destroy()
        }
    }

    private fun request(language: Locale) =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.toLanguageTag())
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)

    /** On the main thread. Needs the microphone permission, although it only hears [sound]. */
    suspend fun write(ctx: Context, sound: Sound, language: Locale): String {
        if (Build.VERSION.SDK_INT < 33 || !possible(ctx)) throw UnsupportedOperationException()
        val (read, write) = ParcelFileDescriptor.createPipe()
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        return coroutineScope {
            var taken = 0
            val feeding =
                launch(Dispatchers.IO) {
                    runCatching {
                        ParcelFileDescriptor.AutoCloseOutputStream(write).use { pipe ->
                            val speech = sound.forSpeech() + ShortArray(SILENCE)
                            val part = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
                            for (sample in speech) {
                                part.putShort(sample)
                                if (!part.hasRemaining()) {
                                    ensureActive()
                                    pipe.write(part.array())
                                    taken += part.capacity()
                                    part.clear()
                                }
                            }
                            pipe.write(part.array(), 0, part.position())
                        }
                    }
                }
            // A recognizer that doesn't know this source would open the microphone instead. It then
            // reads nothing here, and is stopped before it can say anything.
            val guard = launch {
                delay(3000)
                // Fails everything here, which ends the recognizer and its microphone as well.
                check(!feeding.isActive || taken > 65536 + 8192)
            }
            try {
                val words = listen(recognizer, request(language), read)
                // Words that came without the whole recording are about something else.
                check(feeding.isCompleted)
                words
            } finally {
                guard.cancel()
                recognizer.destroy()
                // Ends a write that nobody reads any more.
                read.close()
                feeding.cancel()
            }
        }
    }

    @RequiresApi(33)
    private suspend fun listen(
        recognizer: SpeechRecognizer,
        intent: Intent,
        audio: ParcelFileDescriptor,
    ): String = suspendCancellableCoroutine { next ->
        val words = mutableListOf<String>()
        fun take(result: Bundle?) {
            result
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let(words::add)
        }
        recognizer.setRecognitionListener(
            object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(level: Float) {}

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {}

                override fun onPartialResults(result: Bundle?) {}

                override fun onEvent(type: Int, params: Bundle?) {}

                override fun onSegmentResults(result: Bundle) = take(result)

                override fun onEndOfSegmentedSession() {
                    if (next.isActive) next.resume(words.joinToString(" "))
                }

                override fun onResults(result: Bundle?) {
                    take(result)
                    if (next.isActive) next.resume(words.joinToString(" "))
                }

                override fun onError(error: Int) {
                    if (!next.isActive) return
                    if (error == SpeechRecognizer.ERROR_NO_MATCH) next.resume("")
                    else next.resumeWithException(IllegalStateException("speech $error"))
                }
            }
        )
        next.invokeOnCancellation { runCatching { recognizer.cancel() } }
        // Segments keep a pause from ending a longer message.
        recognizer.startListening(
            intent
                .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, audio)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(
                    RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SPEECH_RATE)
        )
    }
}
