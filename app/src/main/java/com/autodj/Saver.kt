package com.autodj

import android.content.Context
import android.graphics.*
import android.media.audiofx.Visualizer
import android.os.SystemClock
import android.view.View
import kotlin.math.*

// Barras, onda y círculos que siguen la música
class Saver(ctx: Context) : View(ctx) {
    companion object {
        var mode = 0
        val names = listOf("Cambio automático", "Mezcla", "Barras", "Ondas", "Círculos", "Sol radial", "Estrellas", "Túnel", "Espiral")
    }
    private val stars = Array(160) { floatArrayOf(Math.random().toFloat() * 2 - 1, Math.random().toFloat() * 2 - 1, Math.random().toFloat()) }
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
        // En automático cambia cada 20 segundos
        val m = if (mode == 0) 1 + (t / 20000 % (names.size - 1)).toInt() else mode
        val cx = w / 2; val cy = h / 2
        p.style = Paint.Style.FILL; p.strokeWidth = 4f
        if (m == 1 || m == 4) {
            p.style = Paint.Style.STROKE; p.strokeWidth = 6f
            for (i in 1..if (m == 4) 9 else 4) {
                p.color = color(hue + i * 40, 150)
                c.drawCircle(cx, cy, h * (0.05f * i + level * if (m == 4) 0.04f * i + bars[i * 4] * 0.1f else 0.5f), p)
            }
            p.style = Paint.Style.FILL
        }
        if (m == 1 || m == 2) {
            val step = w / bars.size
            for (i in bars.indices) {
                p.color = color(hue + i * 6)
                c.drawRect(i * step + 3, h - bars[i] * h * (if (m == 2) 0.85f else 0.55f) - 4, (i + 1) * step - 3, h, p)
                p.alpha = 70
                c.drawRect(i * step + 3, 0f, (i + 1) * step - 3, bars[i] * h * 0.2f, p)
            }
        }
        if (m == 1 || m == 3) {
            for (n in 0 until if (m == 3) 4 else 1) {
                p.color = if (m == 3) color(hue + n * 70) else Color.WHITE; p.strokeWidth = 4f
                val base = if (m == 3) h * (n + 1) / 5 else cy
                var x = 0f; var y = base
                for (i in wave.indices step 4) {
                    val nx = i * w / wave.size
                    val v = if (live) ((wave[(i + n * 32) % wave.size].toInt() and 255) - 128) / 128f else 0f
                    val ny = base + v * h * 0.3f
                    c.drawLine(x, y, nx, ny, p); x = nx; y = ny
                }
            }
        }
        if (m == 5) {
            p.strokeWidth = 10f
            for (i in 0 until 96) {
                val a = i * PI.toFloat() / 48 + t / 4000f
                val v = bars[if (i < 48) i else 95 - i]
                val r = h * (0.18f + level * 0.1f); val e = r + v * h * 0.32f
                p.color = color(hue + i * 4)
                c.drawLine(cx + cos(a) * r, cy + sin(a) * r, cx + cos(a) * e, cy + sin(a) * e, p)
            }
        }
        if (m == 6) for ((i, star) in stars.withIndex()) {
            star[2] -= 0.004f + level * 0.06f
            if (star[2] <= 0.05f) star[2] = 1f
            p.color = color(hue + i * 3)
            c.drawCircle(cx + star[0] * cx / star[2] * 0.5f, cy + star[1] * cy / star[2] * 0.5f, 2f + (1 - star[2]) * 7, p)
        }
        if (m == 7) {
            p.style = Paint.Style.STROKE
            for (i in 0 until 14) {
                val z = ((i + t / 500f) % 14) / 14f
                val size = z * z * w * 0.7f
                p.strokeWidth = 2f + z * 14 * (0.4f + level); p.color = color(hue + i * 25)
                c.save(); c.rotate(t / 60f + i * 8, cx, cy)
                c.drawRect(cx - size, cy - size, cx + size, cy + size, p); c.restore()
            }
        }
        if (m == 8) for (i in 0 until 240) {
            val a = i * 0.21f + t / 900f
            val r = i / 240f * h * 0.48f * (1 + level * 0.5f)
            p.color = color(hue + i * 2)
            c.drawCircle(cx + cos(a) * r, cy + sin(a) * r, 3f + bars[i % 48] * 22, p)
        }
        postInvalidateDelayed(33)
    }
}
