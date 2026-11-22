package work.probable.nachschub

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import androidx.core.content.ContextCompat

/**
 * Plays the sound sidecar of the item on screen, one at a time, from the main thread.
 *
 * Each [play] gets a new generation; callbacks of an older player (a late prepare after a fast swipe)
 * are dropped. Audio focus is held only while a sound plays: other apps duck their music meanwhile.
 * [setPaused] and [seekTo] serve the hold-to-pause gesture and the progress bar; [positionMs] is the
 * clock the GIF follows.
 */
class SoundPlayer(context: Context) {
    private val app = context.applicationContext
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    private val focus = SoundFocus(app, attributes)
    private var player: MediaPlayer? = null
    private var generation = 0
    private var onStart: () -> Unit = {}
    private var ready = false // prepared and long enough
    private var begun = false // started at least once
    private var paused = false
    private var seeking = false
    private var pendingSeek = -1L // a seek asked for before the sound was prepared

    /** Length of the current sound in ms, 0 until it is prepared. */
    var durationMs = 0L
        private set

    /**
     * Starts [uri] and loops it. [onStart] runs when the sound starts from 0, the first time and at every
     * loop, so the caller can restart the GIF in step. [onFail] gets "error", "nofocus" (focus refused)
     * or "lost" (a call or another player took the focus away, or headphones were unplugged).
     */
    fun play(uri: Uri, onStart: () -> Unit, onFail: (String) -> Unit) {
        stop()
        val gen = generation
        val p = MediaPlayer()
        player = p
        this.onStart = onStart
        p.setAudioAttributes(attributes)
        p.setOnPreparedListener {
            if (gen != generation) return@setOnPreparedListener
            // A stub of a few ms would restart the GIF in a tight loop.
            if (it.duration < MIN_SOUND_MS) { stop(); onFail("error"); return@setOnPreparedListener }
            if (!focus.take { if (gen == generation) { stop(); onFail("lost") } }) {
                stop(); onFail("nofocus"); return@setOnPreparedListener
            }
            durationMs = it.duration.toLong()
            ready = true
            if (pendingSeek >= 0) seekTo(pendingSeek)
            // A hold that began while the sound was still loading keeps it waiting.
            if (!paused) begin(it)
        }
        // Manual loop instead of isLooping: the completion is the moment to restart the GIF.
        p.setOnCompletionListener {
            if (gen != generation) return@setOnCompletionListener
            it.seekTo(0)
            // A hold that came in just before the completion: wait at 0; setPaused(false) starts from there.
            if (paused) { begun = false; return@setOnCompletionListener }
            it.start()
            onStart()
        }
        p.setOnSeekCompleteListener { if (gen == generation) seeking = false }
        p.setOnErrorListener { _, _, _ ->
            if (gen == generation) { stop(); onFail("error") }
            true
        }
        try {
            p.setDataSource(app, uri)
            p.prepareAsync()
        } catch (e: Exception) { // IOException, SecurityException, IllegalStateException
            stop()
            onFail("error")
        }
    }

    private fun begin(p: MediaPlayer) {
        p.start()
        begun = true
        onStart()
    }

    /** Holds the sound where it is, or lets it go on. The state also applies to a sound that is still loading. */
    fun setPaused(pause: Boolean) {
        if (paused == pause) return
        paused = pause
        val p = player ?: return
        if (!ready) return
        if (pause) p.pause() else if (begun) p.start() else begin(p)
    }

    /** Moves the sound to [ms] (also before it is prepared); [positionMs] reports null until the player got there. */
    fun seekTo(ms: Long) {
        val p = player ?: return
        if (!ready) { pendingSeek = ms; return }
        pendingSeek = -1
        seeking = true
        p.seekTo(ms.coerceIn(0, durationMs - 1), MediaPlayer.SEEK_CLOSEST)
    }

    /** Where the sound is in ms, or null while none plays, it waits for its first start, or a seek runs. */
    fun positionMs(): Long? = player?.takeIf { begun && !seeking }?.currentPosition?.toLong()

    /** Stops and releases the current sound and gives up audio focus. Safe to call any time. */
    fun stop() {
        generation++
        ready = false
        begun = false
        paused = false
        seeking = false
        pendingSeek = -1
        durationMs = 0
        onStart = {}
        player?.let { p ->
            p.setOnPreparedListener(null); p.setOnCompletionListener(null); p.setOnErrorListener(null)
            p.setOnSeekCompleteListener(null)
            runCatching { p.stop() }
            p.release()
        }
        player = null
        focus.drop()
    }

    private companion object {
        const val MIN_SOUND_MS = 100
    }
}

/**
 * Audio focus for one sound at a time, held from [take] to [drop]; other apps duck their music meanwhile.
 * Also watches for unplugged headphones, which would move the sound to the speaker.
 */
class SoundFocus(context: Context, private val attributes: AudioAttributes) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private var request: AudioFocusRequest? = null
    private var noisy: BroadcastReceiver? = null
    private var holder: Any? = null // the current take; callbacks of an earlier one are dropped

    /**
     * Asks for the focus; false when it is refused (e.g. during a call). [onLost] runs once, on the main
     * thread, when a call or another player takes it away or the headphones are unplugged; the focus is
     * given up by then.
     */
    fun take(onLost: () -> Unit): Boolean {
        drop()
        val me = Any()
        fun lose() { if (holder === me) { drop(); onLost() } }
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) lose()
            }
            .build()
        if (audio.requestAudioFocus(req) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        holder = me
        request = req
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = lose()
        }
        ContextCompat.registerReceiver(app, r, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        noisy = r
        return true
    }

    /** Gives the focus back; safe to call any time. */
    fun drop() {
        holder = null
        request?.let { audio.abandonAudioFocusRequest(it) }
        request = null
        noisy?.let { app.unregisterReceiver(it) }
        noisy = null
    }
}
