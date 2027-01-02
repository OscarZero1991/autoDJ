package com.autodj

import android.content.Context
import android.media.*
import android.net.Uri
import kotlin.math.abs
import kotlin.math.roundToInt

data class Beat(val period: Double, val first: Double, val wave: FloatArray = FloatArray(0),
    val gain: Float = 1f, val start: Long = 0, val end: Long = 0, val len: Long = 0) // en milisegundos

object Analyzer {
    fun analyze(ctx: Context, uri: Uri, full: Boolean = true): Beat? = runCatching {
        val e = energy(ctx, uri, if (full) 60000 else 6000)
        val top = e.maxOrNull() ?: 1f
        val wave = FloatArray(200) { i -> e.subList(i * e.size / 200, (i + 1) * e.size / 200)
            .average().toFloat().let { v -> if (v.isNaN()) 0f else v / top } }
        // Volumen parejo y silencios de inicio y final
        val quiet = top * 0.05f
        val loud = e.filter { it > quiet }.average().toFloat()
        val gain = if (loud > 0f) (3500f / loud).coerceIn(0.5f, 1.25f) else 1f
        detect(e.take(6000))?.copy(wave = wave, gain = gain, start = maxOf(0, e.indexOfFirst { it > quiet }) * 10L,
            end = (e.indexOfLast { it > quiet } + 1) * 10L, len = e.size * 10L)
    }.getOrNull()

    // Volumen cada 10 ms durante el primer minuto
    private fun energy(ctx: Context, uri: Uri, max: Int): List<Float> {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, uri, null)
            val track = (0 until ex.trackCount).first {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
            val f = ex.getTrackFormat(track)
            ex.selectTrack(track)
            val dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
            codec = dec
            dec.configure(f, null, null, 0); dec.start()
            val out = ArrayList<Float>(6000)
            val info = MediaCodec.BufferInfo()
            var sum = 0f; var n = 0; var eos = false
            var hop = f.getInteger(MediaFormat.KEY_SAMPLE_RATE) / 100 * f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val limit = System.currentTimeMillis() + 40000
            while (out.size < max && System.currentTimeMillis() < limit) {
                if (!eos) {
                    val i = dec.dequeueInputBuffer(5000)
                    if (i >= 0) {
                        val size = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                        eos = size < 0
                        dec.queueInputBuffer(i, 0, maxOf(size, 0), maxOf(ex.sampleTime, 0L),
                            if (eos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        ex.advance()
                    }
                }
                val o = dec.dequeueOutputBuffer(info, 5000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = dec.outputFormat
                    hop = of.getInteger(MediaFormat.KEY_SAMPLE_RATE) / 100 * of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (o >= 0) {
                    val s = dec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                    while (s.hasRemaining()) {
                        sum += abs(s.get().toInt()); n++
                        if (n >= hop) { out.add(sum / n); sum = 0f; n = 0 }
                    }
                    dec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            return out
        } finally { codec?.release(); ex.release() }
    }

    private fun detect(e: List<Float>): Beat? {
        if (e.size < 1000) return null
        val on = FloatArray(e.size) { if (it == 0) 0f else maxOf(0f, e[it] - e[it - 1]) }
        fun corr(l: Int): Double { var s = 0.0; for (i in l until on.size) s += on[i] * on[i - l]; return s / (on.size - l) }
        val best = (33..86).maxByOrNull { corr(it) } ?: return null
        val a = corr(best - 1); val b = corr(best); val c = corr(best + 1)
        val d = a - 2 * b + c
        val p = best + if (d != 0.0) (0.5 * (a - c) / d).coerceIn(-0.5, 0.5) else 0.0
        val first = (0 until best).maxByOrNull { off ->
            var s = 0f; var x = off.toDouble()
            while (x.roundToInt() < on.size) { s += on[x.roundToInt()]; x += p }
            s
        } ?: 0
        return Beat(p * 10, first * 10.0)
    }
}
