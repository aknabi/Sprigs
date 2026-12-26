package messaging.android

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import messaging.client.VOICE_BARS
import messaging.client.voiceWave

/** One channel of a voice message, in memory only. */
internal class Sound(val samples: ShortArray, val rate: Int) {
    val seconds
        get() = samples.size.toDouble() / rate

    val wave
        get() = voiceWave(VOICE_BARS, samples.size) { samples[it] / 32768f }
}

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
