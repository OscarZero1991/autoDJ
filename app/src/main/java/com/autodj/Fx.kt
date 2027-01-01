package com.autodj

import android.media.*
import android.os.Handler
import android.os.Looper
import kotlin.math.*
import kotlin.random.Random

// Efectos generados por código: no necesitan archivos
object Fx {
    private const val SR = 44100
    var volume = 1f
    var sirenSecs = 10
    fun riser(ms: Long) = play(ms) { t, _ -> (Random.nextFloat() * 2 - 1) * t * t * 0.25f }
    fun impact() = play(900) { t, s -> (sin(2 * PI * (90 * s - 30 * s * s)) * (1 - t).pow(2) * 0.6).toFloat() }

    private var fire: AudioTrack? = null
    private var fireStart = 0L

    // Sirena de bomberos larga (10 s). Otro toque la apaga.
    fun siren() {
        val now = System.currentTimeMillis()
        if (now - fireStart < sirenSecs * 1000) {
            runCatching { fire?.stop(); fire?.release() }; fireStart = 0; return
        }
        fireStart = now
        var phase = 0.0
        val len = sirenSecs
        fire = play(len * 1000L) { _, s ->
            val c = s % 3.3
            val k = if (c < 1.4) sin(c / 1.4 * PI / 2) else cos((c - 1.4) / 1.9 * PI / 2)
            phase += 2 * PI * (450 + 850 * k) / SR
            val fade = minOf(1.0, s * 4, (len - s) * 2)
            ((sin(phase) + 0.45 * sin(2 * phase) + 0.25 * sin(3 * phase)) * 0.4 * fade).toFloat()
        }
    }
    fun laser() = tone(500) { s -> 2200 * exp(-6 * s) + 150 }
    fun horn() = play(1200) { _, s -> (if (s % 0.4 < 0.3) listOf(349, 440, 523).sumOf {
        ((s * it) % 1.0) - 0.5 } * 0.35 else 0.0).toFloat() }
    fun scratch() = play(600) { _, s -> ((Random.nextFloat() - 0.5f + sin(2 * PI * 300 * s +
        40 * sin(2 * PI * 4 * s)).toFloat()) * 0.35f * abs(sin(2 * PI * 4 * s)).toFloat()) }

    // Sonidos de cancha
    fun crowd(): Unit { var low = 0f; play(5000) { t, s ->
        low += ((Random.nextFloat() * 2 - 1) - low) * 0.12f
        (low * 2.2f * sin(PI * t).toFloat() * (0.8f + 0.2f * sin(2 * PI * 2.2 * s).toFloat())) } }
    fun drum(): Unit { play(4000) { _, s ->
        val x = s % 1.0
        val hit = doubleArrayOf(0.0, 0.25, 0.5, 0.625, 0.75).last { it <= x }
        val d = x - hit
        (sin(2 * PI * (75 * d - 60 * d * d)) * exp(-14 * d) * 0.9).toFloat() } }

    private fun tone(ms: Long, freq: (Double) -> Double): Unit {
        var phase = 0.0
        play(ms) { _, s -> phase += 2 * PI * freq(s) / SR; (sin(phase) * 0.5).toFloat() }
    }

    private fun play(ms: Long, gen: (Float, Double) -> Float): AudioTrack {
        val n = (SR * ms / 1000).toInt()
        val data = ShortArray(n) { (gen(it / n.toFloat(), it / SR.toDouble()) * 32000).coerceIn(-32767f, 32767f).toInt().toShort() }
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2).build()
        t.write(data, 0, n); t.setVolume(volume * 0.7f); t.play()
        Handler(Looper.getMainLooper()).postDelayed({ t.release() }, ms + 300)
        return t
    }
}
