package com.autodj

import android.content.Context
import android.graphics.*
import android.media.audiofx.Visualizer
import android.os.SystemClock
import android.view.View
import kotlin.math.*

// Barras, onda y círculos que siguen la música
class Saver(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var vis: Visualizer? = null
    private var session = 0
    private val wave = ByteArray(Visualizer.getCaptureSizeRange()[0].coerceAtLeast(512))
    private val fft = ByteArray(wave.size)
    private val bars = FloatArray(48)
    private val hsv = floatArrayOf(0f, 0.85f, 1f)
    private var level = 0f

    fun release() {
        runCatching { vis?.release() }; vis = null; session = 0
    }

    // Escucha la bandeja que suena más fuerte
    private fun capture(): Boolean {
        val s = DjService.inst?.sessions()?.maxByOrNull { it.second } ?: return false
        if (s.second <= 0f) return false
        if (s.first != session) {
            release(); session = s.first
            vis = runCatching { Visualizer(s.first).apply { captureSize = wave.size; enabled = true } }.getOrNull()
        }
        val v = vis ?: return false
        return runCatching { v.getWaveForm(wave) == Visualizer.SUCCESS && v.getFft(fft) == Visualizer.SUCCESS }
            .getOrDefault(false)
    }

    private fun color(h: Float, alpha: Int = 255): Int {
        hsv[0] = h % 360; return Color.HSVToColor(alpha, hsv)
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.BLACK)
        val live = capture()
        val t = SystemClock.elapsedRealtime()
        val w = width.toFloat(); val h = height.toFloat()
        var sum = 0f
        for (i in bars.indices) {
            val k = 2 + i * 2
            val v = if (live) (hypot(fft[k].toFloat(), fft[k + 1].toFloat()) / 90f).coerceAtMost(1f) else 0f
            bars[i] = maxOf(v, bars[i] * 0.88f); sum += bars[i]
        }
        level = level * 0.6f + sum / bars.size * 0.4f
        val hue = t / 40f
        // Círculos que laten
        p.style = Paint.Style.STROKE; p.strokeWidth = 6f
        for (i in 1..4) {
            p.color = color(hue + i * 60, 110)
            c.drawCircle(w / 2, h / 2, h * (0.07f * i + level * 0.5f), p)
        }
        // Barras
        p.style = Paint.Style.FILL
        val step = w / bars.size
        for (i in bars.indices) {
            p.color = color(hue + i * 6)
            c.drawRect(i * step + 3, h - bars[i] * h * 0.55f - 4, (i + 1) * step - 3, h, p)
            p.alpha = 70
            c.drawRect(i * step + 3, 0f, (i + 1) * step - 3, bars[i] * h * 0.2f, p)
        }
        // Onda sonora
        p.color = Color.WHITE; p.strokeWidth = 4f
        var x = 0f; var y = h / 2
        for (i in wave.indices step 4) {
            val nx = i * w / wave.size
            val ny = h / 2 + (if (live) ((wave[i].toInt() and 255) - 128) / 128f else 0f) * h * 0.3f
            c.drawLine(x, y, nx, ny, p); x = nx; y = ny
        }
        postInvalidateDelayed(33)
    }
}
