package work.probable.nachschub

import java.io.File

/** Totals for one file, folded from the event log; only for the on-screen counters. */
data class ItemStats(
    val views: Int = 0,
    val viewMs: Long = 0,
    /** Current vote: 1, 0 or -1 (the last vote, like or unlike row of the file). */
    val vote: Int = 0,
    /** Time of the last vote, like or unlike row; 0 when there is none. */
    val lastVote: Long = 0,
    val comments: Int = 0,
    val lastSeen: Long = 0,
    /** Number of `answer` rows (cards only). */
    val answers: Int = 0,
    /** True once any `answer` row of the card had correct=1; never goes back. */
    val solved: Boolean = false,
)

/** One time an item was on screen. The row is the training example; see docs/event-log.md. */
data class Impression(
    val id: String,
    val session: String,
    val pos: Int,
    val key: String,
    val itemId: String,
    val fingerprint: String,
    val start: Long,
    val dwellMs: Long,
    val exit: String,
    val policy: String,
    val rank: Int,
    val prob: Double,
)

/**
 * Append-only event log (tab-separated, first line "#gifscroll-events v2"):
 *   session  <session id>  <start epoch ms>  <utc offset min>  <app version>
 *   imp      <impression id>  <session id>  <pos>  <start epoch ms>  <dwell ms>  <exit>  <policy>  <rank>  <prob>  <fingerprint>  <item id>  <key>
 *   vote     <epoch ms>  <impression id>  <value: 1, 0 or -1>  <key>
 *   like     <epoch ms>  <impression id>  <key>        (legacy, before 0.11: counts as vote 1)
 *   unlike   <epoch ms>  <impression id>  <key>        (legacy: counts as vote 0)
 *   snd      <epoch ms>  <impression id>  <on|muted|error|nofocus|lost>  <sound fingerprint>  <key>
 *   pause    <start epoch ms>  <impression id>  <held ms>  <position ms>  <length ms>  <hold|tap>  <key>
 *   seek     <epoch ms>  <impression id>  <from ms>  <to ms>  <length ms>  <key>
 *   video    <epoch ms>  <impression id>  <error>  <key>
 *   comment  <epoch ms>  <impression id>  <open ms>  <text>  <key>
 *   answer   <epoch ms>  <impression id>  <card id>  <value JSON>  <correct 0/1>  <first 0/1>  <tries>  <key>
 * imp policy is "shuffle:v2:<seed>" (weighted shuffle, prob = w / sum of the weights from this rank on) or
 * "newest" (prob 1); with a scores.jsonl in the folder it is "shuffle:v3:<seed>:<scores ver>" (prob from the
 * score-weighted weights). From 0.8 shuffle is always "shuffle:v4:<seed>" (":<scores ver>" with a score file):
 * unseen items first, seen ones weighted down by recency, prob taken within the item's tier. From 0.10.2 "shuffle:v5:<seed>" (v4, then cards spaced out, see FeedOrder.spaceCards). From 0.11.0 "shuffle:v6:<seed>" (v5 with downvoted items at weight x0.05). From 0.12.0 "shuffle:v7:<seed>" (v6 with solved cards in a last tier). The current vote of a key is the last of its vote/like/unlike rows. Logs before 0.6 say "shuffle:<seed>" with prob 1/N, exact only at rank 0.
 * The key (path relative to the picked folder) is always the last field. Readers skip row types they
 * do not know, so new types need no new header.
 */
class StatsLog(private val file: File) {
    private val stats = HashMap<String, ItemStats>()
    /** Card ids that have an `answer` row, so `first` is 1 only for the first answer to a card in this log. */
    private val answered = HashSet<String>()

    /** False while this log holds nothing but the header and `session` rows (a fresh install). Declared before init, which sets it. */
    @get:Synchronized var hasData = false
        private set

    init {
        if (file.exists()) file.forEachLine { apply(it) } else file.writeText("$HEADER\n")
    }

    @Synchronized fun get(key: String): ItemStats = stats[clean(key)] ?: ItemStats()

    @Synchronized fun all(): Map<String, ItemStats> = HashMap(stats)

    @Synchronized fun recordSession(id: String, start: Long, utcOffsetMin: Int, appVersion: String) =
        append("session\t$id\t$start\t$utcOffsetMin\t${clean(appVersion)}")

    @Synchronized fun recordImpression(i: Impression) = append(listOf("imp", i.id, i.session, i.pos, i.start, i.dwellMs,
        i.exit, clean(i.policy), i.rank, "%.6g".format(java.util.Locale.ROOT, i.prob), clean(i.fingerprint),
        clean(i.itemId), clean(i.key)).joinToString("\t"))

    /** The vote of the file is now [value] (1, 0 or -1); 0 takes a vote back. */
    @Synchronized fun recordVote(key: String, impression: String, value: Int, at: Long) {
        require(value in -1..1) { "vote must be -1, 0 or 1" }
        append("vote\t$at\t${clean(impression)}\t$value\t${clean(key)}")
    }

    /** Sound state of an item with a sidecar: at impression start, on each mute toggle, and on failure. */
    @Synchronized fun recordSound(key: String, impression: String, at: Long, soundState: String, fingerprint: String) =
        append("snd\t$at\t${clean(impression)}\t${clean(soundState)}\t${clean(fingerprint)}\t${clean(key)}")

    /**
     * The item stood still for [heldMs], starting at [positionMs] on its time line of [lengthMs]; [via] is
     * "hold" (finger kept down) or "tap" (tapped to pause, tapped or swiped to go on).
     */
    @Synchronized fun recordPause(key: String, impression: String, start: Long, heldMs: Long, positionMs: Long,
                                  lengthMs: Long, via: String = "hold") =
        append("pause\t$start\t${clean(impression)}\t$heldMs\t$positionMs\t$lengthMs\t${clean(via)}\t${clean(key)}")

    /** The user moved the progress bar from [fromMs] to [toMs] on the item's time line of [lengthMs]. */
    @Synchronized fun recordSeek(key: String, impression: String, at: Long, fromMs: Long, toMs: Long, lengthMs: Long) =
        append("seek\t$at\t${clean(impression)}\t$fromMs\t$toMs\t$lengthMs\t${clean(key)}")

    /** A video item could not be played ([videoState] "error"). */
    @Synchronized fun recordVideo(key: String, impression: String, at: Long, videoState: String) =
        append("video\t$at\t${clean(impression)}\t${clean(videoState)}\t${clean(key)}")

    /**
     * A comment typed on the item: [openMs] is how long the box was open. The text loses tabs and line breaks
     * (they become spaces), is trimmed and cut to [MAX_COMMENT] chars; an empty text writes nothing.
     * Returns whether a row was written.
     */
    @Synchronized fun recordComment(key: String, impression: String, at: Long, openMs: Long, text: String): Boolean {
        val t = text.map { if (it == '\t' || it == '\n' || it == '\r') ' ' else it }.joinToString("")
            .trim().take(MAX_COMMENT).trim()
        if (t.isEmpty()) return false
        append("comment\t$at\t${clean(impression)}\t$openMs\t$t\t${clean(key)}")
        return true
    }

    /**
     * The answer to a card: [valueJson] is the answer as JSON (text, number or list of texts), [tries] is set for word
     * cards. `first` is 1 when this log has no earlier answer to [cardId]. Returns whether it was the first.
     */
    @Synchronized fun recordAnswer(key: String, impression: String, at: Long, cardId: String, valueJson: String,
                                   correct: Boolean, tries: Int?): Boolean {
        val first = clean(cardId) !in answered
        append(listOf("answer", at, clean(impression), clean(cardId), clean(valueJson), if (correct) 1 else 0,
            if (first) 1 else 0, tries?.toString() ?: "", clean(key)).joinToString("\t"))
        return first
    }

    @Synchronized fun rawLog(): String = if (file.exists()) file.readText() else ""

    @Synchronized fun csv(): String = buildString {
        append("file,views,view_seconds,vote,last_vote,last_seen\n")
        stats.entries.sortedByDescending { it.value.viewMs }.forEach { (k, s) ->
            append("\"${k.replace("\"", "\"\"")}\",${s.views},${"%.1f".format(java.util.Locale.ROOT, s.viewMs / 1000.0)},")
            append("${s.vote},${s.lastVote.takeIf { it > 0 } ?: ""},${s.lastSeen}\n")
        }
    }

    private fun append(line: String) {
        file.appendText(line + "\n")
        apply(line)
    }

    /**
     * A fresh install takes over the log an earlier install exported into the folder ([old], the text of
     * gifscroll-events.tsv): the old rows come first, this install's own rows follow. Does nothing and returns false
     * when this log already has data or [old] is not an event log. Without this, the first export of a new install
     * would replace the folder's history with an almost empty file.
     */
    @Synchronized fun adoptIfFresh(old: String): Boolean {
        if (hasData || !old.startsWith(HEADER)) return false
        val own = if (file.exists()) file.readLines().drop(1) else emptyList()
        val tmp = File(file.path + ".adopt")
        tmp.writeText(old.trimEnd('\n') + "\n" + own.joinToString("") { it + "\n" })
        if (!tmp.renameTo(file)) { tmp.delete(); return false }
        stats.clear(); answered.clear()
        file.forEachLine { apply(it) }
        return true
    }

    // A crash or power loss can leave NUL bytes in front of the next row written; skip them.
    private fun apply(line: String) {
        val p = line.trimStart('\u0000').split('\t')
        val key = p.last()
        if (p[0] != "session" && p.size > 1) hasData = true
        when (p[0]) {
            "imp" -> {
                if (p.size != 13) return
                val start = p[4].toLongOrNull() ?: return
                val dwell = p[5].toLongOrNull() ?: return
                val s = stats[key] ?: ItemStats()
                stats[key] = s.copy(views = s.views + 1, viewMs = s.viewMs + dwell, lastSeen = maxOf(s.lastSeen, start + dwell))
            }
            "comment" -> {
                if (p.size != 6 || p[1].toLongOrNull() == null) return
                val s = stats[key] ?: ItemStats()
                stats[key] = s.copy(comments = s.comments + 1)
            }
            "answer" -> {
                if (p.size != 9 || p[1].toLongOrNull() == null || p[3].isEmpty()) return
                answered.add(p[3])
                val s = stats[key] ?: ItemStats()
                stats[key] = s.copy(answers = s.answers + 1, solved = s.solved || p[5] == "1")
            }
            "vote", "like", "unlike" -> {
                val value = when (p[0]) {
                    "vote" -> { if (p.size != 5) return; p[3].toIntOrNull()?.takeIf { it in -1..1 } ?: return }
                    "like" -> { if (p.size != 4) return; 1 }
                    else -> { if (p.size != 4) return; 0 }
                }
                val at = p[1].toLongOrNull() ?: return
                val s = stats[key] ?: ItemStats()
                stats[key] = s.copy(vote = value, lastVote = at)
            }
        }
    }

    private fun clean(s: String) = cleanKey(s)

    companion object {
        /** The key as stored: tabs and newlines turned into spaces. */
        fun cleanKey(s: String) = s.replace('\t', ' ').replace('\n', ' ')

        const val HEADER = "#gifscroll-events v2"
        const val MAX_COMMENT = 2000
    }
}
