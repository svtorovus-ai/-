package ua.callnotes.whisper

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder

/**
 * Декодує будь-що, що вміє MediaCodec (m4a/aac/amr/mp3/ogg/opus/wav), у 16 кГц моно float
 * і віддає шматками по [chunkSeconds] секунд — щоб годинна розмова не з'їла всю пам'ять.
 */
class AudioDecoder(private val file: File, private val chunkSeconds: Int = 600) {

    fun durationMs(): Long {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(file.absolutePath)
            val idx = audioTrack(ex)
            if (idx < 0) 0 else ex.getTrackFormat(idx).getLong(MediaFormat.KEY_DURATION) / 1000
        } catch (e: Exception) { 0 } finally { ex.release() }
    }

    /** onChunk(samples16k, offsetMs) */
    fun decode(onChunk: (FloatArray, Long) -> Unit) {
        val ex = MediaExtractor()
        ex.setDataSource(file.absolutePath)
        val track = audioTrack(ex)
        require(track >= 0) { "У файлі немає аудіодоріжки" }
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        val mime = fmt.getString(MediaFormat.KEY_MIME)!!
        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(fmt, null, null, 0)
        codec.start()

        var srcRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var pcmFloat = false
        val resampler = Resampler()
        val chunkLen = TARGET_RATE * chunkSeconds
        var buf = FloatArray(chunkLen)
        var filled = 0
        var emittedSamples = 0L

        fun push(v: Float) {
            buf[filled++] = v
            if (filled == chunkLen) {
                onChunk(buf, emittedSamples * 1000 / TARGET_RATE)
                emittedSamples += filled
                buf = FloatArray(chunkLen)
                filled = 0
            }
        }

        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        try {
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val size = ex.readSampleData(inBuf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = codec.outputFormat
                        srcRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        pcmFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            of.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                    }
                    outIdx >= 0 -> {
                        val out = codec.getOutputBuffer(outIdx)!!.order(ByteOrder.LITTLE_ENDIAN)
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        resampler.srcRate = srcRate
                        if (pcmFloat) {
                            val fb = out.asFloatBuffer()
                            while (fb.remaining() >= channels) {
                                var s = 0f
                                repeat(channels) { s += fb.get() }
                                resampler.feed(s / channels, ::push)
                            }
                        } else {
                            val sb = out.asShortBuffer()
                            while (sb.remaining() >= channels) {
                                var s = 0f
                                repeat(channels) { s += sb.get() / 32768f }
                                resampler.feed(s / channels, ::push)
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            if (filled > TARGET_RATE / 2) onChunk(buf.copyOf(filled), emittedSamples * 1000 / TARGET_RATE)
        } finally {
            codec.stop(); codec.release(); ex.release()
        }
    }

    private fun audioTrack(ex: MediaExtractor): Int {
        for (i in 0 until ex.trackCount) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) return i
        }
        return -1
    }

    /** Лінійний ресемплер зі станом між буферами. Для мови і whisper — більш ніж достатньо. */
    private class Resampler {
        var srcRate = TARGET_RATE
        private var pos = 0.0     // позиція наступного вихідного семпла у вхідних семплах
        private var prev = 0f
        private var index = 0L    // номер поточного вхідного семпла

        fun feed(x: Float, out: (Float) -> Unit) {
            if (srcRate == TARGET_RATE) { out(x); return }
            val step = srcRate.toDouble() / TARGET_RATE
            // інтерполюємо між prev (index-1) і x (index)
            while (pos <= index) {
                val frac = (pos - (index - 1)).toFloat().coerceIn(0f, 1f)
                out(prev + (x - prev) * frac)
                pos += step
            }
            prev = x
            index++
        }
    }

    companion object { const val TARGET_RATE = 16_000 }
}
