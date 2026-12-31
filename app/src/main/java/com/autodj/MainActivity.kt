package com.autodj

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore.Audio.Media
import android.widget.*
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.view.*

data class Track(val uri: android.net.Uri, val title: String, val folder: String, val ms: Long)

class MainActivity : Activity() {
    private val audio = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    private var lists = listOf<Pair<String, List<Track>>>()
    private var chosen = 0
    private val cyan = Color.rgb(0, 200, 255)
    private val orange = Color.rgb(255, 140, 0)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var decks: List<DeckView>

    private inner class Platter(val color: Int) : View(this@MainActivity) {
        var angle = 0f
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val x = width / 2f; val y = height / 2f; val r = minOf(x, y) - 6
            p.style = Paint.Style.FILL; p.color = Color.rgb(25, 25, 30); c.drawCircle(x, y, r, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = Color.DKGRAY
            for (i in 4..9) c.drawCircle(x, y, r * i / 10, p)
            p.color = color; p.strokeWidth = 6f; c.drawCircle(x, y, r, p)
            c.save(); c.rotate(angle, x, y); c.drawLine(x, y, x, y - r, p); c.restore()
            p.style = Paint.Style.FILL; c.drawCircle(x, y, r * 0.28f, p)
        }
    }

    private inner class DeckView(val color: Int) : LinearLayout(this@MainActivity) {
        val title = text("—", color).apply { maxLines = 1 }
        val data = text("", Color.LTGRAY)
        val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
        val disc = Platter(color)
        init {
            orientation = VERTICAL; setPadding(12, 4, 12, 4)
            addView(title); addView(data); addView(bar, LayoutParams(-1, -2))
            addView(disc, LayoutParams(-1, 0, 1f))
            bar.max = 1000; bar.progressTintList = ColorStateList.valueOf(color)
        }
        fun show(d: DeckInfo) {
            title.text = d.title
            val left = maxOf(0L, d.ms - d.pos) / 1000
            data.text = "${d.bpm ?: "--"} BPM   -%d:%02d   VOL %d%%".format(left / 60, left % 60, (d.volume * 100).toInt())
            bar.progress = (d.pos * 1000 / maxOf(1L, d.ms)).toInt()
            if (d.playing) { disc.angle = (disc.angle + 10) % 360; disc.invalidate() }
        }
    }

    private fun text(t: String, c: Int) = TextView(this).apply { text = t; setTextColor(c); gravity = Gravity.CENTER }

    private fun row(vararg items: Pair<String, () -> Unit>) = LinearLayout(this).apply {
        for ((label, action) in items) addView(Button(context).apply {
            text = label; setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(Color.rgb(50, 50, 65))
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; fitsSystemWindows = true
            setBackgroundColor(Color.rgb(10, 10, 14))
        }
        root.addView(row("🎵 LISTAS" to ::pick, "▶ PLAY" to ::start,
            "⏭ MEZCLAR" to { send("next") }, "⏹ STOP" to { send("stop") },
            "✨ FX AUTO" to {
                DjService.autoFx = !DjService.autoFx
                Toast.makeText(this, if (DjService.autoFx) "Efectos automáticos: SÍ" else "Efectos automáticos: NO", Toast.LENGTH_SHORT).show()
            }))
        decks = listOf(DeckView(cyan), DeckView(orange))
        val mixer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        listOf("GRAVES", "MEDIOS", "AGUDOS").forEachIndexed { i, name ->
            mixer.addView(text(name, Color.WHITE))
            mixer.addView(SeekBar(this).apply {
                max = 200; progress = (DjService.eq[i] * 100).toInt() + 100
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) {
                        DjService.eq[i] = (v - 100) / 100f; DjService.inst?.applyEq()
                    }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            }, LinearLayout.LayoutParams(-1, -2))
        }
        val middle = LinearLayout(this)
        middle.addView(decks[0], LinearLayout.LayoutParams(0, -1, 1f))
        middle.addView(mixer, LinearLayout.LayoutParams(0, -1, 0.8f))
        middle.addView(decks[1], LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(middle, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(row("🚨 SIRENA" to { Fx.siren() }, "📢 BOCINA" to { Fx.horn() },
            "🔫 LÁSER" to { Fx.laser() }, "💿 SCRATCH" to { Fx.scratch() },
            "📈 SUBIDA" to { Fx.riser(3000) }, "💥 GOLPE" to { Fx.impact() }))
        setContentView(root)
        val wanted = mutableListOf(audio)
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(wanted.toTypedArray(), 1)
    }

    private val refresh = object : Runnable {
        override fun run() {
            DjService.inst?.info()?.forEachIndexed { i, d -> decks[i].show(d) }
            handler.postDelayed(this, 50)
        }
    }
    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(refresh) }

    private fun pick() {
        AlertDialog.Builder(this).setTitle("Elegí una lista").setSingleChoiceItems(
            lists.map { "${it.first} (${it.second.size})" }.toTypedArray(), chosen
        ) { d, i -> chosen = i; d.dismiss(); start() }.show()
    }

    private fun start() {
        if (chosen !in lists.indices) return
        DjService.queue = lists[chosen].second.shuffled(); send("play")
    }

    private fun send(a: String) {
        if (a != "play" && !DjService.running) return
        startForegroundService(Intent(this, DjService::class.java).setAction(a))
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) = load()

    private fun load() {
        if (checkSelfPermission(audio) != PackageManager.PERMISSION_GRANTED) return
        val all = mutableListOf<Track>()
        @Suppress("DEPRECATION")
        val cols = arrayOf(Media._ID, Media.TITLE, Media.DATA, Media.DURATION)
        contentResolver.query(Media.EXTERNAL_CONTENT_URI, cols,
            "${Media.IS_MUSIC} != 0 AND ${Media.DURATION} > 60000", null, Media.TITLE)?.use { c ->
            while (c.moveToNext()) all += Track(
                ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, c.getLong(0)),
                c.getString(1) ?: "?",
                c.getString(2)?.substringBeforeLast('/')?.substringAfterLast('/') ?: "Otros",
                c.getLong(3))
        }
        lists = if (all.isEmpty()) emptyList()
            else listOf("Toda mi música" to all) + all.groupBy { it.folder }.toList()
    }
}
