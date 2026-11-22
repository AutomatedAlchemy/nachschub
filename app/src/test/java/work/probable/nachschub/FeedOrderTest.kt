package work.probable.nachschub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class FeedOrderTest {
    private val now = 1_800_000_000_000L
    private val h = 3_600_000L
    private val berlin = ZoneId.of("Europe/Berlin")

    /** Test item: id, published_at, expires_at. */
    private data class It(val id: Int, val pub: Long? = null, val exp: Long? = null)

    private fun shuffle(items: List<It>, seed: Int) = FeedOrder.shuffle(items, seed, now, { it.pub }, { it.exp })

    @Test fun weightValues() {
        assertEquals(10.0, FeedOrder.weight(now, now), 1e-9)
        assertEquals(5.5, FeedOrder.weight(now - 24 * h, now), 1e-9)
        assertEquals(1.0, FeedOrder.weight(now - 60 * 24 * h, now), 1e-6)
        assertEquals(10.0, FeedOrder.weight(now + 5 * h, now), 1e-9)
        assertEquals(1.0, FeedOrder.weight(null, now), 0.0)
    }

    @Test fun orderIsPermutationOfLiveItemsAndDropsExpired() {
        val items = (0 until 20).map { It(it, pub = now - it * h, exp = if (it % 4 == 0) now - 1 else null) }
        val r = shuffle(items, 7)
        assertEquals(items.filter { it.id % 4 != 0 }.map { it.id }.toSet(), r.items.map { it.id }.toSet())
        assertEquals(15, r.items.size)
        assertEquals(15, r.probs.size)
        val n = FeedOrder.newest(items, now, { it.id.toLong() }, { it.exp })
        assertEquals(15, n.items.size)
        assertTrue(n.items.none { it.id % 4 == 0 })
        assertTrue(n.probs.all { it == 1.0 })
    }

    @Test fun expiryBoundaryAndFuture() {
        val r = shuffle(listOf(It(1, exp = now), It(2, exp = now + 1), It(3)), 1)
        assertEquals(setOf(2, 3), r.items.map { it.id }.toSet())
    }

    @Test fun sameSeedSameOrder() {
        val items = (0 until 10).map { It(it, pub = now - it * h) }
        assertEquals(shuffle(items, 5).items, shuffle(items, 5).items)
    }

    @Test fun equalWeightsGiveOneOverRemaining() {
        val r = shuffle((0 until 6).map { It(it) }, 3)
        for (rank in 0 until 6) assertEquals(1.0 / (6 - rank), r.probs[rank], 1e-12)
    }

    @Test fun rankZeroFrequencyAndRankOneConditional() {
        val items = listOf(It(0, pub = now), It(1, pub = now - 24 * h), It(2), It(3, pub = now - 48 * h))
        val w = items.map { FeedOrder.weight(it.pub, now) }
        val total = w.sum()
        val trials = 40_000
        val first = IntArray(4)
        val pair = Array(4) { IntArray(4) } // first, second
        val loggedSecond = DoubleArray(4) // sum of logged prob at rank 1, by (first,second) below
        val logged = HashMap<Pair<Int, Int>, Double>()
        for (seed in 0 until trials) {
            val r = shuffle(items, seed)
            val a = r.items[0].id; val b = r.items[1].id
            first[a]++
            pair[a][b]++
            logged[a to b] = r.probs[1]
        }
        for (i in 0 until 4) assertEquals(w[i] / total, first[i].toDouble() / trials, 0.01)
        // Logged prob at rank 1 vs. empirical P(second = b | first = a).
        for (a in 0 until 4) for (b in 0 until 4) {
            if (a == b) continue
            val empirical = pair[a][b].toDouble() / first[a]
            assertEquals(logged[a to b]!!, empirical, 0.03)
        }
    }

    private fun scores(eps: Double = 0.1, temp: Double = 1.0, clamp: Double = 2.0, vararg s: Pair<String, Double>) =
        FeedOrder.Scores.create("m1", eps, temp, clamp, mapOf(*s))!!

    private fun scored(items: List<It>, seed: Int, sc: FeedOrder.Scores?) =
        FeedOrder.shuffle(items, seed, now, { it.pub }, { it.exp }, sc, { "id${it.id}" })

    @Test fun scoredWeightsSumToOneAndKeepFloor() {
        val sc = scores(0.2, 0.5, 3.0, "a" to 100.0, "b" to -100.0)
        val age = listOf(10.0, 1.0, 1.0, 5.5, 1.0)
        val w = FeedOrder.scoredWeights(age, listOf(100.0, -100.0, 0.0, 1.0, 0.5), sc)
        assertEquals(1.0, w.sum(), 1e-12)
        for (x in w) assertTrue(x >= 0.2 / 5 - 1e-15)
        // Clamped: a score of 100 is no stronger than 3.
        val same = FeedOrder.scoredWeights(age, listOf(3.0, -3.0, 0.0, 1.0, 0.5), sc)
        for (i in w.indices) assertEquals(same[i], w[i], 1e-12)
    }

    @Test fun hugeScoreOverTinyTempDoesNotOverflow() {
        val sc = scores(0.1, 5.0, 1000.0)
        val w = FeedOrder.scoredWeights(listOf(1.0, 1.0, 1.0), listOf(1000.0, 0.0, -1000.0), sc)
        assertEquals(1.0, w.sum(), 1e-12)
        assertTrue(w.all { it.isFinite() && it >= 0.1 / 3 - 1e-15 })
    }

    @Test fun epsZeroKeepsEveryWeightPositive() {
        val sc = scores(0.0, 5.0, 1000.0)
        val w = FeedOrder.scoredWeights(listOf(1.0, 1.0, 1.0), listOf(1000.0, 0.0, -1000.0), sc)
        assertEquals(1.0, w.sum(), 1e-12)
        assertTrue(w.all { it > 0.0 })
    }

    @Test fun withoutScoreFileOrderAndProbsEqualV2() {
        val items = (0 until 30).map { It(it, pub = if (it % 3 == 0) now - it * h else null) }
        for (seed in 0 until 20) {
            val a = shuffle(items, seed)
            val b = scored(items, seed, null)
            assertEquals(a.items, b.items)
            assertTrue(a.probs.contentEquals(b.probs))
        }
    }

    @Test fun highScoreRaisesMeanRank() {
        val items = (0 until 12).map { It(it) }
        val sc = scores(0.1, 1.0, 2.0, "id5" to 2.0, "id6" to -2.0)
        var up = 0.0; var down = 0.0; var plain = 0.0
        val trials = 3000
        for (seed in 0 until trials) {
            val r = scored(items, seed, sc).items.map { it.id }
            up += r.indexOf(5); down += r.indexOf(6)
            plain += shuffle(items, seed).items.map { it.id }.indexOf(5)
        }
        assertTrue(up / trials < plain / trials - 2)
        assertTrue(down / trials > plain / trials + 2)
    }

    @Test fun scoredProbsMatchBruteForceSequentialChoice() {
        val items = listOf(It(0, pub = now), It(1), It(2, pub = now - 24 * h), It(3))
        val sc = scores(0.15, 1.0, 2.0, "id1" to 1.5, "id3" to -1.0)
        val age = items.map { FeedOrder.weight(it.pub, now) }
        val w = FeedOrder.scoredWeights(age, items.map { sc.byId["id${it.id}"] ?: 0.0 }, sc)
        // Brute force: step by step, the next item is drawn with chance w_i / (sum of the weights still left).
        val trials = 30_000
        val firstTwo = HashMap<Pair<Int, Int>, Int>()
        for (seed in 0 until trials) {
            val r = scored(items, seed, sc)
            val ids = r.items.map { it.id }
            var rest = 1.0
            for (rank in ids.indices) {
                assertEquals(w[ids[rank]] / rest, r.probs[rank], 1e-9)
                rest -= w[ids[rank]]
            }
            firstTwo.merge(ids[0] to ids[1], 1, Int::plus)
        }
        for (a in 0 until 4) for (b in 0 until 4) if (a != b) {
            val expected = w[a] * w[b] / (1.0 - w[a])
            assertEquals(expected, firstTwo[a to b]!!.toDouble() / trials, 0.01)
        }
    }

    // --- Downvoted items (policy v6) ---

    private fun voted(items: List<It>, seed: Int, down: Set<Int>, seen: Map<Int, Long> = emptyMap(), sc: FeedOrder.Scores? = null) =
        FeedOrder.shuffle(items, seed, now, { it.pub }, { it.exp }, sc, { "id${it.id}" }, { seen[it.id] }, { it.id in down })

    @Test fun downvoteFactorValue() = assertEquals(0.05, FeedOrder.DOWNVOTE_FACTOR, 0.0)

    @Test fun nothingDownvotedKeepsOrderAndProbs() {
        val items = (0 until 20).map { It(it, pub = if (it % 3 == 0) now - it * h else null) }
        val seen = mapOf(3 to now - 5 * h, 8 to now - 40 * h)
        for (seed in 0 until 30) {
            val a = FeedOrder.shuffle(items, seed, now, { it.pub }, { it.exp }, null, { "id${it.id}" }, { seen[it.id] })
            val b = voted(items, seed, emptySet(), seen)
            assertEquals(a.items, b.items)
            assertTrue(a.probs.contentEquals(b.probs))
        }
    }

    @Test fun downvotedWeightIsScaledInProbs() {
        // Equal base weights, no seen items: prob of rank r is w_r / (sum of the weights from r on).
        val items = (0 until 6).map { It(it) }
        for (seed in 0 until 40) {
            val r = voted(items, seed, setOf(2, 4))
            val w = r.items.map { if (it.id in setOf(2, 4)) FeedOrder.DOWNVOTE_FACTOR else 1.0 }
            for (i in w.indices) assertEquals(w[i] / w.drop(i).sum(), r.probs[i], 1e-12)
        }
    }

    @Test fun downvotedProbsMatchFormulaWithSeenAndScores() {
        val items = (0 until 12).map { It(it, pub = if (it % 2 == 0) now - it * h else null) }
        val seen = mapOf(1 to now - 2 * h, 4 to now - 30 * h, 5 to now - h)
        val sc = scores(0.1, 1.0, 2.0, "id3" to 1.0, "id4" to -1.0)
        val down = setOf(1, 3, 4)
        val age = items.map { FeedOrder.weight(it.pub, now) }
        val base = FeedOrder.scoredWeights(age, items.map { sc.byId["id${it.id}"] ?: 0.0 }, sc)
        val w = items.indices.associate { i ->
            val t = seen[items[i].id]
            var x = if (t != null) base[i] * FeedOrder.recencyFactor((now - t).toDouble() / h) else base[i]
            if (items[i].id in down) x *= FeedOrder.DOWNVOTE_FACTOR
            items[i].id to x
        }
        for (seed in 0 until 30) {
            val r = voted(items, seed, down, seen, sc)
            for (i in r.items.indices) {
                val tier = r.items[i].id in seen
                val rest = r.items.drop(i).filter { (it.id in seen) == tier }.sumOf { w[it.id]!! }
                assertEquals(w[r.items[i].id]!! / rest, r.probs[i], 1e-12)
            }
        }
    }

    @Test fun downvotedItemsComeLaterOnAverage() {
        val items = (0 until 10).map { It(it) }
        var plain = 0.0
        var down = 0.0
        for (seed in 0 until 400) {
            plain += voted(items, seed, emptySet()).items.map { it.id }.indexOf(5)
            down += voted(items, seed, setOf(5)).items.map { it.id }.indexOf(5)
        }
        assertTrue("plain $plain, down $down", down > plain + 400 * 2)
    }

    // --- Seen items go to the back (policy v4) ---

    private fun seenShuffle(items: List<It>, seed: Int, seen: Map<Int, Long>, sc: FeedOrder.Scores? = null) =
        FeedOrder.shuffle(items, seed, now, { it.pub }, { it.exp }, sc, { "id${it.id}" }, { seen[it.id] })

    @Test fun recencyFactorValues() {
        assertEquals(0.1, FeedOrder.recencyFactor(0.0), 1e-12)
        assertEquals(0.55, FeedOrder.recencyFactor(24.0), 1e-12)
        assertEquals(0.775, FeedOrder.recencyFactor(48.0), 1e-12)
        assertEquals(0.1, FeedOrder.recencyFactor(-5.0), 1e-12)
        assertTrue(FeedOrder.recencyFactor(24.0 * 30) > 0.999)
    }

    @Test fun unseenPrecedeSeenForManySeeds() {
        val items = (0 until 30).map { It(it, pub = if (it % 2 == 0) now - it * h else null) }
        val seen = (0 until 30).filter { it % 3 != 0 }.associateWith { now - it * h }
        for (seed in 0 until 200) {
            val ids = seenShuffle(items, seed, seen).items.map { it.id }
            assertEquals(30, ids.size)
            val firstSeen = ids.indexOfFirst { it in seen }
            assertEquals(10, firstSeen)
            assertTrue(ids.drop(firstSeen).all { it in seen })
        }
    }

    /** Independent recomputation of the logged probs from the ranked order. */
    private fun expectedProbs(order: List<It>, seen: Map<Int, Long>, sc: FeedOrder.Scores?, all: List<It>): List<Double> {
        val live = all.filter { FeedOrder.alive(it.exp, now) }
        val age = live.map { FeedOrder.weight(it.pub, now) }
        val base = if (sc == null) age else FeedOrder.scoredWeights(age, live.map { sc.byId["id${it.id}"] ?: 0.0 }, sc)
        val wById = live.indices.associate { i ->
            val t = seen[live[i].id]
            live[i].id to if (t != null && t > 0) base[i] * (1.0 - 0.9 * Math.pow(0.5, maxOf(0L, now - t).toDouble() / h / 24.0)) else base[i]
        }
        return order.indices.map { r ->
            val tier = order[r].id in seen
            val rest = order.drop(r).filter { (it.id in seen) == tier }.sumOf { wById[it.id]!! }
            wById[order[r].id]!! / rest
        }
    }

    @Test fun loggedProbsMatchFormula() {
        val items = (0 until 25).map { It(it, pub = if (it % 4 == 0) now - it * h else null, exp = if (it == 7) now - 1 else null) }
        val seen = (0 until 25).filter { it % 2 == 1 }.associateWith { now - (it * 5 + 1) * h } + mapOf(2 to now + 3 * h)
        for (seed in 0 until 50) {
            val r = seenShuffle(items, seed, seen)
            val exp = expectedProbs(r.items, seen, null, items)
            for (i in exp.indices) assertEquals(exp[i], r.probs[i], 1e-12)
        }
    }

    @Test fun monteCarloRankZeroAndFirstSeenRank() {
        val items = listOf(It(0, pub = now), It(1), It(2, pub = now - 24 * h), It(3), It(4, pub = now - 48 * h))
        val seen = mapOf(2 to now - 2 * h, 3 to now - 30 * h, 4 to now - 100 * h)
        val unseen = items.filter { it.id !in seen }
        val wu = unseen.associate { it.id to FeedOrder.weight(it.pub, now) }
        val ws = items.filter { it.id in seen }.associate {
            it.id to FeedOrder.weight(it.pub, now) * FeedOrder.recencyFactor((now - seen[it.id]!!).toDouble() / h)
        }
        val trials = 20_000
        val first = IntArray(5); val firstSeen = IntArray(5)
        val loggedFirst = DoubleArray(5); val loggedSeen = DoubleArray(5)
        for (seed in 0 until trials) {
            val r = seenShuffle(items, seed, seen)
            val a = r.items[0].id; val b = r.items[2].id
            first[a]++; firstSeen[b]++
            loggedFirst[a] = r.probs[0]; loggedSeen[b] = r.probs[2]
        }
        for (u in unseen) {
            val p = wu[u.id]!! / wu.values.sum()
            assertEquals(p, first[u.id].toDouble() / trials, 0.01)
            assertEquals(p, loggedFirst[u.id], 1e-12)
        }
        for ((id, w) in ws) {
            val p = w / ws.values.sum()
            assertEquals(p, firstSeen[id].toDouble() / trials, 0.01)
            assertEquals(p, loggedSeen[id], 1e-12)
        }
    }

    @Test fun deterministicPerSeed() {
        val items = (0 until 20).map { It(it, pub = now - it * h) }
        val seen = (0 until 20 step 2).associateWith { now - it * h }
        val a = seenShuffle(items, 9, seen); val b = seenShuffle(items, 9, seen)
        assertEquals(a.items, b.items)
        assertTrue(a.probs.contentEquals(b.probs))
    }

    @Test fun allSeenAndAllUnseen() {
        val items = (0 until 12).map { It(it) }
        val none = seenShuffle(items, 4, emptyMap())
        assertEquals(shuffle(items, 4).items, none.items)
        assertTrue(shuffle(items, 4).probs.contentEquals(none.probs))
        val zero = seenShuffle(items, 4, items.associate { it.id to 0L }) // lastSeen 0 = never seen
        assertEquals(none.items, zero.items)
        val all = seenShuffle(items, 4, items.associate { it.id to now - h })
        assertEquals(items.map { it.id }.toSet(), all.items.map { it.id }.toSet())
        // equal weights, one tier: 1/(n - rank)
        for (r in 0 until 12) assertEquals(1.0 / (12 - r), all.probs[r], 1e-12)
    }

    @Test fun scoresAndSeenCombined() {
        val items = (0 until 15).map { It(it, pub = if (it % 3 == 0) now - it * h else null) }
        val sc = scores(0.1, 1.0, 2.0, "id1" to 2.0, "id4" to -2.0, "id6" to 1.0)
        val seen = listOf(1, 4, 6, 9, 12).associateWith { now - it * 3 * h }
        for (seed in 0 until 50) {
            val r = seenShuffle(items, seed, seen, sc)
            val ids = r.items.map { it.id }
            assertTrue(ids.take(10).none { it in seen })
            assertTrue(ids.drop(10).all { it in seen })
            val exp = expectedProbs(r.items, seen, sc, items)
            for (i in exp.indices) assertEquals(exp[i], r.probs[i], 1e-12)
        }
    }

    @Test fun expiredSeenItemsStayHidden() {
        val items = listOf(It(1, exp = now - 1), It(2), It(3))
        val r = seenShuffle(items, 1, mapOf(1 to now - h, 2 to now - h))
        assertEquals(listOf(3, 2), r.items.map { it.id })
    }

    @Test fun brokenHeaderValuesDisableScores() {
        assertNull(FeedOrder.Scores.create(null, 0.1, 1.0, 2.0, emptyMap()))
        assertNull(FeedOrder.Scores.create("v", Double.NaN, 1.0, 2.0, emptyMap()))
        assertNull(FeedOrder.Scores.create("v", 1.5, 1.0, 2.0, emptyMap()))
        assertNull(FeedOrder.Scores.create("v", 0.1, 0.0, 2.0, emptyMap()))
        assertNull(FeedOrder.Scores.create("v", 0.1, 1.0, -1.0, emptyMap()))
        assertNull(FeedOrder.Scores.create("v", 0.0, 1.0, 1000.0, emptyMap()))
        assertNull(FeedOrder.Scores.create("v", 0.1, 1e-320, 2.0, emptyMap()))
    }

    @Test fun parsesOffsetsAndZ() {
        val t = FeedOrder.parseIso("2026-11-07T07:35:05+01:00", berlin)!!
        assertEquals(FeedOrder.parseIso("2026-11-07T06:35:05Z", berlin), t)
        assertEquals(FeedOrder.parseIso("2026-11-07T12:35:05+06:00", ZoneId.of("UTC")), t)
        assertEquals(t + 250, FeedOrder.parseIso("2026-11-07T07:35:05.250+01:00", berlin))
    }

    @Test fun parsesDateOnlyInDeviceZone() {
        val start = FeedOrder.parseIso("2026-11-07", berlin)!!
        assertEquals(FeedOrder.parseIso("2026-11-07T00:00:00+01:00", berlin), start)
        val end = FeedOrder.parseIso("2026-11-07", berlin, endOfDay = true)!!
        assertEquals(FeedOrder.parseIso("2026-11-08T00:00:00+01:00", berlin)!! - 1, end)
        // DST change day is 25 h long in Berlin.
        val dst = FeedOrder.parseIso("2026-10-25", berlin, endOfDay = true)!! - FeedOrder.parseIso("2026-10-25", berlin)!!
        assertEquals(25 * h - 1, dst)
    }

    /** Ranked list from ids; card ids are >= 100, probs are id / 1000 so they can be followed. */
    private fun ranked(ids: List<Int>) = FeedOrder.Ranked(ids.map { It(it) }, DoubleArray(ids.size) { ids[it] / 1000.0 })
    private fun spaced(ids: List<Int>, gap: Int = 7) = FeedOrder.spaceCards(ranked(ids), { it.id >= 100 }, gap)
    private fun gapsOk(ids: List<Int>, gap: Int): Boolean {
        val at = ids.indices.filter { ids[it] >= 100 }
        return at.zipWithNext().all { (a, b) -> b - a > gap }
    }

    @Test fun cardsInARowAreSpacedOut() {
        // 0.10.0 on the phone: ten new cards at the top, then the seen items
        val ids = (100 until 110).toList() + (0 until 80).toList()
        val r = spaced(ids).items.map { it.id }
        assertEquals(ids.toSet(), r.toSet())
        assertEquals(ids.size, r.size)
        assertTrue(r.toString(), gapsOk(r, 7))
        assertEquals(100, r[0])
        assertEquals(101, r[8])
        assertEquals((100 until 110).toList(), r.filter { it >= 100 })   // cards keep their drawn order
        assertEquals((0 until 80).toList(), r.filter { it < 100 })       // and so does everything else
    }

    @Test fun probsMoveWithTheirItems() {
        val ids = listOf(100, 101, 1, 2, 102, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17)
        val r = spaced(ids)
        for (k in r.items.indices) assertEquals(r.items[k].id / 1000.0, r.probs[k], 0.0)
    }

    @Test fun spacedListsStayUntouched() {
        val ids = listOf(1, 100, 2, 3, 4, 5, 6, 7, 8, 101, 9)
        assertEquals(ids, spaced(ids).items.map { it.id })
        assertEquals(listOf(1, 2, 3), spaced(listOf(1, 2, 3)).items.map { it.id })
        assertEquals(emptyList<Int>(), spaced(emptyList()).items.map { it.id })
    }

    @Test fun leftoverCardsGoLast() {
        val r = spaced(listOf(100, 101, 102, 1, 2)).items.map { it.id }
        assertEquals(listOf(100, 1, 2, 101, 102), r)
    }

    @Test fun gapIsKeptForOtherGapsAndLongMixes() {
        val ids = (0 until 300).map { if (it % 3 == 0) 100 + it else it }
        for (gap in listOf(1, 4, 7)) {
            val r = spaced(ids, gap).items.map { it.id }
            val cards = r.indexOfLast { it < 100 }
            assertTrue("gap $gap", gapsOk(r.take(cards + 1), gap))
            assertEquals(ids.sorted(), r.sorted())
        }
    }

    @Test fun unparseableIsNull() {
        for (s in listOf("", "  ", "tomorrow", "2026-13-40", "07.11.2026")) assertNull(s, FeedOrder.parseIso(s, berlin))
        assertNull(FeedOrder.parseIso(null, berlin))
    }

    // --- policy v7: solved cards ---

    private fun shuffleSolved(items: List<It>, seed: Int, solved: Set<Int>, seen: Map<Int, Long> = emptyMap()) =
        FeedOrder.shuffle(items, seed, now, { it.pub }, { it.exp }, null, { "id${it.id}" }, { seen[it.id] }, { false },
            { it.id in solved })

    @Test fun solvedItemsFormALastTierAfterSeenOnes() {
        val items = (0 until 40).map { It(it, pub = now - it * h) }
        val solved = setOf(3, 4, 5, 30)
        val seen = (0 until 20).associateWith { now - 2 * h }
        for (seed in 1..30) {
            val ids = shuffleSolved(items, seed, solved, seen).items.map { it.id }
            assertEquals(items.map { it.id }.toSet(), ids.toSet())
            assertEquals(solved, ids.takeLast(4).toSet())
            // seen items that are not solved come after the unseen ones and before the solved tier
            val rest = ids.dropLast(4)
            assertTrue(rest.indexOfLast { it < 20 } > rest.indexOfFirst { it >= 20 })
        }
    }

    @Test fun solvedProbsAreWithinTheirOwnTier() {
        val items = (0 until 12).map { It(it, pub = now - it * h) }
        val solved = setOf(2, 7, 9)
        for (seed in 1..10) {
            val r = shuffleSolved(items, seed, solved)
            // the last solved item has prob 1, and the solved probs form a draw without replacement among three
            assertEquals(1.0, r.probs[r.items.size - 1], 1e-12)
            assertTrue(r.probs[r.items.size - 3] in 0.0..1.0 && r.probs[r.items.size - 3] < 1.0)
            // the unsolved tier ends with its own prob 1
            assertEquals(1.0, r.probs[r.items.size - 4], 1e-12)
        }
    }

    @Test fun noSolvedItemsKeepsTheV6Order() {
        val items = (0 until 30).map { It(it, pub = now - it * h) }
        val a = shuffle(items, 11)
        val b = shuffleSolved(items, 11, emptySet())
        assertEquals(a.items, b.items)
        assertTrue(a.probs.contentEquals(b.probs))
    }

    @Test fun solvingAnItemOnlyMovesItToTheEnd() {
        val items = (0 until 30).map { It(it, pub = now - it * h) }
        val plain = shuffle(items, 5).items.map { it.id }
        val with = shuffleSolved(items, 5, setOf(plain[3])).items.map { it.id }
        assertEquals(plain.filter { it != plain[3] } + plain[3], with)
    }

    @Test fun newestPutsSolvedLastNewestFirst() {
        val items = (1..6).map { It(it) }
        val r = FeedOrder.newest(items, now, { it.id.toLong() }, { it.exp }, { it.id == 6 || it.id == 3 })
        assertEquals(listOf(5, 4, 2, 1, 6, 3), r.items.map { it.id })
        assertTrue(r.probs.all { it == 1.0 })
    }

    @Test fun spacingKeepsSolvedCardsAtTheEnd() {
        // 100.. are cards; 105 and 106 are solved and drawn in the middle of the list
        val ids = listOf(100, 101, 1, 2, 105, 3, 106, 4, 5, 102, 6, 7, 8, 9, 10, 11, 12, 13, 14)
        val r = FeedOrder.spaceCards(ranked(ids), { it.id >= 100 }, 7, last = { it.id == 105 || it.id == 106 })
        val out = r.items.map { it.id }
        assertEquals(ids.sorted(), out.sorted())
        assertEquals(listOf(105, 106), out.takeLast(2))
        val body = out.dropLast(2)
        assertTrue(body.toString(), gapsOk(body.take(body.indexOfLast { it < 100 } + 1), 7))
        for (k in out.indices) assertEquals(out[k] / 1000.0, r.probs[k], 0.0)
    }

    @Test fun spacingWithSolvedTierBehindOtherCardsKeepsOrder() {
        // unsolved cards left over at the end still come before the solved ones
        val ids = listOf(1, 2, 100, 101, 102, 103)
        val r = FeedOrder.spaceCards(ranked(ids), { it.id >= 100 }, 7, last = { it.id == 100 || it.id == 101 })
        assertEquals(listOf(1, 2, 102, 103, 100, 101), r.items.map { it.id })
    }

    @Test fun keysToResetAreWrongAndNeverSolvedWithAnAnsweredState() {
        val stats = mapOf(
            "failed" to ItemStats(answers = 1),
            "failed-twice" to ItemStats(answers = 2),
            "solved" to ItemStats(answers = 1, solved = true),
            "wrong-then-right" to ItemStats(answers = 2, solved = true),
            "unanswered" to ItemStats(views = 3),
            "failed-half-played-retry" to ItemStats(answers = 1),
        )
        val answeredState = setOf("failed", "failed-twice", "solved", "wrong-then-right", "unanswered")
        assertEquals(setOf("failed", "failed-twice"), FeedOrder.keysToReset(stats) { it in answeredState })
        assertEquals(setOf("solved", "wrong-then-right"), FeedOrder.solvedKeys(stats))
    }
}
