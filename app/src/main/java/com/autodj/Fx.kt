package com.autodj

import android.media.*
import android.os.Handler
import android.os.Looper
import kotlin.math.*
import kotlin.random.Random

// Efectos generados por código: no necesitan archivos
object Fx {
    private const val SR = 44100
    fun riser(ms: Long) = play(ms) { t, _ -> (Random.nextFloat() * 2 - 1) * t * t * 0.25f }
    fun impact() = play(900) { t, s -> (sin(2 * PI * (90 * s - 30 * s * s)) * (1 - t).pow(2) * 0.6).toFloat() }

    private fun play(ms: Long, gen: (Float, Double) -> Float) {
        val n = (SR * ms / 1000).toInt()
        val data = ShortArray(n) { (gen(it / n.toFloat(), it / SR.toDouble()) * 32000).toInt().toShort() }
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2).build()
        t.write(data, 0, n); t.play()
        Handler(Looper.getMainLooper()).postDelayed({ t.release() }, ms + 300)
    }
}
