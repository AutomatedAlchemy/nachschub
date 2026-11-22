package work.probable.nachschub

/** The Library list of the menu: which items, in which order. Pure Kotlin, so the JVM tests reach it. */
enum class LibFilter(val label: String) { All("All"), Up("Upvoted"), Down("Downvoted"), NotVoted("Not voted") }

enum class LibSort(val label: String) {
    WatchTime("Watch time"), Views("Views"), UpFirst("Upvotes first"), DownFirst("Downvotes first"),
    LastSeen("Last seen"), LastVote("Last vote")
}

/** One item the user has interacted with: seen at least once, voted or commented. */
data class LibRow(
    val key: String,
    val caption: String,
    val views: Int,
    val viewMs: Long,
    val vote: Int,
    val lastVote: Long,
    val lastSeen: Long,
    val comments: Int,
)

object LibraryLogic {
    /** Rows for every key in [stats] that was seen, voted or commented; [caption] gives the text for a key. */
    fun rows(stats: Map<String, ItemStats>, caption: (String) -> String): List<LibRow> =
        stats.mapNotNull { (key, s) ->
            if (s.views <= 0 && s.vote == 0 && s.lastVote <= 0 && s.comments <= 0) null
            else LibRow(key, caption(key), s.views, s.viewMs, s.vote, s.lastVote, s.lastSeen, s.comments)
        }

    fun filter(rows: List<LibRow>, f: LibFilter): List<LibRow> = when (f) {
        LibFilter.All -> rows
        LibFilter.Up -> rows.filter { it.vote > 0 }
        LibFilter.Down -> rows.filter { it.vote < 0 }
        LibFilter.NotVoted -> rows.filter { it.vote == 0 }
    }

    /**
     * Sorted by [sort], largest first unless [ascending], which is the exact reverse. Ties go to the longer
     * watch time, then to the key a to z.
     */
    fun sort(rows: List<LibRow>, sort: LibSort, ascending: Boolean): List<LibRow> {
        fun primary(r: LibRow): Long = when (sort) {
            LibSort.WatchTime -> r.viewMs
            LibSort.Views -> r.views.toLong()
            LibSort.UpFirst -> r.vote.toLong()
            LibSort.DownFirst -> -r.vote.toLong()
            LibSort.LastSeen -> r.lastSeen
            LibSort.LastVote -> r.lastVote
        }
        val byPrimary = compareByDescending<LibRow> { primary(it) }.thenByDescending { it.viewMs }.thenBy { it.key }
        return if (ascending) rows.sortedWith(byPrimary.reversed().thenBy { it.key }) else rows.sortedWith(byPrimary)
    }

    data class Summary(val items: Int, val up: Int, val down: Int, val viewMs: Long)

    fun summary(rows: List<LibRow>) = Summary(rows.size, rows.count { it.vote > 0 }, rows.count { it.vote < 0 }, rows.sumOf { it.viewMs })

    fun view(rows: List<LibRow>, f: LibFilter, s: LibSort, ascending: Boolean) = sort(filter(rows, f), s, ascending)

    private val WORD_WIDGET = Regex("\"widget\"\\s*:\\s*\"word\"")
    private val GAME_WIDGET = Regex("\"widget\"\\s*:\\s*\"game\"")
    private val GAME_ENGINE = Regex("\"engine\"\\s*:\\s*\"([a-z]+)\"")

    /** Label of a card in a small thumbnail: "Word" for a word puzzle, the engine name for a game card, "Quiz" for every other card. */
    fun cardLabel(cardJson: String): String {
        if (WORD_WIDGET.containsMatchIn(cardJson)) return "Word"
        if (GAME_WIDGET.containsMatchIn(cardJson)) {
            when (GAME_ENGINE.find(cardJson)?.groupValues?.get(1)) {
                "match" -> return "Zuordnen"
                "order" -> return "Reihenfolge"
                "sort" -> return "Sortieren"
                "cloze" -> return "Lücken"
            }
        }
        return "Quiz"
    }

    /** File name without folder and extension, "0001_mensa" for "gifs/0001_mensa.gif"; the caption of a file with no manifest text. */
    fun nameOf(key: String): String = key.substringAfterLast('/').substringBeforeLast('.', key.substringAfterLast('/'))
}

/** What the log holds about one item besides the totals, read from the raw log text. */
data class ItemLog(val comments: List<Comment>, val answers: List<Answer>, val votes: List<VoteEvent>) {
    data class Comment(val at: Long, val text: String)
    data class Answer(val at: Long, val cardId: String, val value: String, val correct: Boolean, val first: Boolean)
    data class VoteEvent(val at: Long, val value: Int)

    companion object {
        /** Comment, answer and vote rows for [key] (stored form, see [StatsLog.cleanKey]), oldest first. Broken rows are skipped. */
        fun parse(raw: String, key: String): ItemLog {
            val comments = ArrayList<Comment>()
            val answers = ArrayList<Answer>()
            val votes = ArrayList<VoteEvent>()
            for (line in raw.lineSequence()) {
                if (!line.endsWith(key)) continue
                val p = line.trimStart('\u0000').split('\t')
                if (p.last() != key) continue
                val at = p.getOrNull(1)?.toLongOrNull() ?: continue
                when (p[0]) {
                    "comment" -> if (p.size == 6) comments.add(Comment(at, p[4]))
                    "answer" -> if (p.size == 9) answers.add(Answer(at, p[3], p[4], p[5] == "1", p[6] == "1"))
                    "vote" -> if (p.size == 5) p[3].toIntOrNull()?.takeIf { it in -1..1 }?.let { votes.add(VoteEvent(at, it)) }
                    "like" -> if (p.size == 4) votes.add(VoteEvent(at, 1))
                    "unlike" -> if (p.size == 4) votes.add(VoteEvent(at, 0))
                }
            }
            return ItemLog(comments.sortedBy { it.at }, answers.sortedBy { it.at }, votes.sortedBy { it.at })
        }
    }
}

/** Where the menu is. A small back stack: Back pops one route; at the bottom of a tab it leaves the menu. */
sealed interface Route {
    val tab: MenuTab
    data object Library : Route { override val tab get() = MenuTab.Library }
    data object Analysis : Route { override val tab get() = MenuTab.Analysis }
    data object Settings : Route { override val tab get() = MenuTab.Settings }
    data class Detail(val key: String) : Route { override val tab get() = MenuTab.Library }
    data class AnalysisPage(val page: AnalysisPageId) : Route { override val tab get() = MenuTab.Analysis }
}

enum class MenuTab(val label: String, val root: Route) {
    Library("Library", Route.Library), Analysis("Analysis", Route.Analysis), Settings("Settings", Route.Settings)
}

enum class AnalysisPageId(val title: String, val blurb: String) {
    Overview("Overview", "What the data covers and what the nightly analysis found"),
    Topics("Topics", "Purpose, topic and blog"),
    Production("Production", "Source, format, media and sound"),
    Colour("Colour", "Brightness, colourfulness and hue"),
    Votes("Votes", "What predicts your downvotes"),
    Watched("Most / least watched", "Items watched longest and shortest"),
    Comments("Comments", "Your comments"),
    Model("Feed model", "What the nightly scores boost and lower"),
}

/** The back stack as an immutable value; the first route is the tab root. */
data class MenuNav(val stack: List<Route> = listOf(Route.Library)) {
    val top get() = stack.last()
    val tab get() = top.tab

    /** A tab was tapped: that tab's root, with a fresh stack. */
    fun select(t: MenuTab) = MenuNav(listOf(t.root))

    fun push(r: Route) = MenuNav(stack + r)

    /** The state after Back, or null when Back leaves the menu for the feed. */
    fun back(): MenuNav? = if (stack.size > 1) MenuNav(stack.dropLast(1)) else null
}

/** Pure helpers for the "Feed model" and "Analysis" pages. */
object AnalysisLogic {
    /** The [n] highest and the [n] lowest of [scores] as (id, score), each list best first; no id in both. */
    fun topBottom(scores: Map<String, Double>, n: Int): Pair<List<Pair<String, Double>>, List<Pair<String, Double>>> {
        val sorted = scores.entries.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
        val top = sorted.take(n).map { it.key to it.value }
        val bottom = sorted.drop(top.size).takeLast(n).reversed().map { it.key to it.value }
        return top to bottom
    }

    /** The weight factor of [score] against a score-0 item: exp(clamp(score, -clamp, clamp) / temp). */
    fun scoreFactor(score: Double, clamp: Double, temp: Double): Double = Math.exp(score.coerceIn(-clamp, clamp) / temp)

    /** Age in ms of the ISO UTC time [generated] ("2026-11-11T05:00:00Z") at [now]; null when it cannot be read. */
    fun ageMs(generated: String, now: Long): Long? =
        runCatching { now - java.time.Instant.parse(generated).toEpochMilli() }.getOrNull()

    const val STALE_MS = 2 * 24 * 3_600_000L

    /** "x1.35" style factor; see [dwellFactorText]. */
    fun pct(rate: Double?): String = if (rate == null) "-" else "%.0f%%".format(java.util.Locale.ROOT, rate * 100)

    /** Plain p-value text: "p < 0.001" or "p = 0.089". */
    fun pText(p: Double?): String = when {
        p == null -> "p unknown"
        p < 0.001 -> "p < 0.001"
        else -> "p = " + "%.3f".format(java.util.Locale.ROOT, p)
    }

    /** Bar scale for a page of rows: the largest |residual| + se, at least 0.3, so a lone small bar is not blown up. */
    fun barScale(rows: List<FeedbackReport.GroupRow>): Double =
        maxOf(0.3, rows.maxOfOrNull { Math.abs(it.meanResidual ?: 0.0) + (it.se ?: 0.0) } ?: 0.0)
}
