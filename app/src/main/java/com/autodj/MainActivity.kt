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
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.media.MediaPlayer
import android.view.*

data class Track(val uri: android.net.Uri, val title: String, val folder: String, val ms: Long)

class MainActivity : Activity() {
    private val audio = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    private var lists = listOf<Pair<String, List<Track>>>()
    private var chosen = 0
    private var order = 0
    private var slot = 1
    private var all = listOf<Track>()
    private val prefs by lazy { getSharedPreferences("p", 0) }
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

    private inner class Wave(val color: Int) : View(this@MainActivity) {
        var wave: FloatArray? = null
        var pos = 0f
        private val p = Paint()
        override fun onDraw(c: Canvas) {
            val w = width / 200f; val mid = height / 2f
            for (i in 0 until 200) {
                val h = maxOf(2f, (wave?.getOrNull(i) ?: 0f) * mid)
                p.color = if (i < pos * 200) color else Color.GRAY
                c.drawRect(i * w, mid - h, (i + 0.8f) * w, mid + h, p)
            }
        }
    }

    private inner class DeckView(val color: Int) : LinearLayout(this@MainActivity) {
        val title = text("Sin tema", Color.WHITE).apply { maxLines = 1 }
        val data = text("", Color.LTGRAY)
        val bar = Wave(color)
        val disc = Platter(color)
        init {
            orientation = VERTICAL; setPadding(14, 8, 14, 8); background = box(Color.rgb(22, 23, 32), color)
            addView(text(if (color == cyan) "BANDEJA A" else "BANDEJA B", color).apply { textSize = 10f })
            addView(title); addView(data); addView(bar, LayoutParams(-1, 80))
            addView(disc, LayoutParams(-1, 0, 1f))
        }
        fun show(d: DeckInfo) {
            alpha = if (d.playing) 1f else 0.6f
            title.text = d.title
            val left = maxOf(0L, d.ms - d.pos) / 1000
            data.text = "${d.bpm ?: "--"} BPM   -%d:%02d   VOL %d%%".format(left / 60, left % 60, (d.volume * 100).toInt())
            bar.wave = d.wave; bar.pos = d.pos.toFloat() / maxOf(1L, d.ms); bar.invalidate()
            if (d.playing) { disc.angle = (disc.angle + 10) % 360; disc.invalidate() }
        }
    }

    private fun text(t: String, c: Int) = TextView(this).apply { text = t; setTextColor(c); gravity = Gravity.CENTER }

    private fun row(vararg items: Pair<String, () -> Unit>) = LinearLayout(this).apply {
        for ((label, action) in items) addView(Button(context).apply {
            text = label; textSize = 11f; setPadding(0, 0, 0, 0); setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(Color.rgb(50, 50, 65))
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun box(color: Int, edge: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(10).toFloat(); if (edge != 0) setStroke(dp(1), edge)
    }

    private fun key(label: String, edge: Int, action: () -> Unit) = Button(this).apply {
        text = label; textSize = 11f; isAllCaps = false; setTextColor(Color.WHITE)
        background = box(Color.rgb(34, 36, 48), edge); stateListAnimator = null
        setPadding(0, 0, 0, 0); minHeight = 0; minimumHeight = 0
        setOnClickListener { action() }
        setOnTouchListener { v, e -> v.alpha = if (e.action == MotionEvent.ACTION_DOWN) 0.5f
            else if (e.action == MotionEvent.ACTION_MOVE) v.alpha else 1f; false }
    }

    private fun cell(w: Int, h: Int, weight: Float) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }

    // Panel de efectos de cada lado
    private fun pads(color: Int, star: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val keys = listOf(key("🚒\nSirena", color) { Fx.siren() }, key("📢\nBocina", color) { Fx.horn() },
            key("🔫\nLáser", color) { Fx.laser() }, key("💿\nScratch", color) { Fx.scratch() },
            key("📈\nSubida", color) { Fx.riser(3000) }, key("💥\nGolpe", color) { Fx.impact() }) +
            listOf(star, star + 1).map { n -> key("⭐\nMío $n", color) { custom(n) }
                .apply { setOnLongClickListener { choose(n); true } } }
        for (pair in keys.chunked(2)) addView(LinearLayout(context).apply {
            for (k in pair) addView(k, cell(0, -1, 1f))
        }, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; fitsSystemWindows = true
            setBackgroundColor(Color.rgb(12, 13, 18))
        }
        val edge = Color.rgb(80, 84, 105)
        val bar = LinearLayout(this)
        fun top(label: String, action: (Button) -> Unit) {
            lateinit var k: Button
            k = key(label, edge) { action(k) }
            bar.addView(k, cell(0, dp(42), 1f))
        }
        val orders = listOf("Aleatorio", "En orden", "Por BPM")
        val styles = listOf("Suave", "Rápida", "Corte")
        top("🎵 Listas") { pick() }
        top("▶ Play") { start() }
        top("⏯ Pausa") { send("pause") }
        top("⏭ Mezclar") { send("next") }
        top("⏹ Stop") { send("stop") }
        top("🔀 ${orders[order]}") { order = (order + 1) % 3; it.text = "🔀 ${orders[order]}" }
        top("🎚 ${styles[DjService.style]}") {
            DjService.style = (DjService.style + 1) % 3; it.text = "🎚 ${styles[DjService.style]}" }
        top("✨ Auto FX: ${if (DjService.autoFx) "Sí" else "No"}") {
            DjService.autoFx = !DjService.autoFx; it.text = "✨ Auto FX: ${if (DjService.autoFx) "Sí" else "No"}" }
        root.addView(bar)

        decks = listOf(DeckView(cyan), DeckView(orange))
        val mixer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun control(label: String, view: View) {
            mixer.addView(text(label, Color.LTGRAY).apply { textSize = 11f })
            mixer.addView(view, LinearLayout.LayoutParams(-1, dp(28)))
        }
        listOf("GRAVES", "MEDIOS", "AGUDOS").forEachIndexed { i, name ->
            control(name, slider(200, (DjService.eq[i] * 100).toInt() + 100, {
                DjService.eq[i] = (it - 100) / 100f; DjService.inst?.applyEq() }))
        }
        control("VOLUMEN", slider(100, (DjService.master * 100).toInt(), { DjService.master = it / 100f }))
        fader = slider(1000, 0, { DjService.inst?.cross(it / 1000f) }, { DjService.inst?.release() })
        control("A  ◀ CROSSFADER ▶  B", fader)

        val middle = LinearLayout(this)
        middle.addView(pads(cyan, 1), LinearLayout.LayoutParams(0, -1, 0.8f))
        middle.addView(decks[0], cell(0, -1, 1.2f))
        middle.addView(ScrollView(this).apply { addView(mixer) }, LinearLayout.LayoutParams(0, -1, 1f))
        middle.addView(decks[1], cell(0, -1, 1.2f))
        middle.addView(pads(orange, 3), LinearLayout.LayoutParams(0, -1, 0.8f))
        root.addView(middle, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        val wanted = mutableListOf(audio)
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(wanted.toTypedArray(), 1)
    }

    private val refresh = object : Runnable {
        override fun run() {
            DjService.inst?.info()?.forEachIndexed { i, d -> decks[i].show(d) }
            DjService.inst?.let { if (!fader.isPressed) fader.progress = (it.crossPos() * 1000).toInt() }
            handler.postDelayed(this, 50)
        }
    }
    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(refresh) }

    private lateinit var fader: SeekBar
    private fun say(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun slider(top: Int, start: Int, move: (Int) -> Unit, up: () -> Unit = {}) = SeekBar(this).apply {
        max = top; progress = start
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) { if (user) move(v) }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) = up()
        })
    }

    private fun mine() = prefs.all.keys.filter { it.startsWith("list:") }.sorted()
    private fun tracks(key: String) = prefs.getString(key, "")!!.split(",")
        .mapNotNull { id -> all.find { it.uri.lastPathSegment == id } }
    private fun everything() = mine().map { "★ " + it.drop(5) to tracks(it) } + lists

    private fun pick() {
        val shown = everything()
        AlertDialog.Builder(this).setTitle("Elegí una lista")
            .setItems(shown.map { "${it.first} (${it.second.size})" }.toTypedArray()) { _, i -> chosen = i; start() }
            .setPositiveButton("Nueva lista") { _, _ -> create() }
            .setNeutralButton("Borrar una") { _, _ ->
                val keys = mine()
                AlertDialog.Builder(this).setTitle("Borrar")
                    .setItems(keys.map { it.drop(5) }.toTypedArray()) { _, i ->
                        prefs.edit().remove(keys[i]).apply(); chosen = 0 }.show()
            }.show()
    }

    // El orden en que marcás los temas es el orden de la lista
    private fun create() {
        val picked = LinkedHashSet<String>()
        val name = EditText(this).apply { hint = "Nombre de la lista" }
        AlertDialog.Builder(this).setTitle("Nombre")
            .setView(name).setPositiveButton("Elegir temas") { _, _ ->
                val search = EditText(this).apply { hint = "🔍 Buscar tema"; setSingleLine() }
                val view = ListView(this).apply { choiceMode = ListView.CHOICE_MODE_MULTIPLE }
                var visible = all
                fun filter(q: String) {
                    visible = all.filter { it.title.contains(q, true) || it.folder.contains(q, true) }
                    view.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_multiple_choice,
                        visible.map { it.title })
                    visible.forEachIndexed { i, t -> view.setItemChecked(i, t.uri.lastPathSegment in picked) }
                }
                view.setOnItemClickListener { _, _, i, _ ->
                    val id = visible[i].uri.lastPathSegment!!
                    if (view.isItemChecked(i)) picked.add(id) else picked.remove(id)
                }
                search.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = filter(s.toString())
                    override fun afterTextChanged(s: android.text.Editable?) {}
                })
                filter("")
                val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(search); addView(view) }
                AlertDialog.Builder(this).setView(box).setPositiveButton("Guardar") { _, _ ->
                    if (picked.isNotEmpty()) prefs.edit().putString(
                        "list:" + name.text.toString().ifBlank { "Mi lista" }, picked.joinToString(",")).apply()
                }.show()
            }.show()
    }

    private fun start() {
        val songs = everything().getOrNull(chosen)?.second ?: return
        if (songs.isEmpty()) return
        fun play(q: List<Track>) { DjService.queue = q; send("play") }
        when (order) {
            0 -> play(songs.shuffled())
            1 -> play(songs)
            else -> {
                say("Analizando BPM, puede tardar…")
                Thread {
                    val sorted = songs.map { t ->
                        val key = "bpm:" + t.uri.lastPathSegment
                        var p = prefs.getFloat(key, 0f)
                        if (p == 0f) {
                            p = Analyzer.analyze(this, t.uri, false)?.period?.toFloat() ?: 500f
                            prefs.edit().putFloat(key, p).apply()
                        }
                        t to p
                    }.sortedByDescending { it.second }.map { it.first }
                    runOnUiThread { if (!isDestroyed) play(sorted) }
                }.start()
            }
        }
    }

    private fun custom(n: Int) {
        val saved = prefs.getString("fx$n", null) ?: return choose(n)
        val mp = MediaPlayer.create(this, android.net.Uri.parse(saved)) ?: return choose(n)
        mp.setOnCompletionListener { it.release() }
        mp.start()
    }

    private fun choose(n: Int) {
        slot = n
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"), 2)
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        val uri = data?.data ?: return
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        prefs.edit().putString("fx$slot", uri.toString()).apply()
        say("Sonido guardado en ⭐$slot")
    }

    private fun send(a: String) {
        if (a != "play" && !DjService.running) return
        startForegroundService(Intent(this, DjService::class.java).setAction(a))
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) = load()

    private fun load() {
        if (checkSelfPermission(audio) != PackageManager.PERMISSION_GRANTED) return
        val found = mutableListOf<Track>()
        @Suppress("DEPRECATION")
        val cols = arrayOf(Media._ID, Media.TITLE, Media.DATA, Media.DURATION)
        contentResolver.query(Media.EXTERNAL_CONTENT_URI, cols,
            "${Media.IS_MUSIC} != 0 AND ${Media.DURATION} > 60000", null, Media.TITLE)?.use { c ->
            while (c.moveToNext()) found += Track(
                ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, c.getLong(0)),
                c.getString(1) ?: "?",
                c.getString(2)?.substringBeforeLast('/')?.substringAfterLast('/') ?: "Otros",
                c.getLong(3))
        }
        all = found
        lists = if (found.isEmpty()) emptyList()
            else listOf("Toda mi música" to found.toList()) + found.groupBy { it.folder }.toList()
    }
}
