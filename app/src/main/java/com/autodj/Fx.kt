package com.autodj

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.*
import kotlin.random.Random

// Efectos en vivo sobre la música
object Fx {
    val names = listOf("Filter", "Echo", "Delay", "Reverb", "Flanger", "Phaser", "Trans", "Roll", "Noise")
    val on = BooleanArray(9)
    @Volatile var amount = 0.7f
}

class DjFx(deck: Int) : BaseAudioProcessor() {
    val tone = Tone(deck)
    private val frame = FloatArray(2)
    @Volatile var auto = -1
    @Volatile var beatMs = 500f
    private var sr = 44100
    private var ch = 2
    private var n = 0L
    private val was = BooleanArray(9)
    private val now = BooleanArray(9)
    private lateinit var echo: Array<FloatArray>
    private lateinit var delay: Array<FloatArray>
    private lateinit var flan: Array<FloatArray>
    private lateinit var roll: Array<FloatArray>
    private lateinit var comb: Array<Array<FloatArray>>
    private val low = FloatArray(2)
    private val band = FloatArray(2)
    private val damp = FloatArray(2)
    private val ap = Array(2) { FloatArray(4) }
    private val apIn = Array(2) { FloatArray(4) }
    private val fb = FloatArray(2)
    private var rollPos = 0
    private var rollLen = 1
    private var lastNoise = 0f

    override fun onConfigure(f: AudioFormat): AudioFormat {
        if (f.encoding != C.ENCODING_PCM_16BIT || f.channelCount > 2) throw UnhandledAudioFormatException(f)
        sr = f.sampleRate; ch = f.channelCount
        echo = Array(2) { FloatArray(sr * 2) }; delay = Array(2) { FloatArray(sr * 2) }
        flan = Array(2) { FloatArray(sr / 50) }; roll = Array(2) { FloatArray(sr * 2) }
        comb = Array(2) { c -> intArrayOf(1116, 1277, 1422, 1557).map { FloatArray((it + c * 23) * sr / 44100) }.toTypedArray() }
        was.fill(false)
        tone.setup(sr)
        return f
    }

    private fun clear(i: Int) {
        when (i) {
            0 -> { low.fill(0f); band.fill(0f) }
            1 -> echo.forEach { it.fill(0f) }
            2 -> delay.forEach { it.fill(0f) }
            3 -> comb.forEach { c -> c.forEach { it.fill(0f) } }
            4 -> flan.forEach { it.fill(0f) }
            5 -> { ap.forEach { it.fill(0f) }; apIn.forEach { it.fill(0f) }; fb.fill(0f) }
            7 -> { rollPos = 0; rollLen = (beatMs / 2 * sr / 1000).toInt().coerceIn(1, sr * 2) }
        }
    }

    override fun queueInput(input: ByteBuffer) {
        val out = replaceOutputBuffer(input.remaining())
        for (i in 0 until 9) {
            now[i] = Fx.on[i] || auto == i
            if (now[i] && !was[i]) clear(i)
            was[i] = now[i]
        }
        tone.update()
        val k = Fx.amount
        val beat = (beatMs * sr / 1000).toInt().coerceIn(sr / 5, sr)
        while (input.remaining() >= ch * 2) {
            val sweep = (0.5 - 0.5 * cos(2 * PI * (n % (beat * 8L)) / (beat * 8.0))).toFloat()
            val cut = if (now[0]) (2 * sin(PI * (200 + 4500 * sweep) / sr)).toFloat() else 0f
            val lfo = (0.5 + 0.5 * sin(2 * PI * 0.25 * n / sr)).toFloat()
            val noise = if (now[8]) Random.nextFloat() * 2 - 1 else 0f
            val hiss = (noise - lastNoise) * sweep * 0.25f * k
            lastNoise = noise
            for (c in 0 until ch) {
                var x = input.short / 32768f
                if (now[7]) {
                    val p = rollPos % rollLen
                    if (rollPos < rollLen) roll[c][p] = x else x = roll[c][p]
                }
                if (now[0]) {
                    low[c] += cut * band[c]
                    band[c] += cut * (x - low[c] - 0.5f * band[c])
                    x = x * (1 - k) + low[c] * k
                }
                if (now[5]) {
                    val a = 0.15f + 0.75f * lfo
                    var y = x + fb[c] * 0.5f
                    for (s in 0 until 4) {
                        val o = -a * y + apIn[c][s] + a * ap[c][s]
                        apIn[c][s] = y; ap[c][s] = o; y = o
                    }
                    fb[c] = y
                    x = (x + y * k) * 0.75f
                }
                if (now[4]) {
                    val line = flan[c]
                    val d = (sr * (0.0005f + 0.004f * lfo)).toInt()
                    val w = (n % line.size).toInt()
                    val y = line[(w - d + line.size) % line.size]
                    line[w] = x + y * 0.6f * k
                    x = (x + y * k) * 0.7f
                }
                if (now[6] && n % (beat / 4) > beat / 8) x *= 1 - k
                if (now[1]) {
                    val line = echo[c]
                    val w = (n % line.size).toInt()
                    val y = line[(w - beat + line.size) % line.size]
                    damp[c] += (y - damp[c]) * 0.4f
                    line[w] = x + damp[c] * 0.65f
                    x += y * k * 0.8f
                }
                if (now[2]) {
                    val line = delay[c]
                    val w = (n % line.size).toInt()
                    val y = line[(w - beat * 3 / 4 + line.size) % line.size]
                    line[w] = x + y * 0.3f
                    x += y * k * 0.7f
                }
                if (now[3]) {
                    var wet = 0f
                    for (line in comb[c]) {
                        val w = (n % line.size).toInt()
                        val y = line[w]
                        line[w] = x * 0.25f + y * 0.82f
                        wet += y
                    }
                    x = x * (1 - 0.3f * k) + wet * k * 0.6f
                }
                x += hiss
                frame[c] = x
            }
            tone.process(frame, ch)
            for (c in 0 until ch) out.putShort((frame[c] * 32767).toInt().toShort())
            n++
            if (now[7]) rollPos++
        }
        out.flip()
    }
}
