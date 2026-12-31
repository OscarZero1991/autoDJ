package com.autodj

import android.app.*
import android.content.Intent
import android.media.*
import android.media.audiofx.Equalizer
import android.os.*
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.Executors
import kotlin.math.*

class DjService : Service() {
    companion object { var queue = listOf<Track>(); var running = false
        var inst: DjService? = null; val eq = floatArrayOf(0f, 0f, 0f); var autoFx = true }

    private inner class Deck {
        val player = ExoPlayer.Builder(this@DjService).build()
        var eq: Equalizer? = null
        var track: Track? = null
        var beat: Beat? = null
        init {
            val id = getSystemService(AudioManager::class.java).generateAudioSessionId()
            player.audioSessionId = id
            player.setWakeMode(C.WAKE_MODE_LOCAL)
            eq = runCatching { Equalizer(0, id).apply { enabled = true } }.getOrNull()
        }
        fun load(t: Track) {
            track = t; beat = null
            player.setMediaItem(MediaItem.fromUri(t.uri)); player.prepare()
            worker.execute {
                val b = Analyzer.analyze(this@DjService, t.uri)
                main.post { if (track == t) beat = b }
            }
        }
        var bassOn = true
        fun bass(on: Boolean) { bassOn = on; apply() }
        fun apply() { runCatching { eq?.let {
            val min = it.bandLevelRange[0].toInt(); val max = it.bandLevelRange[1].toInt()
            val n = it.numberOfBands.toInt()
            for (i in 0 until n) {
                val v = DjService.eq[i * 3 / n]
                var level = (v * if (v < 0) -min else max).toInt()
                if (!bassOn && i < 2) level += if (i == 0) min else min / 2
                it.setBandLevel(i.toShort(), level.coerceIn(min, max).toShort())
            }
        } } }
        fun info() = DeckInfo(track?.title ?: "—", player.currentPosition, track?.ms ?: 1L,
            beat?.let { (60000 / it.period * player.playbackParameters.speed).toInt() },
            player.isPlaying, player.volume)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var a: Deck
    private lateinit var b: Deck
    private var index = 0
    private var fadeStart = 0L
    private var fadeMs = 0L
    private var force = false
    private var dropped = false
    private var errors = 0
    private lateinit var focus: AudioFocusRequest

    private var decks = listOf<Deck>()
    fun info() = decks.map { it.info() }
    fun applyEq() = decks.forEach { it.apply() }

    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        running = true
        a = Deck(); b = Deck(); decks = listOf(a, b); inst = this
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setOnAudioFocusChangeListener {
            if (it < 0) { a.player.pause(); b.player.pause(); main.removeCallbacks(tick) }
            else { a.player.play(); if (fadeStart > 0) b.player.play(); main.post(tick) }
        }.build()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("dj", "AutoDJ", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0,
            Intent(this, DjService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, "dj").setContentTitle("AutoDJ mezclando")
            .setContentText("Tocá para detener").setContentIntent(stop)
            .setSmallIcon(android.R.drawable.ic_media_play).build())
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        when (i?.action) {
            "play" -> if (queue.isNotEmpty()) {
                getSystemService(AudioManager::class.java).requestAudioFocus(focus)
                main.removeCallbacks(tick)
                b.player.stop(); fadeStart = 0; force = false; index = 0; errors = 0
                a.load(queue[0]); a.player.volume = 1f; a.bass(true)
                a.player.setPlaybackSpeed(1f); a.player.play()
                b.load(queue[1 % queue.size])
                main.post(tick)
            }
            "next" -> force = true
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private val tick = object : Runnable {
        override fun run() {
            if (fadeStart > 0) fade() else check()
            main.postDelayed(this, 20)
        }
    }

    private fun check() {
        if (a.player.playerError != null) {
            if (++errors > queue.size) { stopSelf(); return }
            force = true
        }
        // Vuelve suavemente al tempo original
        val s = a.player.playbackParameters.speed
        if (s != 1f) a.player.setPlaybackSpeed(if (abs(s - 1f) < 0.001f) 1f else s + (1f - s) * 0.003f)

        val x = a.beat; val y = b.beat
        var ratio = if (x != null && y != null) y.period / x.period else 0.0
        if (ratio > 1.5) ratio /= 2 else if (ratio in 0.01..0.67) ratio *= 2
        val sync = ratio in 0.92..1.08
        val length = if (sync) (x!!.period * 16).toLong() else 4000L
        val left = a.track!!.ms - a.player.currentPosition
        val ended = a.player.playbackState == Player.STATE_ENDED
        if (!force && !ended && left > length + 1500) return
        // Espera el golpe para entrar a tiempo
        if (sync && !ended && !force && left > length) {
            val phase = (a.player.currentPosition - x!!.first).mod(x.period)
            if (phase > 30) return
        }
        force = false; dropped = false
        fadeMs = length
        b.player.setPlaybackSpeed(if (sync) ratio.toFloat() else 1f)
        b.player.seekTo(y?.first?.toLong() ?: 0L)
        b.player.volume = 0f; b.bass(false); b.player.play()
        fadeStart = SystemClock.elapsedRealtime()
        if (sync && autoFx) Fx.riser(length / 2)
    }

    private fun fade() {
        val t = ((SystemClock.elapsedRealtime() - fadeStart) / fadeMs.toFloat()).coerceIn(0f, 1f)
        a.player.volume = cos(t * PI.toFloat() / 2)
        b.player.volume = sin(t * PI.toFloat() / 2)
        if (t >= 0.5f && !dropped) { dropped = true; a.bass(false); b.bass(true); if (autoFx) Fx.impact() }
        if (t >= 1f) {
            a.player.stop(); b.bass(true)
            a = b.also { b = a }
            fadeStart = 0
            index++
            b.load(queue[(index + 1) % queue.size])
        }
    }

    override fun onDestroy() {
        running = false; inst = null
        main.removeCallbacksAndMessages(null); worker.shutdownNow()
        listOf(a, b).forEach { it.eq?.release(); it.player.release() }
        getSystemService(AudioManager::class.java).abandonAudioFocusRequest(focus)
    }
}

data class DeckInfo(val title: String, val pos: Long, val ms: Long, val bpm: Int?, val playing: Boolean, val volume: Float)
