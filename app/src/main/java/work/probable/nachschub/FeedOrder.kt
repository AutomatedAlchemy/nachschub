package work.probable.nachschub

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random

/** The feed order and the time rules behind it. Pure Kotlin, no Android types, so the JVM tests reach it. */
object FeedOrder {
    private const val HOUR_MS = 3_600_000.0

    /** Items in feed order, and for each rank the chance the policy put that item there. */
    class Ranked<T>(val items: List<T>, val probs: DoubleArray)

    /** Picking weight: 10 when just published, halving the extra 9 every 24 h towards 1; 1 without a date. */
    fun weight(publishedAt: Long?, now: Long): Double {
        if (publishedAt == null) return 1.0
        val ageHours = maxOf(0L, now - publishedAt) / HOUR_MS
        return 1.0 + 9.0 * 0.5.pow(ageHours / 24.0)
    }

    /** Largest clamp / temp a score file may have: the spread of the weights stays under e^600. */
    const val MAX_EXPONENT = 300.0

    /**
     * The learned score file (scores.jsonl, see docs/feed-format.md "Learned scores"): [ver] names the model, [eps] is the
     * share of the picking chance spread evenly over all items, [temp] and [clamp] shape the score's effect.
     */
    class Scores(val ver: String, val eps: Double, val temp: Double, val clamp: Double, val byId: Map<String, Double>) {
        companion object {
            /** The scores, or null when the header values are unusable (the file then counts as absent). */
            fun create(ver: String?, eps: Double, temp: Double, clamp: Double, byId: Map<String, Double>): Scores? {
                if (ver.isNullOrBlank() || !(eps in 0.0..1.0) || !(temp > 0.0) || temp.isInfinite() ||
                    !(clamp >= 0.0) || clamp.isInfinite()) return null
                // exp(score / temp) must stay finite and a weight must not underflow to 0 (even with eps = 0)
                if (temp < 1e-6 || clamp / temp > MAX_EXPONENT) return null
                return Scores(ver.trim(), eps, temp, clamp, byId)
            }
        }
    }

    /** Weight factor of an item whose current vote is -1 (policy v6). */
    const val DOWNVOTE_FACTOR = 0.05

    /** Expired items (expires_at in the past) are not shown. */
    fun alive(expiresAt: Long?, now: Long) = expiresAt == null || expiresAt > now

    /**
     * Weight factor for an item last seen [hoursSinceSeen] hours ago: 0.1 right after viewing, 0.55 after a day,
     * 0.775 after two days, towards 1. A negative time (lastSeen in the future) counts as 0 h.
     */
    fun recencyFactor(hoursSinceSeen: Double): Double = 1.0 - 0.9 * 0.5.pow(maxOf(0.0, hoursSinceSeen) / 24.0)

    /**
     * Weighted shuffle without replacement (Efraimidis-Spirakis: sort by u^(1/w), here ln(u)/w), the same
     * order for the same [seed]. Items never seen ([lastSeen] null or <= 0) come first, then the seen ones with
     * their weight times [recencyFactor] (policy v4). Both tiers are drawn from one Random(seed) stream over all
     * live items. prob of rank r is w_r / (sum of the weights at ranks >= r in the same tier), fixed at [now].
     * With [scores] the base weights are [scoredWeights]; [itemId] gives the id the scores are keyed by.
     * Policy v6: an item that is [downvoted] has its weight times [DOWNVOTE_FACTOR], before the keys and probs.
     * Policy v7: an item that is [solved] (a card answered right) goes in a third tier after all others. Its weight
     * and key are drawn as before, and its prob is taken within that tier.
     */
    fun <T> shuffle(items: List<T>, seed: Int, now: Long, publishedAt: (T) -> Long?, expiresAt: (T) -> Long?,
                    scores: Scores? = null, itemId: (T) -> String = { "" }, lastSeen: (T) -> Long? = { null },
                    downvoted: (T) -> Boolean = { false }, solved: (T) -> Boolean = { false }): Ranked<T> {
        val live = items.filter { alive(expiresAt(it), now) }
        val rnd = Random(seed)
        val age = live.map { weight(publishedAt(it), now) }
        val base = if (scores == null) age else scoredWeights(age, live.map { scores.byId[itemId(it)] ?: 0.0 }, scores)
        val seen = BooleanArray(live.size) { (lastSeen(live[it]) ?: 0L) > 0L }
        val tier = IntArray(live.size) { if (solved(live[it])) 2 else if (seen[it]) 1 else 0 }
        val w = DoubleArray(live.size) {
            val w0 = if (seen[it]) base[it] * recencyFactor(maxOf(0L, now - lastSeen(live[it])!!) / HOUR_MS) else base[it]
            if (downvoted(live[it])) w0 * DOWNVOTE_FACTOR else w0
        }
        val keys = DoubleArray(live.size) { ln(1.0 - rnd.nextDouble()) / w[it] } // 1-u is in (0,1]
        val idx = live.indices.sortedWith(compareBy<Int> { tier[it] }.thenByDescending { keys[it] })
        val probs = DoubleArray(idx.size)
        var rest = 0.0
        for (r in idx.indices.reversed()) {
            if (r == idx.size - 1 || tier[idx[r]] != tier[idx[r + 1]]) rest = 0.0 // new tier (going backwards)
            rest += w[idx[r]]
            probs[r] = w[idx[r]] / rest
        }
        return Ranked(idx.map { live[it] }, probs)
    }

    /**
     * Weights for policy v3 over the live items: w_i = age_i * exp(clamp(score_i, -clamp, clamp) / temp), then
     * w'_i = (1 - eps) * w_i / W + eps / n with W = sum of w_i. The w' sum to 1 and none is below eps / n.
     * The exponent is shifted by its maximum first, which cancels in w_i / W and avoids overflow.
     */
    fun scoredWeights(age: List<Double>, score: List<Double>, s: Scores): List<Double> {
        val n = age.size
        if (n == 0) return emptyList()
        val e = score.map { it.coerceIn(-s.clamp, s.clamp) / s.temp }
        val top = e.max()
        val w = List(n) { age[it] * kotlin.math.exp(e[it] - top) }
        val total = w.sum()
        return List(n) { (1.0 - s.eps) * w[it] / total + s.eps / n }
    }

    /** Fewest other items between two cards (policy v5): at most one card in every CARD_GAP + 1 items. */
    const val CARD_GAP = 7

    /**
     * Policy v5: [ranked] with its cards ([isCard]) spaced out, so at least [gap] other items lie between two
     * cards. A card that comes too early waits and goes in at the first allowed place, in its drawn order;
     * everything else keeps its order. Each item keeps the prob of its draw, so a moved card's prob is the
     * chance of the draw, not of its shown rank. Cards left over when the other items run out go at the end.
     */
    fun <T> spaceCards(ranked: Ranked<T>, isCard: (T) -> Boolean, gap: Int = CARD_GAP, last: (T) -> Boolean = { false }): Ranked<T> {
        val items = ArrayList<T>(ranked.items.size)
        val probs = ArrayList<Double>(ranked.items.size)
        val waiting = ArrayDeque<Int>()
        var sinceCard = gap // items placed since the last card; a card may go first
        // Policy v7: the items for which [last] is true (solved cards) are kept out of the spacing and
        // appended in their order, so nothing can pull them forward.
        val body = ranked.items.indices.filter { !last(ranked.items[it]) }
        val tail = ranked.items.indices.filter { last(ranked.items[it]) }
        fun place(i: Int) {
            items += ranked.items[i]; probs += ranked.probs[i]
            sinceCard = if (isCard(ranked.items[i])) 0 else sinceCard + 1
        }
        for (i in body) {
            if (waiting.isNotEmpty() && sinceCard >= gap) place(waiting.removeFirst())
            if (isCard(ranked.items[i]) && (sinceCard < gap || waiting.isNotEmpty())) waiting.addLast(i) else place(i)
        }
        while (waiting.isNotEmpty()) place(waiting.removeFirst())
        for (i in tail) place(i)
        return Ranked(items, probs.toDoubleArray())
    }

    /**
     * Keys of cards that were answered but never right (policy v7 reset): the log has an `answer` row for the key and
     * none with correct=1. This is the same as "the latest answer was wrong and the card was never solved". Of those,
     * only keys for which [hasAnsweredState] is true need their stored card state cleared; a half-played retry is kept.
     */
    fun keysToReset(stats: Map<String, ItemStats>, hasAnsweredState: (String) -> Boolean): Set<String> =
        stats.filterValues { it.answers > 0 && !it.solved }.keys.filterTo(HashSet(), hasAnsweredState)

    /** Keys with an `answer` row that was right: these cards leave the feed (last tier). */
    fun solvedKeys(stats: Map<String, ItemStats>): Set<String> = stats.filterValues { it.solved }.keys

    /** Newest first by [modified], expired items hidden; prob 1 everywhere. [solved] items (v7) come last, newest first. */
    fun <T> newest(items: List<T>, now: Long, modified: (T) -> Long, expiresAt: (T) -> Long?,
                   solved: (T) -> Boolean = { false }): Ranked<T> {
        val live = items.filter { alive(expiresAt(it), now) }
            .sortedWith(compareBy<T> { if (solved(it)) 1 else 0 }.thenByDescending(modified))
        return Ranked(live, DoubleArray(live.size) { 1.0 })
    }

    /**
     * ISO 8601 with offset ("2026-11-07T07:35:05+01:00", "Z" ok) to epoch ms. Without offset the time is in
     * [zone]. A date alone is 00:00 of that day, or with [endOfDay] the end of it (the next 00:00 minus 1 ms).
     * Anything unparseable is null.
     */
    fun parseIso(s: String?, zone: ZoneId, endOfDay: Boolean = false): Long? {
        val t = s?.trim()
        if (t.isNullOrEmpty()) return null
        try {
            return OffsetDateTime.parse(t).toInstant().toEpochMilli()
        } catch (_: Exception) {}
        try {
            return LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli()
        } catch (_: Exception) {}
        try {
            val start = LocalDate.parse(t).atStartOfDay(zone)
            return if (endOfDay) start.plusDays(1).toInstant().toEpochMilli() - 1 else start.toInstant().toEpochMilli()
        } catch (_: Exception) {}
        return null
    }
}
