package com.autodj

import android.app.*
import android.content.Intent
import android.media.*
import android.media.audiofx.Equalizer
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.graphics.drawable.Icon
import android.os.*
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.util.concurrent.Executors
import kotlin.math.*

class DjService : Service() {
    companion object { var queue = listOf<Track>(); var running = false
        var inst: DjService? = null; val eq = Array(2) { floatArrayOf(0f, 0f, 0f) }; val vol = floatArrayOf(1f, 1f); var autoFx = true; const val HEAD = 0.8f
        var master = 1f; var style = 0
        var boostBass = 0; var boostVol = 0; var boost3d = 0 }

    private inner class Deck(val n: Int) {
        val fx = DjFx()
        val player = ExoPlayer.Builder(this@DjService, object : DefaultRenderersFactory(this@DjService) {
            override fun buildAudioSink(context: android.content.Context, enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(fx)).build()
        }).build()
        var eq: Equalizer? = null
        private var bb: android.media.audiofx.BassBoost? = null
        private var loud: android.media.audiofx.LoudnessEnhancer? = null
        private var wide: android.media.audiofx.Virtualizer? = null
        private var limiter: android.media.audiofx.DynamicsProcessing? = null
        fun boost() {
            val id = player.audioSessionId
            if (android.os.Build.VERSION.SDK_INT >= 28 && limiter == null) runCatching {
                                val config = android.media.audiofx.DynamicsProcessing.Config.Builder(android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                    false, 0, false, 0, false, 0, true).build()
                limiter = android.media.audiofx.DynamicsProcessing(0, id, config).apply {
                    setLimiterAllChannelsTo(android.media.audiofx.DynamicsProcessing.Limiter(
                        true, true, 0, 1f, 80f, 10f, -3f, 0f))
                    enabled = true
                }
            }
            runCatching { (bb ?: android.media.audiofx.BassBoost(0, id).also { bb = it }).apply {
                setStrength((boostBass * 6).toShort()); enabled = boostBass > 0 } }
            runCatching { (loud ?: android.media.audiofx.LoudnessEnhancer(id).also { loud = it }).apply {
                setTargetGain(boostVol * 5); enabled = boostVol > 0 } }
            runCatching { (wide ?: android.media.audiofx.Virtualizer(0, id).also { wide = it }).apply {
                setStrength((boost3d * 10).toShort()); enabled = boost3d > 0 } }
        }
        fun free() { runCatching { limiter?.release(); bb?.release(); loud?.release(); wide?.release() } }
        var track: Track? = null
        var beat: Beat? = null
        var cue: Long? = null
        fun level() = (master * HEAD * vol[n] * (beat?.gain ?: 1f)).coerceAtMost(1f)
        // Dónde termina el sonido (sin el silencio final)
        fun end(): Long {
            val ms = track?.ms ?: 0L
            val x = beat ?: return ms
            return if (x.len >= ms - 3000 && x.end > ms / 2) minOf(x.end, ms) else ms
        }
        // Dónde entra: el CUE, o el primer golpe después del silencio inicial
        fun entry(): Long {
            cue?.let { return it }
            val x = beat ?: return 0L
            return (x.first + kotlin.math.ceil(maxOf(0.0, x.start - x.first) / x.period) * x.period).toLong()
        }
        init {
            val id = getSystemService(AudioManager::class.java).generateAudioSessionId()
            player.audioSessionId = id
            player.setWakeMode(C.WAKE_MODE_LOCAL)
            eq = runCatching { Equalizer(0, id).apply { enabled = true } }.getOrNull()
        }
        fun load(t: Track) {
            track = t; beat = null; cue = null
            player.setMediaItem(MediaItem.fromUri(t.uri)); player.prepare()
            worker.execute {
                val b = Analyzer.analyze(this@DjService, t.uri)
                main.post { if (track == t) { beat = b; b?.let { fx.beatMs = it.period.toFloat() } } }
            }
        }
        var bassOn = true
        fun bass(on: Boolean) { bassOn = on; apply() }
        fun apply() { runCatching { eq?.let {
            val min = it.bandLevelRange[0].toInt(); val max = it.bandLevelRange[1].toInt()
            val n = it.numberOfBands.toInt()
            for (i in 0 until n) {
                val v = DjService.eq[this@Deck.n][i * 3 / n]
                var level = (v * if (v < 0) -min else max / 2).toInt()
                if (!bassOn && i < 2) level += if (i == 0) min else min / 2
                it.setBandLevel(i.toShort(), level.coerceIn(min, max).toShort())
            }
        } } }
        fun info() = DeckInfo(track?.title ?: "—", player.currentPosition, track?.ms ?: 1L,
            beat?.let { (60000 / it.period * player.playbackParameters.speed).toInt() },
            player.isPlaying, player.volume / HEAD, beat?.wave, track?.uri)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var a: Deck
    private lateinit var b: Deck
    private var index = 0
    private var fadeStart = 0L
    private var fadeMs = 0L
    private var force = false
    private lateinit var session: MediaSession
    private var shown = ""
    private var prog = 0f
    private var last = 0L
    private var hand = false
    fun crossPos() = if (decks.isEmpty()) 0f else if (a === decks[0]) prog else 1 - prog
    fun cross(x: Float) {
        if (a.track == null || !a.player.playWhenReady) return
        val t = if (a === decks[0]) x else 1 - x
        if (fadeStart == 0L && t > 0.02f) begin(false)
        if (fadeStart > 0) { hand = true; prog = t }
    }
    fun release() {
        hand = false
        if (fadeStart > 0 && prog <= 0.03f) { b.player.pause(); fadeStart = 0; prog = 0f; a.fx.auto = -1; a.bass(true); a.player.playbackParameters = PlaybackParameters.DEFAULT }
    }
    private var errors = 0
    private lateinit var focus: AudioFocusRequest

    private var decks = listOf<Deck>()
    fun info() = decks.map { it.info() }
    fun applyEq() = decks.forEach { it.apply() }
    fun applyBoost() = decks.forEach { it.boost() }
    fun sessions() = decks.map { it.player.audioSessionId to (if (it.player.isPlaying) it.player.volume else 0f) }

    private fun busy() = fadeStart > 0
    fun toggle(side: Int): String? {
        val d = decks[side]
        if (busy()) return "Esperá que termine la mezcla"
        if (d !== a) { force = true }
        else if (a.player.playWhenReady) { a.player.pause(); return null }
        a.player.play(); last = SystemClock.elapsedRealtime()
        main.removeCallbacks(tick); main.post(tick)
        return null
    }
    fun cue(side: Int): String? {
        val d = decks[side]
        if (busy()) return "Esperá que termine la mezcla"
        if (d.player.playWhenReady) { d.player.pause(); d.player.seekTo(d.entry()); return null }
        d.cue = d.player.currentPosition
        return "CUE guardado"
    }
    fun seek(side: Int, x: Float) {
        val d = decks[side]
        val ms = d.track?.ms ?: return
        if (busy()) return
        val to = (ms * x.coerceIn(0f, 0.98f)).toLong()
        d.player.seekTo(to); if (d !== a) d.cue = to
    }

    // Lista de próximos temas
    fun upcoming(): List<Track> = if (queue.isEmpty()) emptyList()
        else (1 until queue.size).map { queue[(index + it) % queue.size] }
    // op: 0 = siguiente, 1 = subir, 2 = bajar, 3 = quitar
    fun change(pos: Int, t: Track, op: Int): String? {
        if (busy()) return "Esperá que termine la mezcla"
        val at = index % queue.size
        val q = (queue.drop(at) + queue.take(at)).toMutableList()
        val i = pos + 1
        if (q.getOrNull(i) != t) return "La lista cambió, abrila de nuevo"
        q.removeAt(i)
        if (op != 3) q.add(when (op) { 0 -> 1; 1 -> maxOf(1, i - 1); else -> minOf(q.size, i + 1) }, t)
        queue = q; index = 0
        val next = q[1 % q.size]
        if (b.track != next) b.load(next)
        return null
    }

    // Tema elegido a mano en una bandeja (0 = A, 1 = B)
    fun pick(side: Int, t: Track): String {
        if (queue.isEmpty()) return "Tocá Play primero"
        if (fadeStart > 0) return "Esperá que termine la mezcla"
        val at = index % queue.size
        queue = queue.toMutableList().apply { add(at + 1, t) }
        index = at
        if (decks[side] !== a) { b.load(t); return "Entra en la próxima mezcla" }
        index++
        a.load(t); a.player.playbackParameters = PlaybackParameters.DEFAULT; a.player.play()
        b.load(queue[(index + 1) % queue.size])
        main.removeCallbacks(tick); last = SystemClock.elapsedRealtime(); main.post(tick)
        return "Sonando"
    }

    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        running = true
        a = Deck(0); b = Deck(1); decks = listOf(a, b); inst = this; applyBoost()
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setOnAudioFocusChangeListener {
            if (it < 0) { a.player.pause(); b.player.pause(); main.removeCallbacks(tick) }
            else { a.player.play(); if (fadeStart > 0) b.player.play(); main.removeCallbacks(tick); main.post(tick) }
        }.build()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("dj", "AutoDJ", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "AutoDJ")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() { if (!a.player.playWhenReady) command("pause") }
            override fun onPause() { if (a.player.playWhenReady) command("pause") }
            override fun onSkipToNext() { force = true }
            override fun onStop() { stopSelf() }
        })
        session.isActive = true
        startForeground(1, notification("AutoDJ", true))
    }

    private fun command(c: String) { onStartCommand(Intent().setAction(c), 0, 0) }

    private fun action(icon: Int, label: String, cmd: String, code: Int) = Notification.Action.Builder(
        Icon.createWithResource(this, icon), label, PendingIntent.getService(this, code,
            Intent(this, DjService::class.java).setAction(cmd), PendingIntent.FLAG_IMMUTABLE)).build()

    private fun notification(title: String, playing: Boolean) = Notification.Builder(this, "dj")
        .setContentTitle(title).setContentText("AutoDJ")
        .setSmallIcon(android.R.drawable.ic_media_play)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setContentIntent(PendingIntent.getActivity(this, 9,
            Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .addAction(action(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            "Pausa", "pause", 1))
        .addAction(action(android.R.drawable.ic_media_next, "Siguiente", "next", 2))
        .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "Detener", "stop", 3))
        .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken)
            .setShowActionsInCompactView(0, 1, 2))
        .build()

    // Actualiza la pantalla de bloqueo solo cuando cambia algo
    private fun publish() {
        val title = a.track?.title ?: return
        val playing = a.player.playWhenReady
        if (shown == "$title$playing") return
        shown = "$title$playing"
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_STOP)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
            .build())
        getSystemService(NotificationManager::class.java).notify(1, notification(title, playing))
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        when (i?.action) {
            "play" -> if (queue.isNotEmpty()) {
                getSystemService(AudioManager::class.java).requestAudioFocus(focus)
                main.removeCallbacks(tick)
                b.player.stop(); a.fx.auto = -1; b.fx.auto = -1; fadeStart = 0; prog = 0f; hand = false; force = false; index = 0; errors = 0
                a.load(queue[0]); a.player.volume = a.level(); a.bass(true)
                a.player.playbackParameters = PlaybackParameters.DEFAULT; a.player.play()
                b.load(queue[1 % queue.size])
                main.post(tick)
            }
            "next" -> force = true
            "pause" -> if (a.player.playWhenReady) {
                main.removeCallbacks(tick); a.player.pause(); b.player.pause()
            } else {
                a.player.play(); if (fadeStart > 0) b.player.play()
                last = SystemClock.elapsedRealtime(); main.post(tick)
            }
            else -> stopSelf()
        }
        if (running && i?.action != "stop") publish()
        return START_NOT_STICKY
    }

    private val tick = object : Runnable {
        override fun run() {
            if (fadeStart > 0) fade() else { a.player.volume = a.level(); check() }
            last = SystemClock.elapsedRealtime()
            publish()
            main.postDelayed(this, 20)
        }
    }

    private fun check() {
        if (a.player.playerError != null) {
            if (++errors > queue.size) { stopSelf(); return }
            force = true
        }
        if (!a.player.playWhenReady && !force) return
        // Vuelve suavemente al tempo original
        val s = a.player.playbackParameters.speed
        if (s != 1f) a.player.setPlaybackSpeed(if (abs(s - 1f) < 0.001f) 1f else s + (1f - s) * 0.003f)

        val x = a.beat; val y = b.beat
        var ratio = if (x != null && y != null) y.period / x.period else 0.0
        if (ratio > 1.5) ratio /= 2 else if (ratio in 0.01..0.67) ratio *= 2
        val sync = ratio in 0.92..1.08
        val length = span(sync)
        val left = a.end() - a.player.currentPosition
        val ended = a.player.playbackState == Player.STATE_ENDED
        if (!force && !ended && left > length + 1500) return
        // Espera el golpe para entrar a tiempo
        if (sync && !ended && !force && left > length) {
            val phase = (a.player.currentPosition - x!!.first).mod(x.period)
            if (phase > 30) return
        }
        begin(sync)
    }

    private fun span(sync: Boolean): Long {
        val beats = if (style == 0) 16 else 4
        return if (style == 2) 300L else if (sync) (a.beat!!.period * beats).toLong() else beats * 250L + 500
    }

    private fun begin(sync: Boolean) {
        val x = a.beat; val y = b.beat
        var ratio = if (x != null && y != null) y.period / x.period else 1.0
        if (ratio > 1.5) ratio /= 2 else if (ratio < 0.67) ratio *= 2
        force = false; prog = 0f; a.player.play()
        fadeMs = span(sync && x != null)
        b.player.playbackParameters = PlaybackParameters(if (ratio in 0.92..1.08) ratio.toFloat() else 1f)
        b.player.seekTo(b.entry())
        b.player.volume = 0f; b.bass(false); b.player.play()
        fadeStart = 1L; last = SystemClock.elapsedRealtime()
        // Efecto automático sobre el tema que sale
        if (autoFx) a.fx.auto = intArrayOf(0, 1, 3, 4, 5).filter { it != lastAuto }.random().also { lastAuto = it }
    }
    private var lastAuto = -1

    private fun fade() {
        if (!hand) prog += minOf(SystemClock.elapsedRealtime() - last, 100L) / fadeMs.toFloat()
        val t = prog.coerceIn(0f, 1f)
        a.player.volume = cos(t * PI.toFloat() / 2) * a.level()
        b.player.volume = sin(t * PI.toFloat() / 2) * b.level()
        a.bass(t < 0.5f); b.bass(t >= 0.5f)
        if (t >= 1f && !hand) {
            a.fx.auto = -1; a.player.stop(); a = b.also { b = a }
            fadeStart = 0; prog = 0f; index++
            b.load(queue[(index + 1) % queue.size])
        }
    }

    override fun onDestroy() {
        running = false; inst = null; session.release()
        main.removeCallbacksAndMessages(null); worker.shutdownNow()
        listOf(a, b).forEach { it.free(); it.eq?.release(); it.player.release() }
        getSystemService(AudioManager::class.java).abandonAudioFocusRequest(focus)
    }
}

data class DeckInfo(val title: String, val pos: Long, val ms: Long, val bpm: Int?, val playing: Boolean, val volume: Float, val wave: FloatArray?, val uri: android.net.Uri?)
