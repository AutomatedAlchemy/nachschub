package work.probable.nachschub

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface

/**
 * Plays the video of the item on screen, one at a time, from the main thread, in a loop.
 *
 * Like [SoundPlayer], each [play] gets a new generation and callbacks of an older player are dropped;
 * [setPaused], [seekTo] and [positionMs] serve the hold gesture and the progress bar. The picture goes to
 * the surface the page hands over ([setSurface]); playback starts once the video is prepared and a surface
 * is there. Muting sets the volume to 0, so the picture plays on. Audio focus is held only while a video
 * with a sound track plays unmuted; when focus is refused or lost, the video goes on without sound.
 */
class VideoPlayer(context: Context) {
    private val app = context.applicationContext
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
        .build()
    private val focus = SoundFocus(app, attributes)
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var generation = 0
    private var onSound: (String) -> Unit = {}
    private var ready = false // prepared
    private var begun = false // started at least once
    private var paused = false
    private var muted = false
    private var hasSound = false
    private var seeking = false
    private var seekTarget = -1L // where the running seek goes
    private var pendingSeek = -1L // the latest seek asked for while one runs or before the video was prepared

    /** Length of the current video in ms, 0 until it is prepared. */
    var durationMs = 0L
        private set

    /**
     * Starts [uri] into [surface] (it can also come later through [setSurface]). [onReady] runs once the video
     * is prepared and says whether it has a sound track; [onSize] gets its display size, [onShowing] runs when
     * its first frame is on the surface. [onSound] gets "nofocus" or "lost" when the sound has to go quiet
     * (as in [SoundPlayer]); [onFail] runs when the video cannot be played.
     */
    fun play(uri: Uri, surface: Surface?, muted: Boolean, onReady: (hasSound: Boolean) -> Unit,
             onSize: (width: Int, height: Int) -> Unit, onShowing: () -> Unit, onSound: (String) -> Unit,
             onFail: () -> Unit) {
        stop()
        val gen = generation
        val p = MediaPlayer()
        player = p
        this.surface = surface
        this.muted = muted
        this.onSound = onSound
        p.setAudioAttributes(attributes)
        p.isLooping = true
        p.setSurface(surface)
        p.setOnPreparedListener {
            if (gen != generation) return@setOnPreparedListener
            durationMs = it.duration.toLong().coerceAtLeast(0)
            hasSound = runCatching {
                it.trackInfo.any { t -> t.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO }
            }.getOrDefault(false)
            ready = true
            onReady(hasSound)
            if (gen != generation) return@setOnPreparedListener
            applySound()
            if (pendingSeek >= 0) seekTo(pendingSeek.also { pendingSeek = -1 })
            begin()
        }
        p.setOnVideoSizeChangedListener { _, w, h -> if (gen == generation && w > 0 && h > 0) onSize(w, h) }
        p.setOnInfoListener { _, what, _ ->
            if (gen == generation && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) onShowing()
            false
        }
        // Seeks run one at a time; a drag along the bar asks for many, and only the latest one counts.
        p.setOnSeekCompleteListener {
            if (gen != generation) return@setOnSeekCompleteListener
            seeking = false
            if (pendingSeek >= 0) seekTo(pendingSeek.also { pendingSeek = -1 })
        }
        p.setOnErrorListener { _, _, _ ->
            if (gen == generation) { stop(); onFail() }
            true
        }
        try {
            p.setDataSource(app, uri)
            p.prepareAsync()
        } catch (e: Exception) { // IOException, SecurityException, IllegalStateException
            stop()
            onFail()
        }
    }

    /** The surface to draw into, or null when it goes away; call before releasing the old one. */
    fun setSurface(s: Surface?) {
        if (surface === s) return
        surface = s
        player?.setSurface(s)
        begin()
    }

    private fun begin() {
        val p = player ?: return
        if (!ready || begun || paused || surface == null) return
        p.start()
        begun = true
    }

    /** Holds the video where it is, or lets it go on. The state also applies to a video that is still loading. */
    fun setPaused(pause: Boolean) {
        if (paused == pause) return
        paused = pause
        val p = player ?: return
        if (pause) { if (begun) p.pause() } else if (begun) p.start() else begin()
    }

    /** Sound off (volume 0, focus given back) or on. */
    fun setMuted(mute: Boolean) {
        if (muted == mute) return
        muted = mute
        if (ready) applySound()
    }

    private fun applySound() {
        val p = player ?: return
        val gen = generation
        if (!hasSound || muted) { focus.drop(); p.setVolume(0f, 0f); return }
        if (focus.take { if (gen == generation) { player?.setVolume(0f, 0f); onSound("lost") } }) {
            p.setVolume(1f, 1f)
        } else {
            p.setVolume(0f, 0f)
            onSound("nofocus")
        }
    }

    /** Moves the video to [ms] (also before it is prepared); [positionMs] reports null until it got there. */
    fun seekTo(ms: Long) {
        val p = player ?: return
        if (!ready) { pendingSeek = ms; return }
        // A tap on the bar asks for the same place twice (finger down, finger up); the running seek covers both.
        if (seeking) { pendingSeek = if (ms == seekTarget) -1 else ms; return }
        seeking = true
        seekTarget = ms
        p.seekTo(ms.coerceIn(0, maxOf(0, durationMs - 1)), MediaPlayer.SEEK_CLOSEST)
    }

    /** Where the video is in ms, or null while none is prepared or a seek runs. */
    fun positionMs(): Long? = player?.takeIf { ready && !seeking && pendingSeek < 0 }?.currentPosition?.toLong()

    /** Stops and releases the current video and gives up audio focus. Safe to call any time. */
    fun stop() {
        generation++
        ready = false
        begun = false
        paused = false
        hasSound = false
        seeking = false
        seekTarget = -1
        pendingSeek = -1
        durationMs = 0
        surface = null
        onSound = {}
        player?.let { p ->
            p.setOnPreparedListener(null); p.setOnVideoSizeChangedListener(null); p.setOnInfoListener(null)
            p.setOnSeekCompleteListener(null); p.setOnErrorListener(null)
            runCatching { p.stop() }
            p.release()
        }
        player = null
        focus.drop()
    }
}
