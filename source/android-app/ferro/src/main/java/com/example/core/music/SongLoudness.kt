package com.example.core.music

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * How loud a song is, left and right, all along it: the loudest sample, 0 to 1, of each [STEP_MS]. It fills from the start on,
 * much faster than the song plays, so what plays from the start is there at once.
 */
class SongLoudness(durationMs: Long) {
    private val sides = Array(2) { FloatArray((durationMs.coerceIn(0L, LONGEST_MS) / STEP_MS).toInt() + 1) }

    /** How many steps are read. */
    @Volatile
    var read = 0
        private set

    /** Nothing more will come. */
    @Volatile
    var isDone = false
        private set

    fun at(positionMs: Long): FloatArray {
        val i = (positionMs / STEP_MS).toInt()
        return if (i in 0 until read) floatArrayOf(sides[0][i], sides[1][i]) else floatArrayOf(0f, 0f)
    }

    fun add(positionMs: Long, left: Float, right: Float) {
        val i = (positionMs / STEP_MS).toInt()
        if (i !in sides[0].indices) return
        sides[0][i] = maxOf(sides[0][i], left.coerceIn(0f, 1f))
        sides[1][i] = maxOf(sides[1][i], right.coerceIn(0f, 1f))
        read = maxOf(read, i)
    }

    /** The whole song as [count] bars, the loudest one 1; empty while nothing is read. */
    fun bars(count: Int): List<Float> {
        val until = read
        if (until == 0) return emptyList()
        val all = sides[0].size
        val means = List(count) { n ->
            val from = (n.toLong() * all / count).toInt()
            val to = ((n + 1L) * all / count).toInt().coerceIn(from + 1, all)
            var sum = 0f
            for (i in from until minOf(to, until)) sum += maxOf(sides[0][i], sides[1][i])
            sum / (to - from)
        }
        val most = means.max().coerceAtLeast(0.001f)
        return means.map { it / most }
    }

    companion object {
        const val STEP_MS = 16L
        private const val LONGEST_MS = 6 * 3_600_000L

        /** Starts reading [song] with the phone's own decoder. What it cannot decode stays silent. */
        fun read(context: Context, song: Song, scope: CoroutineScope): SongLoudness {
            val out = SongLoudness(song.durationMs)
            scope.launch(Dispatchers.IO) {
                val extractor = MediaExtractor()
                var codec: MediaCodec? = null
                try {
                    if (song.key.startsWith("content://")) extractor.setDataSource(context, Uri.parse(song.key), null) else extractor.setDataSource(song.key)
                    val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
                    extractor.selectTrack(track)
                    val format = extractor.getTrackFormat(track)
                    codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
                    codec.configure(format, null, null, 0)
                    codec.start()
                    decode(extractor, codec, out) { isActive }
                } catch (_: Exception) {
                    // a file this phone cannot decode: its lamps and its wave stay quiet
                } finally {
                    out.isDone = true
                    codec?.release()
                    extractor.release()
                }
            }
            return out
        }

        private fun decode(extractor: MediaExtractor, codec: MediaCodec, out: SongLoudness, isActive: () -> Boolean) {
            val info = MediaCodec.BufferInfo()
            var fed = false
            var rate = 44_100
            var channels = 2
            var isFloat = false
            while (isActive()) {
                if (!fed) {
                    val i = codec.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val size = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                        fed = size < 0
                        codec.queueInputBuffer(i, 0, maxOf(size, 0), maxOf(extractor.sampleTime, 0L), if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        extractor.advance()
                    }
                }
                val i = codec.dequeueOutputBuffer(info, 5_000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val format = codec.outputFormat
                    rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    isFloat = format.containsKey(MediaFormat.KEY_PCM_ENCODING) && format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                }
                if (i < 0) continue
                val bytes = codec.getOutputBuffer(i)!!.order(ByteOrder.nativeOrder())
                bytes.position(info.offset).limit(info.offset + info.size)
                val samples = if (isFloat) FloatArray(info.size / 4).also { bytes.asFloatBuffer().get(it) }
                else ShortArray(info.size / 2).also { bytes.asShortBuffer().get(it) }.let { s -> FloatArray(s.size) { s[it] / 32_768f } }
                val frames = samples.size / channels
                // a few pieces of each buffer, each no longer than a step
                val piece = (rate * STEP_MS / 1000 / 2).toInt().coerceAtLeast(1)
                for (from in 0 until frames step piece) {
                    var left = 0f
                    var right = 0f
                    for (f in from until minOf(from + piece, frames)) {
                        left = maxOf(left, abs(samples[f * channels]))
                        right = maxOf(right, abs(samples[f * channels + if (channels > 1) 1 else 0]))
                    }
                    out.add(info.presentationTimeUs / 1000 + from * 1000L / rate, left, right)
                }
                codec.releaseOutputBuffer(i, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }
    }
}
