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
import android.os.SystemClock
import android.view.*

data class Track(val uri: android.net.Uri, val title: String, val folder: String, val ms: Long)

class MainActivity : Activity() {
    private val audio = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    private var lists = listOf<Pair<String, List<Track>>>()
    private var chosen = 0
    private var order = 0
    private var all = listOf<Track>()
    private val prefs by lazy { getSharedPreferences("p", 0) }
    // nombre, color A, color B, fondo, botones
    private class Skin(val name: String, val a: String, val b: String, val bg: String, val key: String)
    private val skins = listOf(
        Skin("Clásica", "#00C8FF", "#FF8C00", "#0C0D12", "#222430"),
        Skin("Boca Juniors", "#FFD100", "#FFD100", "#00204F", "#00387B"),
        Skin("Selección Argentina", "#75AADB", "#FFFFFF", "#0B2A47", "#2F6C9E"),
        Skin("River Plate", "#FF2B2B", "#FFFFFF", "#140508", "#8E0F18"),
        Skin("Racing Club", "#6EC6FF", "#FFFFFF", "#082338", "#1F6FA8"),
        Skin("Independiente", "#FF3B3B", "#FF3B3B", "#1C0306", "#A60F1E"),
        Skin("San Lorenzo", "#4F86FF", "#FF3B4F", "#07102E", "#7A1022"),
        Skin("Rosario Central", "#FFD100", "#4F86FF", "#04112F", "#0B3A8C"),
        Skin("Newell's", "#FF3B3B", "#FFFFFF", "#0B0B0B", "#8F0E14"),
        Skin("Vélez", "#4F86FF", "#FFFFFF", "#071230", "#153E91"))
    private val skin by lazy { skins[prefs.getInt("skin", 0).coerceIn(0, skins.lastIndex)] }
    private val cyan by lazy { Color.parseColor(skin.a) }
    private val orange by lazy { Color.parseColor(skin.b) }
    private val back by lazy { Color.parseColor(skin.bg) }
    private val keyColor by lazy { Color.parseColor(skin.key) }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var decks: List<DeckView>

    private inner class Platter(val color: Int) : View(this@MainActivity) {
        var angle = 0f
        var art: Bitmap? = null
        private val clip = Path()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val x = width / 2f; val y = height / 2f; val r = minOf(x, y) - 6
            p.style = Paint.Style.FILL; p.color = Color.rgb(25, 25, 30); c.drawCircle(x, y, r, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = Color.DKGRAY
            for (i in 4..9) c.drawCircle(x, y, r * i / 10, p)
            p.color = color; p.strokeWidth = 6f; c.drawCircle(x, y, r, p)
            c.save(); c.rotate(angle, x, y); c.drawLine(x, y, x, y - r, p); c.restore()
            p.style = Paint.Style.FILL
            val cover = art
            if (cover == null) c.drawCircle(x, y, r * 0.28f, p) else {
                val rc = r - 4
                clip.reset(); clip.addCircle(x, y, rc, Path.Direction.CW)
                c.save(); c.rotate(angle, x, y); c.clipPath(clip)
                val side = minOf(cover.width, cover.height)
                val left = (cover.width - side) / 2; val top = (cover.height - side) / 2
                c.drawBitmap(cover, Rect(left, top, left + side, top + side), RectF(x - rc, y - rc, x + rc, y + rc), p); c.restore()
                p.color = back; c.drawCircle(x, y, r * 0.06f, p)
            }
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

    private inner class DeckView(val color: Int, side: String) : LinearLayout(this@MainActivity) {
        val title = text("Sin tema", Color.WHITE).apply { maxLines = 1 }
        val data = text("", Color.LTGRAY)
        val bar = Wave(color)
        val disc = Platter(color)
        init {
            orientation = VERTICAL; setPadding(14, 8, 14, 8); background = box(back, color)
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER
                addView(text(side, color).apply { textSize = 10f }, LayoutParams(0, -2, 1f))
                addView(key("+", color) { addSong(if (side.endsWith("A")) 0 else 1) }.apply { textSize = 18f },
                    LayoutParams(dp(40), dp(32)))
            })
            addView(title); addView(data); addView(bar, LayoutParams(-1, 80))
            addView(disc, LayoutParams(-1, 0, 1f))
            val n = if (side.endsWith("A")) 0 else 1
            addView(LinearLayout(context).apply {
                addView(key("▶/⏸", color) { DjService.inst?.toggle(n)?.let { say(it) } }, cell(0, dp(34), 1f))
                addView(key("CUE", color) { DjService.inst?.cue(n)?.let { say(it) } }, cell(0, dp(34), 1f))
                addView(key("🎚 EQ", color) { mix(n) }, cell(0, dp(34), 1f))
            })
            bar.setOnTouchListener { v, e ->
                if (e.action == MotionEvent.ACTION_UP) DjService.inst?.seek(n, e.x / v.width)
                true
            }
        }
        private var shownUri: android.net.Uri? = null
        fun show(d: DeckInfo) {
            if (d.uri != shownUri) {
                val uri = d.uri; shownUri = uri; disc.art = null; disc.invalidate()
                if (uri != null) Thread {
                    val bmp = cover(uri)
                    runOnUiThread { if (shownUri == uri) { disc.art = bmp; disc.invalidate() } }
                }.start()
            }
            alpha = if (d.playing) 1f else 0.6f
            title.text = d.title
            val left = maxOf(0L, d.ms - d.pos) / 1000
            data.text = "${d.bpm ?: "--"} BPM   -%d:%02d   VOL %d%%".format(left / 60, left % 60, (d.volume * 100).toInt())
            bar.wave = d.wave; bar.pos = d.pos.toFloat() / maxOf(1L, d.ms); bar.invalidate()
            if (d.playing) { disc.angle = (disc.angle + 10) % 360; disc.invalidate() }
        }
    }

    private fun cover(uri: android.net.Uri): Bitmap? = runCatching {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(this, uri)
            r.embeddedPicture?.let {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(it, 0, it.size, o)
                o.inSampleSize = maxOf(1, maxOf(o.outWidth, o.outHeight) / 500); o.inJustDecodeBounds = false
                BitmapFactory.decodeByteArray(it, 0, it.size, o)
            }
        } finally { r.release() }
    }.getOrNull()

    // Emblema: imagen elegida por el usuario, o diseño propio con los colores
    private inner class Emblem : View(this@MainActivity) {
        var image: Bitmap? = null
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val x = width / 2f; val y = height / 2f; val r = minOf(x, y) - 4
            val img = image
            if (img != null) {
                val k = minOf(width.toFloat() / img.width, height.toFloat() / img.height)
                c.drawBitmap(img, null, RectF(x - img.width * k / 2, y - img.height * k / 2,
                    x + img.width * k / 2, y + img.height * k / 2), p)
                return
            }
            p.color = cyan; c.drawCircle(x, y, r, p)
            p.color = keyColor; c.drawCircle(x, y, r * 0.82f, p)
            p.color = orange; c.drawRect(x - r * 0.82f, y - r * 0.18f, x + r * 0.82f, y + r * 0.18f, p)
            p.color = Color.BLACK; p.textAlign = Paint.Align.CENTER; p.textSize = r * 0.26f; p.isFakeBoldText = true
            c.drawText(skin.name.take(3).uppercase(), x, y + r * 0.09f, p)
        }
    }

    private fun team(mixer: LinearLayout) {
        val n = skins.indexOf(skin)
        if (n == 0) return
        val emblem = Emblem()
        prefs.getString("crest$n", null)?.let { emblem.image = picture(android.net.Uri.parse(it)) }
        emblem.setOnClickListener {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 3)
        }
        mixer.addView(emblem, LinearLayout.LayoutParams(-1, dp(90)))
        mixer.addView(text(skin.name, cyan).apply { textSize = 13f })
    }

    private fun picture(uri: android.net.Uri): Bitmap? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }
        o.inSampleSize = maxOf(1, maxOf(o.outWidth, o.outHeight) / 500); o.inJustDecodeBounds = false
        contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }
    }.getOrNull()

    // Géneros: según la etiqueta del archivo, o el nombre de la carpeta y del tema
    private val genres = listOf("Rock", "Pop", "Cumbia", "Cuarteto", "Reggaetón", "Electrónica",
        "Folklore", "Tango", "Rap", "Romántica", "Sin género")
    private val words = listOf("rock|metal|punk", "pop", "cumbia", "cuarteto", "reggaet|regget|urbano|trap latino",
        "electr|dance|house|techno", "folk|chamam|zamba|chacarera", "tango", "rap|hip.?hop|trap", "romant|balada|bolero")

    private fun classify(text: String) = words.indexOfFirst { Regex(it).containsMatchIn(text.lowercase()) }
        .let { if (it < 0) null else genres[it] }

    private fun genre(t: Track) = prefs.getString("gmanual:" + t.uri.lastPathSegment, null)
        ?: prefs.getString("gen:" + t.uri.lastPathSegment, null) ?: "Sin género"

    private fun scan(songs: List<Track>) = Thread {
        for (t in songs) {
            if (isDestroyed) break
            val id = "gen:" + t.uri.lastPathSegment
            if (prefs.contains(id)) continue
            val tag = runCatching {
                val r = android.media.MediaMetadataRetriever()
                try { r.setDataSource(this, t.uri)
                    r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_GENRE) }
                finally { r.release() }
            }.getOrNull().orEmpty()
            prefs.edit().putString(id, classify(tag) ?: classify(t.folder + " " + t.title) ?: "Sin género").apply()
        }
        runOnUiThread { if (!isDestroyed && library.visibility == View.VISIBLE) fill() }
    }.start()

    // Ecualizador y volumen de cada bandeja
    private fun mix(n: Int) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        fun control(label: String, view: View) {
            box.addView(text(label, Color.WHITE)); box.addView(view, LinearLayout.LayoutParams(-1, dp(36)))
        }
        listOf("GRAVES", "MEDIOS", "AGUDOS").forEachIndexed { i, name ->
            control(name, slider(200, (DjService.eq[n][i] * 100).toInt() + 100, {
                DjService.eq[n][i] = (it - 100) / 100f }))
        }
        control("VOLUMEN", slider(100, (DjService.vol[n] * 100).toInt(), { DjService.vol[n] = it / 100f }))
        AlertDialog.Builder(this).setTitle("Bandeja ${if (n == 0) "A" else "B"}").setView(box)
            .setPositiveButton("Listo", null).show()
    }

    private fun equalizer() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        fun store() = prefs.edit().putString("eq10", Sound.eq.joinToString(",")).apply()
        fun db(i: Int) = "${Sound.freqs[i].let { if (it < 1000) "$it Hz" else "${it / 1000} kHz" }}   ${"%+d".format(Sound.eq[i].toInt())} dB"
        val labels = (0 until 10).map { text(db(it), Color.WHITE) }
        val bars = (0 until 10).map { i -> slider(24, Sound.eq[i].toInt() + 12, {
            Sound.eq[i] = it - 12f; labels[i].text = db(i); store() }) }
        for (line in Sound.presets.chunked(3)) box.addView(LinearLayout(this).apply {
            for ((name, values) in line) addView(key(name, cyan) {
                for (i in 0 until 10) { Sound.eq[i] = values[i].toFloat(); bars[i].progress = values[i] + 12; labels[i].text = db(i) }
                store()
            }, cell(0, dp(36), 1f))
        })
        fun boost(name: String, pref: String, set: (Int) -> Unit) {
            val start = prefs.getInt(pref, 0)
            val t = text("$name: $start %", cyan)
            box.addView(t)
            box.addView(slider(100, start, { set(it); t.text = "$name: $it %"; prefs.edit().putInt(pref, it).apply() }),
                LinearLayout.LayoutParams(-1, dp(36)))
        }
        boost("🚀 Potenciador de volumen", "bvol") { DjService.boostVol = it }
        boost("🔊 Súper graves", "bbass") { DjService.boostBass = it }
        for (i in 0 until 10) { box.addView(labels[i]); box.addView(bars[i], LinearLayout.LayoutParams(-1, dp(32))) }
        AlertDialog.Builder(this).setTitle("Ecualizador").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Listo", null).show()
    }

    private fun upcoming() {
        val service = DjService.inst ?: return say("Tocá Play primero")
        val songs = service.upcoming()
        AlertDialog.Builder(this).setTitle("Próximos temas")
            .setItems(songs.mapIndexed { i, t -> "${i + 1}. ${t.title}" }.toTypedArray()) { _, i ->
                AlertDialog.Builder(this).setTitle(songs[i].title)
                    .setItems(arrayOf("Poner siguiente", "Subir", "Bajar", "Quitar")) { _, op ->
                        val error = service.change(i, songs[i], op)
                        if (error != null) say(error) else upcoming()
                    }.show()
            }.setNegativeButton("Cerrar", null).show()
    }

    private fun addSong(side: Int) {
        val search = EditText(this).apply { hint = "🔍 Buscar tema"; setSingleLine() }
        val view = ListView(this)
        var visible = all
        fun filter(q: String) {
            visible = all.filter { it.title.contains(q, true) || it.folder.contains(q, true) }
            view.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, visible.map { it.title })
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = filter(s.toString())
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        filter("")
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(search); addView(view) }
        val dialog = AlertDialog.Builder(this).setTitle("Agregar a la bandeja ${if (side == 0) "A" else "B"}")
            .setView(box).show()
        view.setOnItemClickListener { _, _, i, _ ->
            dialog.dismiss()
            val service = DjService.inst
            if (service == null) start(all, visible[i]) else say(service.pick(side, visible[i]))
        }
    }

    // Configuración
    private fun loadSettings() {
        Fx.amount = prefs.getInt("fxamount", 70) / 100f
        DjService.boostBass = prefs.getInt("bbass", 0)
        DjService.boostVol = prefs.getInt("bvol", 0)
        DjService.boost3d = prefs.getInt("b3d", 0)
        Saver.mode = prefs.getInt("visual", 0)
        prefs.getString("eq10", null)?.split(",")?.forEachIndexed { i, v -> if (i < 10) Sound.eq[i] = v.toFloat() }
    }

    private fun settings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), 0) }
        fun header(t: String) = box.addView(text(t, cyan).apply { textSize = 15f; setPadding(0, dp(12), 0, dp(4)) })
        fun setting(label: String, key: String, min: Int, max: Int, def: Int, unit: String) {
            val start = prefs.getInt(key, def)
            val t = text("$label: $start$unit", Color.WHITE)
            box.addView(t)
            box.addView(slider(max - min, start - min, {
                prefs.edit().putInt(key, it + min).apply(); t.text = "$label: ${it + min}$unit"
                loadSettings(); DjService.inst?.applyBoost()
            }))
        }
        fun choice(label: String, names: List<String>, pref: String, done: () -> Unit) =
            box.addView(key("$label: ${names[prefs.getInt(pref, 0).coerceIn(0, names.lastIndex)]}", cyan) {
                AlertDialog.Builder(this).setTitle(label)
                    .setSingleChoiceItems(names.toTypedArray(), prefs.getInt(pref, 0)) { d, i ->
                        prefs.edit().putInt(pref, i).apply(); d.dismiss(); done() }.show()
            }, LinearLayout.LayoutParams(-1, dp(42)))
        var dialog: AlertDialog? = null
        header("🎛 Efectos")
        setting("Intensidad de efectos", "fxamount", 0, 100, 70, " %")
        header("🚀 Potenciadores")
        setting("Súper graves", "bbass", 0, 100, 0, " %")
        setting("Potencia de volumen", "bvol", 0, 100, 0, " %")
        setting("Sonido 3D", "b3d", 0, 100, 0, " %")
        header("🌈 Salvapantallas")
        choice("Visual", Saver.names, "visual") { loadSettings(); dialog?.dismiss(); settings() }
        header("🎨 Interfaz")
        choice("Equipo", skins.map { it.name }, "skin") { dialog?.dismiss(); recreate() }
        dialog = AlertDialog.Builder(this).setTitle("Configuración")
            .setView(ScrollView(this).apply { addView(box) }).setPositiveButton("Listo", null).show()
    }

    private fun text(t: String, c: Int) = TextView(this).apply { text = t; setTextColor(c); gravity = Gravity.CENTER }

    private fun row(vararg items: Pair<String, () -> Unit>) = LinearLayout(this).apply {
        for ((label, action) in items) addView(Button(context).apply {
            text = label; textSize = 11f; setPadding(0, 0, 0, 0); setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(keyColor)
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun box(color: Int, edge: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(10).toFloat(); if (edge != 0) setStroke(dp(1), edge)
    }

    private fun key(label: String, edge: Int, action: () -> Unit) = Button(this).apply {
        text = label; textSize = 11f; isAllCaps = false; setTextColor(Color.WHITE)
        background = box(keyColor, edge); stateListAnimator = null
        setPadding(0, 0, 0, 0); minHeight = 0; minimumHeight = 0
        setOnClickListener { action() }
        setOnTouchListener { v, e -> v.alpha = if (e.action == MotionEvent.ACTION_DOWN) 0.5f
            else if (e.action == MotionEvent.ACTION_MOVE) v.alpha else 1f; false }
    }

    private fun cell(w: Int, h: Int, weight: Float) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }

    private fun effects() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; isClickable = true
        setPadding(dp(8), dp(8), dp(8), dp(8)); background = box(back, cyan)
        val keys = Fx.names.mapIndexed { i, name ->
            lateinit var k: Button
            fun paint() { k.background = box(if (Fx.on[i]) cyan else keyColor, cyan); k.setTextColor(if (Fx.on[i]) Color.BLACK else Color.WHITE) }
            k = key(name, cyan) { Fx.on[i] = !Fx.on[i]; paint() }
            paint(); k
        }
        for (line in keys.chunked(5)) addView(LinearLayout(context).apply {
            for (k in line) addView(k, cell(0, -1, 1f))
        }, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    // Apartado de canciones y listas
    private lateinit var library: LinearLayout
    private lateinit var items: ListView
    private lateinit var search: EditText
    private var tab = 0

    private fun buildLibrary() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; isClickable = true; visibility = View.GONE
        setBackgroundColor(back)
        addView(row("🎵 Canciones" to { tab = 0; fill() }, "📂 Listas" to { tab = 1; fill() }, "🎼 Géneros" to { tab = 2; fill() },
            "➕ Nueva lista" to { create() }, "✖ Cerrar" to { library.visibility = View.GONE }))
        search = EditText(context).apply {
            hint = "🔍 Buscar"; setSingleLine(); setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = fill()
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        addView(search)
        items = ListView(context)
        addView(items, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun fill() {
        val q = search.text.toString()
        fun adapter(names: List<String>) = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, names) {
            override fun getView(i: Int, v: View?, p: ViewGroup) =
                (super.getView(i, v, p) as TextView).apply { setTextColor(Color.WHITE) }
        }
        if (tab == 0) {
            val songs = all.filter { it.title.contains(q, true) || it.folder.contains(q, true) }
            items.adapter = adapter(songs.map { it.title })
            items.setOnItemClickListener { _, _, i, _ -> library.visibility = View.GONE; start(all, songs[i]) }
            items.setOnItemLongClickListener { _, _, i, _ ->
                AlertDialog.Builder(this).setTitle("Género de este tema")
                    .setItems(genres.toTypedArray()) { _, g ->
                        prefs.edit().putString("gmanual:" + songs[i].uri.lastPathSegment, genres[g]).apply() }.show()
                true
            }
        } else if (tab == 2) {
            val groups = all.groupBy { genre(it) }.toList().filter { it.first.contains(q, true) }.sortedBy { it.first }
            items.adapter = adapter(groups.map { "${it.first} (${it.second.size})" })
            items.setOnItemClickListener { _, _, i, _ -> library.visibility = View.GONE; start(groups[i].second) }
            items.setOnItemLongClickListener(null)
        } else {
            val sets = everything().withIndex().filter { it.value.first.contains(q, true) }
            items.adapter = adapter(sets.map { "${it.value.first} (${it.value.second.size})" })
            items.setOnItemClickListener { _, _, i, _ ->
                chosen = sets[i].index; library.visibility = View.GONE; start() }
            items.setOnItemLongClickListener { _, _, i, _ ->
                val name = sets[i].value.first
                if (name.startsWith("★ ")) AlertDialog.Builder(this).setTitle("¿Borrar ${name.drop(2)}?")
                    .setPositiveButton("Borrar") { _, _ ->
                        prefs.edit().remove("list:" + name.drop(2)).apply(); chosen = 0; fill() }
                    .setNegativeButton("Cancelar", null).show()
                true
            }
        }
    }

    // Salvapantallas: botón, o solo tras 10 minutos sonando sin tocar la pantalla
    private lateinit var saver: Saver
    private lateinit var fx: View
    private var idle = SystemClock.elapsedRealtime()
    private var swallow = false

    private fun showSaver() {
        saver.visibility = View.VISIBLE
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(WindowInsets.Type.systemBars())
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        idle = SystemClock.elapsedRealtime()
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            swallow = saver.visibility == View.VISIBLE
            if (swallow) {
                saver.visibility = View.GONE; saver.release()
                if (Build.VERSION.SDK_INT >= 30) window.insetsController?.show(WindowInsets.Type.systemBars())
            }
        }
        return swallow || super.dispatchTouchEvent(e)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (library.visibility == View.VISIBLE) library.visibility = View.GONE
        else if (fx.visibility == View.VISIBLE) fx.visibility = View.GONE
        else super.onBackPressed()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        loadSettings(); order = prefs.getInt("order", 0)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; fitsSystemWindows = true
            setBackgroundColor(back)
        }
        val edge = Color.rgb(80, 84, 105)
        val bar = LinearLayout(this); val bar2 = LinearLayout(this)
        fun top(label: String, action: (Button) -> Unit) {
            lateinit var k: Button
            k = key(label, edge) { action(k) }
            (if (bar.childCount < 6) bar else bar2).addView(k, cell(0, dp(36), 1f))
        }
        val orders = listOf("Aleatorio", "En orden", "Por BPM")
        val styles = listOf("Suave", "Rápida", "Corte")
        top("📚 Música") { fx.visibility = View.GONE; library.visibility = View.VISIBLE; fill() }
        top("▶ Play") { start() }
        top("⏯ Pausa") { send("pause") }
        top("⏭ Mezclar") { send("next") }
        top("⏹ Stop") { send("stop") }
        top("🔀 ${orders[order]}") { order = (order + 1) % 3; prefs.edit().putInt("order", order).apply(); it.text = "🔀 ${orders[order]}" }
        top("🎚 ${styles[DjService.style]}") {
            DjService.style = (DjService.style + 1) % 3; it.text = "🎚 ${styles[DjService.style]}" }
        top("✨ Auto FX: ${if (DjService.autoFx) "Sí" else "No"}") {
            DjService.autoFx = !DjService.autoFx; it.text = "✨ Auto FX: ${if (DjService.autoFx) "Sí" else "No"}" }
        top("🎛 Efectos") { fx.visibility = if (fx.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        top("🌈 Visual") { showSaver() }
        top("⚙ Config") { settings() }
        top("📋 Próximos") { upcoming() }
        top("📊 Ecualizador") { equalizer() }
        root.addView(bar); root.addView(bar2)

        decks = listOf(DeckView(cyan, "BANDEJA A"), DeckView(orange, "BANDEJA B"))
        val mixer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        team(mixer)
        fun control(label: String, view: View) {
            mixer.addView(text(label, Color.LTGRAY).apply { textSize = 11f })
            mixer.addView(view, LinearLayout.LayoutParams(-1, dp(28)))
        }
        control("VOLUMEN", slider(100, (DjService.master * 100).toInt(), { DjService.master = it / 100f }))
        fader = slider(1000, 0, { DjService.inst?.cross(it / 1000f) }, { DjService.inst?.release() })
        control("A  ◀ CROSSFADER ▶  B", fader)

        val middle = LinearLayout(this)
        middle.addView(decks[0], cell(0, -1, 1.2f))
        middle.addView(ScrollView(this).apply { addView(mixer) }, LinearLayout.LayoutParams(0, -1, 1f))
        middle.addView(decks[1], cell(0, -1, 1.2f))
        root.addView(middle, LinearLayout.LayoutParams(-1, 0, 1f))
        fx = effects().apply { visibility = View.GONE }
        library = buildLibrary()
        saver = Saver(this).apply { visibility = View.GONE }
        val screen = FrameLayout(this).apply {
            addView(root)
            addView(fx, FrameLayout.LayoutParams(-1, dp(170), Gravity.BOTTOM))
            addView(library); addView(saver)
        }
        setContentView(screen)
        val wanted = mutableListOf(audio)
        wanted += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(wanted.toTypedArray(), 1)
    }

    private val refresh = object : Runnable {
        override fun run() {
            DjService.inst?.info()?.forEachIndexed { i, d -> decks[i].show(d) }
            DjService.inst?.let { if (!fader.isPressed) fader.progress = (it.crossPos() * 1000).toInt() }
            val now = SystemClock.elapsedRealtime()
            if (DjService.inst?.info()?.any { it.playing } != true) idle = now
            else if (now - idle >= 600_000 && saver.visibility != View.VISIBLE) showSaver()
            handler.postDelayed(this, 50)
        }
    }
    override fun onResume() { super.onResume(); idle = SystemClock.elapsedRealtime(); handler.post(refresh) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(refresh); saver.release() }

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
                    tab = 1; fill()
                }.show()
            }.show()
    }

    private fun start(from: List<Track>? = null, first: Track? = null) {
        val songs = from ?: everything().getOrNull(chosen)?.second ?: return
        if (songs.isEmpty()) return
        fun play(q: List<Track>) {
            val i = q.indexOf(first).coerceAtLeast(0)
            DjService.queue = q.drop(i) + q.take(i); send("play")
        }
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

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        val uri = data?.data ?: return
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (req == 3) { prefs.edit().putString("crest" + skins.indexOf(skin), uri.toString()).apply(); recreate() }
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
        scan(found)
        lists = if (found.isEmpty()) emptyList()
            else listOf("Toda mi música" to found.toList()) + found.groupBy { it.folder }.toList()
    }
}
