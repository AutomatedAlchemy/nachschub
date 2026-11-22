package work.probable.nachschub

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.view.Surface
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.ImageDecoderDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TimeZone
import kotlin.random.Random

class App : Application(), ImageLoaderFactory {
    lateinit var state: AppState

    override fun onCreate() {
        super.onCreate()
        state = AppState(this)
    }

    // ImageDecoder plays GIF, animated WebP and HEIF.
    override fun newImageLoader() = ImageLoader.Builder(this)
        .components { add(ImageDecoderDecoder.Factory()) }
        .build()
}

/** App-wide state; lives in the Application so it survives activity recreation. */
class AppState(context: Context) {
    private val prefs = context.getSharedPreferences("nachschub", Context.MODE_PRIVATE)
    /** Unsent comment texts by item key; kept until sent, across closes and restarts. */
    private val drafts = context.getSharedPreferences("comment-drafts", Context.MODE_PRIVATE)
    /** Half-played card state by item key (the kit's state JSON); removed once the card is answered. */
    private val cardStates = context.getSharedPreferences("card-state", Context.MODE_PRIVATE)
    val log = StatsLog(File(context.filesDir, "events-v2.tsv"))
    private val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
    private val appVersion = packageInfo.versionName ?: "?"

    /** Bumped on every log write so composables reading stats recompose. */
    private var version by mutableIntStateOf(0)

    var tree by mutableStateOf(prefs.getString("tree", null)?.let(Uri::parse))
        private set
    var items by mutableStateOf<List<MediaItem>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var shuffle by mutableStateOf(prefs.getBoolean("shuffle", true))
        private set
    /** Sound off for all items; kept across restarts. */
    var muted by mutableStateOf(prefs.getBoolean("muted", false))
        private set
    private val sound = SoundPlayer(context)
    /** Key of the item whose sound plays, and a counter bumped each time that sound starts from 0. */
    var soundKey by mutableStateOf<String?>(null)
        private set
    var soundStarts by mutableIntStateOf(0)
        private set
    private val video = VideoPlayer(context)
    /** Key of the item whose video is prepared; from then on the video is its page's clock. */
    var videoKey by mutableStateOf<String?>(null)
        private set
    /** Whether that video has a sound track, so the speaker icon shows. */
    var videoHasSound by mutableStateOf(false)
        private set
    /** Its first frame is on screen; until then the page shows the poster frame. */
    var videoShowing by mutableStateOf(false)
        private set
    /** Width / height of that video as the player shows it, 0 until known. */
    var videoAspect by mutableFloatStateOf(0f)
        private set
    /** The surfaces of the video pages that are laid out, by key; the one of the item on screen gets the picture. */
    private val surfaces = HashMap<String, Surface>()
    /** Key of the item of the open impression. Its page plays; the others show their first frame. */
    var currentKey by mutableStateOf<String?>(null)
        private set
    private var held by mutableStateOf(false)
    private var scrubbing by mutableStateOf(false)
    /** True while the user holds the item or drags its progress bar: GIF and sound stand still. */
    val paused get() = held || scrubbing
    private var seed by mutableIntStateOf(Random.nextInt())
    /** The learned scores from the folder's scores.jsonl, or null (then the order is the plain v2 shuffle). */
    private var scores by mutableStateOf<FeedOrder.Scores?>(null)
    /** The same scores for the menu's "Feed model" page. */
    val feedScores: FeedOrder.Scores? get() = scores

    /** Snapshot of the log's lastSeen per stats key, taken when an order is built; never live, so logging does not reorder. */
    private var seenAt by mutableStateOf<Map<String, Long>>(emptyMap())

    /** Stats keys whose current vote is -1, taken with [seenAt]; policy v6 gives them a low weight. */
    private var downvotedAt by mutableStateOf<Set<String>>(emptySet())

    /**
     * Stats keys of cards with a right answer, taken with [seenAt] (policy v7: they go in a last tier). Source: the
     * log's `answer` rows (correct=1), not the card-state pref, because the log is append-only and exported, while
     * the pref is cleared for failed cards and says nothing about right or wrong. A card solved during the session
     * stays in place until the next snapshot.
     */
    private var solvedAt by mutableStateOf<Set<String>>(emptySet())

    /** Bumped when a snapshot cleared card states, so the card pages that are composed load their new (empty) state. */
    var cardResets by mutableIntStateOf(0)
        private set

    /**
     * Takes the snapshots a new order is built from. Also clears the stored state of every card that was answered
     * wrong and never solved (policy v7), so it shows empty and can be answered again the next time it comes up.
     */
    private fun snapshot() {
        val stats = log.all()
        val reset = FeedOrder.keysToReset(stats) { CardBridge.isAnswered(cardStates.getString(it, null)) }
        if (reset.isNotEmpty()) {
            cardStates.edit().apply { reset.forEach { remove(it) } }.apply()
            cardResets++
        }
        seenAt = stats.mapValues { it.value.lastSeen }
        downvotedAt = stats.filterValues { it.vote < 0 }.keys
        solvedAt = FeedOrder.solvedKeys(stats)
    }

    /** Feed order: shuffled (new order per scan or toggle) or newest first. */
    private val plan: FeedOrder.Ranked<MediaItem> by derivedStateOf {
        // "now" is read once per build: expiry and the age boost stay fixed until the next scan or toggle (MainActivity rescans after 30 min away).
        val now = System.currentTimeMillis()
        val ranked = if (shuffle) FeedOrder.shuffle(items, seed, now, { it.publishedAt }, { it.expiresAt }, scores, { it.itemId },
            { seenAt[StatsLog.cleanKey(it.key)] }, { StatsLog.cleanKey(it.key) in downvotedAt },
            { StatsLog.cleanKey(it.key) in solvedAt })
        else FeedOrder.newest(items, now, { it.modified }, { it.expiresAt }, { StatsLog.cleanKey(it.key) in solvedAt })
        // 0.10.2: never a run of quiz/word cards (0.10.0 showed ~10 in a row, all new and unseen).
        // 0.12.0: solved cards stay in the last tier.
        FeedOrder.spaceCards(ranked, { it.card != null }, last = { StatsLog.cleanKey(it.key) in solvedAt })
    }
    val ordered: List<MediaItem> get() = plan.items

    fun chooseTree(uri: Uri) {
        prefs.edit().putString("tree", uri.toString()).apply()
        tree = uri
    }

    fun toggleShuffle() {
        snapshot() // both ways: newest first also puts solved cards last
        if (shuffle) shuffle = false else { shuffle = true; seed = Random.nextInt() }
        prefs.edit().putBoolean("shuffle", shuffle).apply()
    }

    suspend fun rescan(context: Context) {
        val t = tree ?: return
        loading = true
        try {
            val (found, learned) = withContext(Dispatchers.IO) {
                if (!log.hasData) MediaRepo.readEvents(context, t)?.let { log.adoptIfFresh(it) }
                MediaRepo.scan(context, t) to MediaRepo.readScores(context, t)
            }
            scores = learned
            items = found
            snapshot()
            seed = Random.nextInt()
            checkUpdate(context) // after the feed is up, so the extra folder reads never delay it
        } catch (e: SecurityException) {
            // Folder permission was revoked; ask for the folder again.
            prefs.edit().remove("tree").apply()
            tree = null
        } finally {
            loading = false
        }
    }

    // --- Menu (docs/app.md "Menu") ---

    /** Library filter and sort, kept across restarts. */
    var libFilter by mutableStateOf(enumPref(LibFilter.entries, "lib_filter", LibFilter.All))
        private set
    var libSort by mutableStateOf(enumPref(LibSort.entries, "lib_sort", LibSort.WatchTime))
        private set
    var libAscending by mutableStateOf(prefs.getBoolean("lib_asc", false))
        private set

    private fun <E : Enum<E>> enumPref(all: List<E>, key: String, default: E): E =
        all.firstOrNull { it.name == prefs.getString(key, null) } ?: default

    fun setLibrary(filter: LibFilter = libFilter, sort: LibSort = libSort, ascending: Boolean = libAscending) {
        libFilter = filter; libSort = sort; libAscending = ascending
        prefs.edit().putString("lib_filter", filter.name).putString("lib_sort", sort.name).putBoolean("lib_asc", ascending).apply()
    }

    /** Time of the last export of the log into the folder (epoch ms), 0 when none yet. */
    var lastExport by mutableStateOf(prefs.getLong("last_export", 0L))
        private set

    fun markExported() {
        lastExport = System.currentTimeMillis()
        prefs.edit().putLong("last_export", lastExport).apply()
    }

    val versionName: String get() = appVersion

    /** Key the feed should move to when it is shown again; the feed clears it ([clearJump]) once it has moved. */
    var jumpTo by mutableStateOf<String?>(null)
        private set

    /** Index of [key] in the current feed order, or -1. */
    fun feedIndexOf(key: String): Int = ordered.indexOfFirst { it.key == key }

    /** True from a jump request until the impression it starts begins: that impression is logged with policy "jump". */
    private var jumpPending = false

    /** [key] is the stored (cleaned) form or the raw key. Returns false when the item is not in the feed order. */
    fun requestJump(key: String): Boolean {
        val raw = ordered.firstOrNull { it.key == key || StatsLog.cleanKey(it.key) == key }?.key ?: return false
        jumpTo = raw
        return true
    }
    fun clearJump() { jumpTo = null }
    /** The feed has moved to the jumped-to item: its next impression is marked as chosen by hand. */
    fun markJumped() { jumpPending = true }

    /** Sets the vote from the menu: logged like a vote in the feed, but the feed does not swipe on after a downvote. */
    fun setVoteFromMenu(key: String, value: Int) {
        if (log.get(key).vote == value) return
        log.recordVote(key, impressionOf(key), value, System.currentTimeMillis())
        version++
    }

    /** The raw event log text, for the item detail page. Blocks; call off the main thread. */
    fun rawLog(): String = log.rawLog()

    // --- Updates (see docs/app.md "Updates") ---

    /** A newer build than this one in the folder's app/ subfolder, or null. */
    var update by mutableStateOf<MediaRepo.Update?>(null)
        private set
    /** Version code whose banner was closed; it shows again after the next app start. */
    var dismissedUpdate by mutableStateOf(0L)
        private set

    /** Looks for a newer build in the folder; on every scan and every return to the app. */
    suspend fun checkUpdate(context: Context) {
        val t = tree ?: return
        val found = runCatching { withContext(Dispatchers.IO) { MediaRepo.readUpdate(context, t) } }.getOrNull()
        update = found?.takeIf { it.versionCode > packageInfo.longVersionCode }
    }

    fun dismissUpdate() { update?.let { dismissedUpdate = it.versionCode } }

    fun stats(key: String): ItemStats { version; return log.get(key) }
    fun allStats(): Map<String, ItemStats> { version; return log.all() }

    // --- Impression logging (training data, see docs/event-log.md) ---

    private class Open(val id: String, val session: String, val pos: Int, val item: MediaItem, val start: Long,
                       val t0: Long, val policy: String, val rank: Int, val prob: Double)

    private var open: Open? = null
    private var session: String? = null
    private var pos = 0
    private var lastActive = 0L

    /** An item has settled on screen at [rank] of the current feed order. */
    fun beginImpression(item: MediaItem, rank: Int) {
        val now = System.currentTimeMillis()
        val sid = session.takeIf { now - lastActive < SESSION_GAP_MS } ?: newSession(now)
        pos++
        lastActive = now
        // An item opened by hand from the menu was not sampled at this rank: policy "jump", prob 1 (docs/event-log.md).
        val jumped = jumpPending
        jumpPending = false
        open = Open("$sid.$pos", sid, pos, item, now, SystemClock.elapsedRealtime(),
            if (jumped) "jump" else policyName(), rank, if (jumped) 1.0 else probOf(item, rank))
        currentKey = item.key
        held = false
        scrubbing = false
        if (item.video) startVideo()
        else if (item.audio != null) {
            logSound(if (muted) "muted" else "on")
            if (!muted) startSound()
        }
    }

    private fun policyName() = when {
        !shuffle -> "newest"
        else -> scores?.let { "shuffle:v7:$seed:${it.ver}" } ?: "shuffle:v7:$seed"
    }

    /** Logged chance of [item] at [rank], fixed when the order was built; 1/N if the order changed meanwhile. */
    private fun probOf(item: MediaItem, rank: Int): Double {
        val p = plan
        return if (p.items.getOrNull(rank)?.key == item.key) p.probs[rank]
        else if (shuffle) 1.0 / p.items.size.coerceAtLeast(1) else 1.0
    }

    /** The item left the screen; [exit] is next (logged as downvote after a downvote of the item), back, background, stats or reorder. */
    fun endImpression(exit: String) {
        closeComment() // the draft is kept, the pause it made is logged
        stopSound()
        stopVideo()
        scrubbing = false
        if (held) release() // still logged with this impression
        currentKey = null
        val o = open ?: return
        open = null
        val dwell = SystemClock.elapsedRealtime() - o.t0
        // A swipe to the next page right after a downvote of this item is exit "downvote": the dwell was cut by the swipe.
        val exitName = exitFor(exit, downvoteKey, o.item.key)
        downvoteKey = null
        log.recordImpression(Impression(o.id, o.session, o.pos, o.item.key, o.item.itemId, o.item.fingerprint,
            o.start, dwell, exitName, o.policy, o.rank, o.prob))
        lastActive = o.start + dwell
        version++
    }

    private fun newSession(now: Long): String {
        val id = java.lang.Long.toString(now, 36) + Random.nextInt(36 * 36 * 36).toString(36).padStart(3, '0')
        session = id
        pos = 0
        log.recordSession(id, now, TimeZone.getDefault().getOffset(now) / 60000, appVersion)
        return id
    }

    private fun impressionOf(key: String) = open?.takeIf { it.item.key == key }?.id ?: ""

    // --- Sound (see docs/app.md "Sound") ---

    fun toggleMute() {
        muted = !muted
        prefs.edit().putBoolean("muted", muted).apply()
        val o = open ?: return
        if (o.item.video) {
            if (videoHasSound) logSound(if (muted) "muted" else "on")
            video.setMuted(muted)
            return
        }
        if (o.item.audio == null) return
        logSound(if (muted) "muted" else "on")
        if (muted) stopSound() else startSound()
    }

    private fun startSound() {
        val o = open ?: return
        val uri = o.item.audio ?: return
        sound.play(uri,
            onStart = { soundKey = o.item.key; soundStarts++ },
            onFail = { reason -> if (open === o) logSound(reason); soundKey = null })
        if (paused) sound.setPaused(true)
    }

    private fun stopSound() {
        sound.stop()
        soundKey = null
    }

    private fun logSound(soundState: String) {
        val o = open ?: return
        log.recordSound(o.item.key, o.id, System.currentTimeMillis(), soundState,
            if (o.item.video) o.item.fingerprint else o.item.audioFingerprint)
    }

    // --- Video (see docs/app.md "Video") ---

    private fun startVideo() {
        val o = open ?: return
        video.play(o.item.uri, surfaces[o.item.key], muted,
            onReady = { hasSound ->
                videoKey = o.item.key
                videoHasSound = hasSound
                if (hasSound) logSound(if (muted) "muted" else "on")
            },
            onSize = { w, h -> videoAspect = w.toFloat() / h },
            onShowing = { videoShowing = true },
            onSound = { reason -> logSound(reason) },
            onFail = {
                log.recordVideo(o.item.key, o.id, System.currentTimeMillis(), "error")
                videoKey = null
                videoHasSound = false
                videoShowing = false
                videoAspect = 0f
            })
    }

    private fun stopVideo() {
        video.stop()
        videoKey = null
        videoHasSound = false
        videoShowing = false
        videoAspect = 0f
    }

    /** The video page of [key] got a surface to draw into, or lost it (null) and is about to release it. */
    fun setVideoSurface(key: String, surface: Surface?) {
        if (surface != null) surfaces[key] = surface else surfaces.remove(key)
        val o = open ?: return
        if (o.item.video && o.item.key == key) video.setSurface(surface)
    }

    /** Key of the item whose sound or video is the clock of its page. */
    val clockKey get() = soundKey ?: videoKey

    /**
     * Position of [key]'s sound or video in ms while it is the clock of the page; null when it is not (yet),
     * the bar is being dragged or a seek runs.
     */
    fun positionMs(key: String): Long? = when {
        scrubbing -> null
        soundKey == key -> sound.positionMs()
        videoKey == key -> video.positionMs()
        else -> null
    }

    /** Length of [key]'s sound or video in ms while it is the clock, else 0. */
    fun lengthMs(key: String): Long = when (key) {
        soundKey -> sound.durationMs
        videoKey -> video.durationMs
        else -> 0
    }

    // --- Pause and seek (see docs/app.md "Pause and progress bar") ---

    private var holdStart = 0L
    private var holdEpoch = 0L
    private var holdAt = 0L
    private var holdLength = 0L
    private var pauseVia = "hold"
    private var seekFrom = 0L

    /** True while a tap has paused the item; the page shows a play sign. */
    val tapPaused get() = held && pauseVia == "tap"

    /**
     * The user holds the item down ([via] "hold") or tapped it ("tap"), at [atMs] on its time line of
     * [lengthMs]: everything stands still until [release].
     */
    fun hold(atMs: Long, lengthMs: Long, via: String = "hold") {
        if (open == null || held) return
        pauseVia = via
        held = true
        holdStart = SystemClock.elapsedRealtime()
        holdEpoch = System.currentTimeMillis()
        holdAt = atMs
        holdLength = lengthMs
        sound.setPaused(true)
        video.setPaused(true)
    }

    /** Tap on the item: pauses it, or plays on when a tap paused it. */
    fun tapPause(atMs: Long, lengthMs: Long) {
        if (!held) hold(atMs, lengthMs, "tap") else if (pauseVia == "tap") release()
    }

    /** The finger came off, the touch was cancelled or a second tap came: play on and log the pause. */
    fun release() {
        if (!held) return
        held = false
        sound.setPaused(paused)
        video.setPaused(paused)
        val o = open ?: return
        log.recordPause(o.item.key, o.id, holdEpoch, SystemClock.elapsedRealtime() - holdStart, holdAt, holdLength, pauseVia)
    }

    /** The progress bar was touched at [fromMs]; playback stands still until [endSeek]. */
    fun beginSeek(fromMs: Long) {
        if (open == null || scrubbing) return
        scrubbing = true
        seekFrom = fromMs
        sound.setPaused(true)
        video.setPaused(true)
    }

    /** The finger is at [ms] on the bar: a video shows that frame meanwhile (a GIF page does this itself). */
    fun scrubTo(ms: Long) {
        if (scrubbing && open?.item?.video == true) video.seekTo(ms)
    }

    /**
     * The finger left the bar at [toMs] on a time line of [lengthMs]: the sound moves there, then playback
     * goes on. Before the sound has started the time line is the GIF loop, and a sound made of whole loops
     * is at the same point there.
     */
    fun endSeek(toMs: Long, lengthMs: Long) {
        if (!scrubbing) return
        scrubbing = false
        val o = open ?: return
        if (o.item.audio != null) sound.seekTo(toMs)
        if (o.item.video) video.seekTo(toMs)
        sound.setPaused(paused)
        video.setPaused(paused)
        log.recordSeek(o.item.key, o.id, System.currentTimeMillis(), seekFrom, toMs, lengthMs)
    }

    // --- Comments (see docs/event-log.md, `comment` rows) ---

    /** True while the comment box is open; the feed does not scroll then. */
    var commenting by mutableStateOf(false)
        private set
    private var commentStart = 0L
    private var commentHolds = false
    private var commentKey: String? = null

    /**
     * Opens the comment box for the item [key] when it is the one on screen. When the item can pause ([canPause], at [atMs] on its time
     * line of [lengthMs]) it stands still until [closeComment].
     */
    fun openComment(key: String, atMs: Long, lengthMs: Long, canPause: Boolean) {
        if (open?.item?.key != key || commenting) return
        commenting = true
        commentKey = key
        commentStart = SystemClock.elapsedRealtime()
        commentHolds = canPause && !held
        if (commentHolds) hold(atMs, lengthMs, "comment")
    }

    /** Sends [text] as a comment on the item on screen and closes the box; an empty text does nothing. */
    fun sendComment(text: String) {
        val o = open ?: return
        if (!commenting) return
        val now = System.currentTimeMillis()
        if (log.recordComment(o.item.key, o.id, now, SystemClock.elapsedRealtime() - commentStart, text)) {
            drafts.edit().remove(o.item.key).apply()
            version++
            closeComment()
        }
    }

    /** The unsent text for the item the box is open on, or "" (docs/event-log.md, `comment` rows). */
    fun commentDraft(): String = commentKey?.let { drafts.getString(it, null) } ?: ""

    /** Keeps [text] as the draft of the item the box is open on; a blank text removes it. */
    fun saveDraft(text: String) {
        val key = commentKey ?: return
        drafts.edit().apply { if (text.isBlank()) remove(key) else putString(key, text) }.apply()
    }

    /** Closes the box without a comment row and lets the item play on; the draft stays. */
    fun closeComment() {
        if (!commenting) return
        commenting = false
        commentKey = null
        if (commentHolds) { commentHolds = false; release() }
    }

    // --- Quiz cards (see docs/app.md "Quiz cards") ---

    fun cardState(key: String): String? = cardStates.getString(key, null)

    fun saveCardState(key: String, json: String) = cardStates.edit().putString(key, json).apply()

    /** The card of [item] was answered: logs the `answer` row. The card-state pref stays: the kit's answered state
     *  ({v:1, answered:true, ...}) brings the card back with its result and back after a page rebuild or restart. */
    fun recordAnswer(item: MediaItem, cardId: String, valueJson: String, correct: Boolean, tries: Int?) {
        if (cardId.isEmpty()) return
        log.recordAnswer(item.key, impressionOf(item.key), System.currentTimeMillis(), cardId, valueJson, correct, tries)
        version++
    }

    // --- Votes (see docs/event-log.md, `vote` rows) ---

    /** Key of the item whose downvote asked for a swipe to the next page; cleared when its impression ends. */
    private var downvoteKey: String? = null
    /** Bumped on each downvote of the item on screen; the feed swipes on to the next page then. */
    var downvoteSwipe by mutableIntStateOf(0)
        private set

    private fun setVote(key: String, value: Int) {
        if (log.get(key).vote == value) return
        log.recordVote(key, impressionOf(key), value, System.currentTimeMillis())
        version++
        if (value < 0 && open?.item?.key == key) { downvoteKey = key; downvoteSwipe++ }
        else if (downvoteKey == key) downvoteKey = null // the downvote was undone or changed
    }

    /** The feed could not swipe on (last page): forget the request. */
    fun cancelDownvoteSwipe() { downvoteKey = null }

    /** Double-tap: sets the vote to +1 unless it is +1 already. */
    fun upvote(key: String) = setVote(key, 1)

    /** Up arrow: +1, or 0 when the vote is +1 already. */
    fun toggleUp(key: String) = setVote(key, if (log.get(key).vote == 1) 0 else 1)

    /** Down arrow: -1 and the feed swipes on, or 0 when the vote is -1 already. */
    fun toggleDown(key: String) = setVote(key, if (log.get(key).vote == -1) 0 else -1)

    companion object {
        /** A pause longer than this starts a new session. */
        const val SESSION_GAP_MS = 10 * 60 * 1000L
    }
}

/** The exit name to log: "next" right after a downvote of the same item is "downvote", every other exit stays as it is. */
internal fun exitFor(exit: String, downvoteKey: String?, itemKey: String) =
    if (exit == "next" && downvoteKey == itemKey) "downvote" else exit
