package com.autodj

import kotlin.math.*

// Valores de sonido elegidos por el usuario
object Sound {
    val freqs = intArrayOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    val eq = FloatArray(10) // en dB
    val presets = listOf(
        "Plano" to intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
        "Rock" to intArrayOf(4, 3, 2, 0, -2, -1, 1, 3, 4, 4),
        "Cumbia" to intArrayOf(4, 5, 3, 0, -1, 0, 2, 3, 3, 2),
        "Electrónica" to intArrayOf(6, 5, 2, 0, -2, 0, 1, 2, 4, 5),
        "Graves" to intArrayOf(7, 6, 4, 2, 0, 0, 0, 0, 0, 0),
        "Voz" to intArrayOf(-3, -2, -1, 1, 3, 4, 4, 2, 0, -1))
}

private class Biquad {
    private var b0 = 1f; private var b1 = 0f; private var b2 = 0f; private var a1 = 0f; private var a2 = 0f
    private val z1 = FloatArray(2); private val z2 = FloatArray(2)
    // type: -1 = estante grave, 0 = campana, 1 = estante agudo
    fun set(type: Int, freq: Double, db: Double, sr: Int) {
        val A = 10.0.pow(db / 40); val w = 2 * PI * min(freq, sr * 0.45) / sr
        val c = cos(w); val al = sin(w) / (2 * if (type == 0) 1.2 else 0.707)
        val s = 2 * sqrt(A) * al
        val k = if (type < 0) 1.0 else -1.0
        val n = if (type == 0) doubleArrayOf(1 + al * A, -2 * c, 1 - al * A, 1 + al / A, -2 * c, 1 - al / A)
        else doubleArrayOf(A * ((A + 1) - k * (A - 1) * c + s), k * 2 * A * ((A - 1) - k * (A + 1) * c),
            A * ((A + 1) - k * (A - 1) * c - s), (A + 1) + k * (A - 1) * c + s,
            -k * 2 * ((A - 1) + k * (A + 1) * c), (A + 1) + k * (A - 1) * c - s)
        b0 = (n[0] / n[3]).toFloat(); b1 = (n[1] / n[3]).toFloat(); b2 = (n[2] / n[3]).toFloat()
        a1 = (n[4] / n[3]).toFloat(); a2 = (n[5] / n[3]).toFloat()
    }
    fun run(x: Float, c: Int): Float {
        val y = b0 * x + z1[c]
        z1[c] = b1 * x - a1 * y + z2[c]
        z2[c] = b2 * x - a2 * y
        return y
    }
}

// Ecualizador de 10 bandas + 3 de bandeja + potenciador con limitador
class Tone(private val deck: Int) {
    @Volatile var bassOn = true
    private var sr = 44100
    private val bands = Array(14) { Biquad() }
    private val last = FloatArray(14) { Float.NaN }
    private var pre = 1f
    private var env = 1f
    private var held = 1f
    private var hold = 0
    private var line = Array(2) { FloatArray(1) }
    private var pos = 0

    fun setup(rate: Int) {
        sr = rate; last.fill(Float.NaN)
        line = Array(2) { FloatArray(sr / 200) }; pos = 0; env = 1f; held = 1f
    }

    private fun band(i: Int, type: Int, freq: Int, db: Float) {
        if (last[i] != db) { last[i] = db; bands[i].set(type, freq.toDouble(), db.toDouble(), sr) }
    }

    fun update() {
        for (i in 0 until 10) band(i, 0, Sound.freqs[i], Sound.eq[i])
        val d = DjService.eq[deck]
        band(10, -1, 200, if (bassOn) d[0] * 12 else -18f)
        band(11, 0, 1000, d[1] * 12)
        band(12, 1, 4000, d[2] * 12)
        band(13, -1, 90, DjService.boostBass * 0.09f)
        pre = 10f.pow(DjService.boostVol * 0.09f / 20)
    }

    // Baja el volumen antes de cada pico (5 ms de anticipación) en vez de recortarlo
    fun process(f: FloatArray, ch: Int) {
        var peak = 0f
        for (c in 0 until ch) {
            var x = f[c]
            for (b in bands) x = b.run(x, c)
            f[c] = x * pre
            peak = maxOf(peak, abs(f[c]))
        }
        val target = if (peak > 0.89f) 0.89f / peak else 1f
        if (target <= held) { held = target; hold = line[0].size }
        else if (hold > 0) hold-- else held += (target - held) * 0.0002f
        env += (held - env) * if (held < env) 0.025f else 0.002f
        for (c in 0 until ch) {
            val old = line[c][pos]
            line[c][pos] = f[c]
            f[c] = (old * env).coerceIn(-0.98f, 0.98f)
        }
        pos = (pos + 1) % line[0].size
    }
}
