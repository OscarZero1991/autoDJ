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

data class Track(val uri: android.net.Uri, val title: String, val folder: String, val ms: Long)

class MainActivity : Activity() {
    private val audio = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    private lateinit var list: ListView
    private var lists = listOf<Pair<String, List<Track>>>()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        list = ListView(this).apply { choiceMode = ListView.CHOICE_MODE_SINGLE }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        fun button(text: String, action: () -> Unit) =
            root.addView(Button(this).apply { this.text = text; setOnClickListener { action() } })
        button("▶ PLAY") {
            val i = list.checkedItemPosition
            if (i in lists.indices) { DjService.queue = lists[i].second.shuffled(); send("play") }
            else Toast.makeText(this, "Elegí una lista", Toast.LENGTH_SHORT).show()
        }
        button("⏭ Mezclar siguiente") { send("next") }
        button("⏹ Detener") { send("stop") }
        root.addView(list)
        setContentView(root)
        val wanted = mutableListOf(audio)
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(wanted.toTypedArray(), 1)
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
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_single_choice,
            lists.map { "${it.first} (${it.second.size})" })
    }
}
