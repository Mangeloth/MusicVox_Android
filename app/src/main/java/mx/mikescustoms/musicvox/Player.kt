@file:Suppress("UnsafeOptInUsageError", "DEPRECATION")
package mx.mikescustoms.musicvox

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Motor de reproducción. Dos «decks» (como en iPhone) para fundir una canción con la siguiente;
 * con fundido en 0 la siguiente queda preparada y arranca al instante.
 */
object PlayerEngine {
    enum class Repeat { OFF, ALL, ONE }

    var queue: MutableList<Track> = mutableListOf(); private set
    var index = 0; private set
    var isPlaying = false; private set
    var isLoading = false; private set
    var shuffle = false; private set
    var repeatMode = Repeat.OFF; private set
    private var originalQueue: List<Track> = emptyList()
    var sleepAt: Long? = null; private set
    var sleepAtTrackEnd = false; private set

    private class Deck(val player: ExoPlayer, val proc: DeckProcessor) { var track: Track? = null; var fadeStart = 0L; var fadeLen = 0L; var fadeIn = true }
    private lateinit var decks: Array<Deck>
    private var active = 0
    private var preparedIndex: Int? = null
    private var fading: Int? = null
    private lateinit var app: Context
    var session: MediaSession? = null; private set
    private var lastTick = 0L
    private var serviceStarted = false

    val current: Track? get() = queue.getOrNull(index)
    val currentTime: Double get() = if (::decks.isInitialized) max(0L, decks[active].player.currentPosition) / 1000.0 else 0.0
    val duration: Double get() {
        if (!::decks.isInitialized) return 0.0
        val d = decks[active].player.duration
        return if (d == C.TIME_UNSET || d <= 0) current?.duration ?: 0.0 else d / 1000.0
    }
    val visualEnergy: Double? get() = if (isPlaying && ::decks.isInitialized) decks[active].proc.energy else null
    val visualTreble: Double? get() = if (isPlaying && ::decks.isInitialized) decks[active].proc.treble else null

    fun init(ctx: Context) {
        app = ctx.applicationContext
        decks = arrayOf(makeDeck(0), makeDeck(1))
        session = MediaSession.Builder(app, SessionPlayer(decks[0].player)).setId("musicvox").build()
        Events.on(AudioSettings.CHANGED) { applyAudio() }
        Events.on(Events.LOUDNESS) { decks.forEach { it.proc.gainDb = Loudness.gainFor(it.track) } }
        val tick = object : Runnable { override fun run() { tick(); mainHandler.postDelayed(this, 250) } }
        mainHandler.post(tick)
        restore()
    }

    private fun makeDeck(i: Int): Deck {
        val proc = DeckProcessor()
        val renderers = RenderersFactory { handler, _, audioListener, _, _ ->
            val sink = DefaultAudioSink.Builder().setAudioProcessors(arrayOf(proc)).build()
            arrayOf<Renderer>(MediaCodecAudioRenderer(app, MediaCodecSelector.DEFAULT, handler, audioListener, sink))
        }
        val p = ExoPlayer.Builder(app, renderers)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) deckEnded(i)
                if (i == active) { isLoading = state == Player.STATE_BUFFERING; post() }
            }
            override fun onPlayerError(error: PlaybackException) { if (i == active) skipBroken() }
            override fun onIsPlayingChanged(playing: Boolean) {
                // Pausas que vienen de fuera (audífonos desconectados, otra app, la notificación).
                if (i == active && !playing && isPlaying && p.playbackState == Player.STATE_READY && !p.playWhenReady) { isPlaying = false; post(); persist() }
                if (i == active && playing && !isPlaying) { isPlaying = true; post() }
            }
        })
        val d = Deck(p, proc)
        proc.gains = AudioSettings.currentGains
        return d
    }

    private fun applyAudio() {
        val pp = PlaybackParameters(AudioSettings.speed.toFloat(), 2.0.pow(AudioSettings.pitch / 12).toFloat())
        for (d in decks) { d.player.playbackParameters = pp; d.proc.gains = AudioSettings.currentGains; d.proc.gainDb = Loudness.gainFor(d.track) }
    }

    // MARK: Control

    fun play(list: List<Track>, startAt: Int = 0, shuffled: Boolean = false) {
        if (list.isEmpty()) return
        originalQueue = list
        shuffle = shuffled
        if (shuffled) {
            val rest = list.toMutableList()
            val first = rest.removeAt(min(startAt, rest.size - 1))
            queue = (listOf(first) + rest.shuffled()).toMutableList(); index = 0
        } else { queue = list.toMutableList(); index = min(startAt, list.size - 1) }
        startCurrent()
    }

    fun playNext(tracks: List<Track>) {
        if (queue.isEmpty()) { play(tracks); return }
        cancelPrepared(); queue.addAll(index + 1, tracks); originalQueue = originalQueue + tracks; post()
    }

    fun enqueue(tracks: List<Track>) {
        if (queue.isEmpty()) { play(tracks); return }
        cancelPrepared(); queue.addAll(tracks); originalQueue = originalQueue + tracks; post()
    }

    fun togglePlay() = if (isPlaying) pause() else resume()

    fun pause() {
        cancelPrepared()
        decks[active].player.pause()
        fading?.let { stopDeck(it) }
        isPlaying = false
        post(); persist()
    }

    fun resume() {
        if (current == null) return
        val p = decks[active].player
        if (decks[active].track == null || p.playbackState == Player.STATE_IDLE) { val at = savedPosition; savedPosition = 0.0; startCurrent(resumeAt = at); return }
        ensureService()
        p.volume = 1f
        p.play()
        isPlaying = true
        post()
    }

    fun next() {
        if (queue.isEmpty()) return
        when {
            index + 1 < queue.size -> index += 1
            repeatMode != Repeat.OFF -> index = 0
            else -> { pause(); seek(0.0); return }
        }
        startCurrent()
    }

    fun previous() {
        if (queue.isEmpty()) return
        if (currentTime > 3 || index == 0) { seek(0.0); return }
        index -= 1; startCurrent()
    }

    fun jump(i: Int) { if (i in queue.indices) { index = i; startCurrent() } }

    fun remove(i: Int) {
        if (i !in queue.indices || i == index) return
        cancelPrepared(); queue.removeAt(i); if (i < index) index -= 1; post()
    }

    fun move(a: Int, b: Int) {
        if (a !in queue.indices || b !in queue.indices || a == b) return
        cancelPrepared()
        val cur = current
        queue.add(b, queue.removeAt(a))
        cur?.let { c -> index = queue.indexOfFirst { it === c }.takeIf { it >= 0 } ?: index }
        post()
    }

    fun seek(seconds: Double) {
        cancelPrepared()
        decks[active].player.seekTo((seconds * 1000).toLong())
        Events.post(Events.TICK)
    }

    fun toggleShuffle() {
        cancelPrepared()
        val cur = current
        shuffle = !shuffle
        if (cur != null) {
            if (shuffle) { val rest = queue.toMutableList(); rest.removeAt(index); queue = (listOf(cur) + rest.shuffled()).toMutableList(); index = 0 }
            else { queue = originalQueue.toMutableList(); index = queue.indexOfFirst { it === cur }.takeIf { it >= 0 } ?: 0 }
        }
        post()
    }

    fun cycleRepeat() {
        cancelPrepared()
        repeatMode = when (repeatMode) { Repeat.OFF -> Repeat.ALL; Repeat.ALL -> Repeat.ONE; Repeat.ONE -> Repeat.OFF }
        post()
    }

    fun setSleepTimer(minutes: Int?) { sleepAtTrackEnd = false; sleepAt = minutes?.let { System.currentTimeMillis() + it * 60_000L }; post() }
    fun setSleepAtTrackEnd() { sleepAt = null; sleepAtTrackEnd = true; post() }

    // MARK: Interno

    private val nextIndex: Int? get() = when {
        repeatMode == Repeat.ONE -> index
        index + 1 < queue.size -> index + 1
        repeatMode == Repeat.ALL && queue.isNotEmpty() -> 0
        else -> null
    }

    private fun mediaItem(t: Track): MediaItem {
        val md = MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album).setAlbumArtist(t.albumArtist)
        ArtworkCache.cached(t, 400)?.let { b ->
            val o = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 85, o)
            md.setArtworkData(o.toByteArray(), MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        }
        return MediaItem.Builder().setUri(t.uri).setMediaId(t.id).setMediaMetadata(md.build()).build()
    }

    private fun load(deck: Int, t: Track, fromMs: Long = 0) {
        val d = decks[deck]
        d.track = t
        // De la nube y aún no está en el equipo: primero se descarga (unos segundos).
        val c = t.cloud
        if (c != null && t.isRemote) {
            d.player.stop(); d.player.clearMediaItems()
            CloudStore.fetch(c) { file ->
                if (d.track !== t) return@fetch
                if (file == null) {
                    ArtworkCache.ctx.toast("No se pudo descargar «${t.title}»")
                    if (decks[active] === d) next()
                    return@fetch
                }
                load(deck, t, fromMs)
            }
            return
        }
        d.proc.gainDb = Loudness.gainFor(t)
        if (AudioSettings.normalize) Loudness.analyzeIfNeeded(t)
        d.player.setMediaItem(mediaItem(t), fromMs)
        d.player.playbackParameters = PlaybackParameters(AudioSettings.speed.toFloat(), 2.0.pow(AudioSettings.pitch / 12).toFloat())
        d.player.prepare()
    }

    private fun startCurrent(resumeAt: Double = 0.0) {
        val t = current ?: return
        cancelPrepared()
        fading?.let { stopDeck(it) }
        val d = decks[active]
        load(active, t, (resumeAt * 1000).toLong())
        d.player.volume = 1f
        d.player.playWhenReady = true
        isPlaying = true
        ensureService()
        trackStarted(t)
        // Carga la carátula y la pasa a la notificación cuando llega.
        ArtworkCache.image(t, 400) { if (decks[active].track === t) decks[active].player.replaceMediaItem(0, mediaItem(t)) }
    }

    private fun trackStarted(t: Track) {
        PlayStats.trackChanged(t)
        session?.player = SessionPlayer(decks[active].player)
        post(); persist()
    }

    private fun cancelPrepared() {
        val other = 1 - active
        if (preparedIndex != null && fading != other) { decks[other].player.stop(); decks[other].player.clearMediaItems(); decks[other].track = null }
        preparedIndex = null
    }

    private fun stopDeck(i: Int) {
        decks[i].player.stop(); decks[i].player.clearMediaItems(); decks[i].track = null
        if (fading == i) fading = null
    }

    /** Prepara la siguiente canción en el otro deck para que entre sin hueco. */
    private fun prepareNext() {
        val ni = nextIndex ?: return
        if (preparedIndex == ni || fading != null) return
        val other = 1 - active
        load(other, queue[ni])
        decks[other].player.playWhenReady = false
        preparedIndex = ni
    }

    /** Pasa al deck preparado. Con fundido, el actual baja mientras el nuevo sube. */
    private fun switchToPrepared(fadeMs: Long) {
        val ni = preparedIndex ?: return
        val old = active
        val new = 1 - active
        preparedIndex = null
        if (repeatMode == Repeat.ONE && ni == index) {} else index = ni
        active = new
        val nd = decks[new]
        if (fadeMs > 0) {
            fading = old
            val now = SystemClock.uptimeMillis()
            decks[old].fadeStart = now; decks[old].fadeLen = fadeMs; decks[old].fadeIn = false
            nd.fadeStart = now; nd.fadeLen = fadeMs; nd.fadeIn = true
            nd.player.volume = 0f
        } else { stopDeck(old); nd.player.volume = 1f }
        nd.player.play()
        trackStarted(queue[index])
    }

    private fun deckEnded(i: Int) {
        if (i != active) { stopDeck(i); return }
        if (sleepAtTrackEnd) { sleepAtTrackEnd = false; isPlaying = false; decks[active].player.pause(); decks[active].player.seekTo(0); post(); return }
        if (preparedIndex != null && decks[1 - active].player.playbackState == Player.STATE_READY) { switchToPrepared(0); return }
        val ni = nextIndex
        if (ni == null) {
            // Fin de la cola: se queda en la última canción, en pausa al inicio.
            isPlaying = false
            decks[active].player.pause(); decks[active].player.seekTo(0)
            post(); persist(); return
        }
        index = ni; startCurrent()
    }

    private fun skipBroken() {
        val ni = nextIndex
        if (ni == null || ni == index) { isPlaying = false; post(); return }
        index = ni; startCurrent()
    }

    private fun tick() {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastTick == 0L) 0.0 else (now - lastTick) / 1000.0
        lastTick = now
        if (!::decks.isInitialized) return
        // Fundidos en curso.
        for ((i, d) in decks.withIndex()) if (d.fadeLen > 0) {
            val k = ((now - d.fadeStart).toFloat() / d.fadeLen).coerceIn(0f, 1f)
            d.player.volume = if (d.fadeIn) k else 1 - k
            if (k >= 1f) { d.fadeLen = 0; if (!d.fadeIn) stopDeck(i) }
        }
        if (!isPlaying) return
        if (!isLoading) PlayStats.listened(dt * AudioSettings.speed)
        sleepAt?.let { if (System.currentTimeMillis() >= it) { sleepAt = null; pause() } }
        val remaining = max(duration - currentTime, 0.0) / max(AudioSettings.speed, 0.1)
        if (!sleepAtTrackEnd && remaining < 10 && duration > 0) prepareNext()
        val xf = AudioSettings.crossfade
        if (xf > 0 && preparedIndex != null && fading == null && remaining <= min(xf, max(duration / 3, 0.5))
            && decks[1 - active].player.playbackState == Player.STATE_READY) {
            switchToPrepared((min(xf, remaining) * 1000).toLong())
        }
        Events.post(Events.TICK)
        if (now / 5000 != (now - 250) / 5000) persist()
    }

    private fun ensureService() {
        if (serviceStarted) return
        serviceStarted = true
        try {
            val i = Intent(app, PlaybackService::class.java)
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i) else app.startService(i)
        } catch (_: Exception) { serviceStarted = false }
    }

    fun serviceStopped() { serviceStarted = false }

    private fun post() = Events.post(Events.PLAYER)

    // MARK: Recordar la cola al cerrar la app

    private var savedPosition = 0.0

    private fun persist() {
        val p = app.getSharedPreferences("player", Context.MODE_PRIVATE)
        p.edit().putString("queue", queue.joinToString("\n") { it.id }).putInt("index", index)
            .putFloat("pos", currentTime.toFloat()).putBoolean("shuffle", shuffle).putString("repeat", repeatMode.name).apply()
    }

    private fun restore() {
        val p = app.getSharedPreferences("player", Context.MODE_PRIVATE)
        val ids = p.getString("queue", "")!!.split("\n").filter { it.isNotEmpty() }
        if (ids.isEmpty()) return
        var done = false
        Events.on(Events.LIBRARY) {
            if (done || queue.isNotEmpty()) return@on
            done = true
            val list = ids.mapNotNull { LibraryStore.track(it) }
            if (list.isEmpty()) return@on
            queue = list.toMutableList(); originalQueue = list
            index = p.getInt("index", 0).coerceIn(0, list.size - 1)
            shuffle = p.getBoolean("shuffle", false)
            repeatMode = runCatching { Repeat.valueOf(p.getString("repeat", "OFF")!!) }.getOrDefault(Repeat.OFF)
            savedPosition = p.getFloat("pos", 0f).toDouble()
            post()
        }
    }
}

/**
 * El reproductor que ve el sistema (notificación, pantalla de bloqueo, audífonos Bluetooth).
 * Los botones de anterior/siguiente van a la cola de MusicVox.
 */
class SessionPlayer(p: Player) : ForwardingPlayer(p) {
    override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
        .addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_PLAY_PAUSE).build()
    override fun isCommandAvailable(command: Int) = availableCommands.contains(command)
    override fun seekToNext() = PlayerEngine.next()
    override fun seekToNextMediaItem() = PlayerEngine.next()
    override fun seekToPrevious() = PlayerEngine.previous()
    override fun seekToPreviousMediaItem() = PlayerEngine.previous()
    override fun play() = PlayerEngine.resume()
    override fun pause() = PlayerEngine.pause()
    override fun setPlayWhenReady(playWhenReady: Boolean) { if (playWhenReady) PlayerEngine.resume() else PlayerEngine.pause() }
    override fun hasNextMediaItem() = true
    override fun hasPreviousMediaItem() = true
}

/** Servicio que mantiene la música sonando con la app cerrada y muestra la notificación. */
class PlaybackService : MediaSessionService() {
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = PlayerEngine.session
    override fun onCreate() {
        super.onCreate()
        PlayerEngine.session?.let { addSession(it) }
    }
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!PlayerEngine.isPlaying) { PlayerEngine.serviceStopped(); stopSelf() }
    }
    override fun onDestroy() { PlayerEngine.serviceStopped(); super.onDestroy() }
}
