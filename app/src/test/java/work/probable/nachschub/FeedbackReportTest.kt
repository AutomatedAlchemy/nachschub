package work.probable.nachschub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackReportTest {
    private fun res(name: String) = javaClass.classLoader!!.getResourceAsStream(name)!!.bufferedReader().use { it.readText() }
    private fun full() = FeedbackReport.parse(res("feedback_sample.json"))!!
    private fun few() = FeedbackReport.parse(res("feedback_too_few.json"))!!

    @Test fun miniJsonReadsTypesAndEscapes() {
        val v = MiniJson.parse("""{"a":[1,2.5,-3e2,true,false,null],"s":"x\"\nä","o":{}}""") as Map<*, *>
        assertEquals(listOf(1.0, 2.5, -300.0, true, false, null), v["a"])
        assertEquals("x\"\nä", v["s"])
        assertEquals(emptyMap<String, Any?>(), v["o"])
    }

    @Test fun miniJsonReadsPythonNaN() {
        val l = MiniJson.parse("[NaN, Infinity, -Infinity]") as List<*>
        assertTrue((l[0] as Double).isNaN())
        assertEquals(Double.POSITIVE_INFINITY, l[1])
        assertEquals(Double.NEGATIVE_INFINITY, l[2])
    }

    @Test fun miniJsonRejectsBrokenText() {
        for (s in listOf("", "{", "[1,", "{\"a\" 1}", "{\"a\":1} x", "\"open", "tru", "[1 2]", "{1:2}"))
            assertNull(s, MiniJson.parseOrNull(s))
        assertNull(FeedbackReport.parse("[]"))
        assertNull(FeedbackReport.parse("not json"))
    }

    @Test fun fullSampleBasisAndGroups() {
        val r = full()
        assertEquals(2, r.schema)
        assertEquals("2026-11-11T05:00:00Z", r.generated)
        assertEquals(240, r.basis.impressions)
        assertEquals(24, r.basis.downvotes)
        assertEquals(8, r.minN)
        assertEquals(listOf("purpose", "source", "media", "sound", "topic", "format", "blog", "brightness", "colourfulness", "hue").toSet(), r.groups.keys)
        val dark = r.groups["brightness"]!!.first { it.value == "dark" }
        assertEquals(46, dark.n)
        assertEquals(61, dark.votedN)
        assertEquals(15, dark.down)
        assertEquals(4, dark.up)
        assertEquals(0.037, dark.meanResidual!!, 1e-9)
        assertEquals(0.125, dark.se!!, 1e-9)
        assertEquals("purple", r.tooFew["hue"]!!.first().value)
        assertEquals(7, r.tooFew["hue"]!!.first().n)
    }

    @Test fun fullSampleVotes() {
        val v = full().votes
        assertTrue(v.full)
        assertEquals("topic", v.best)
        assertEquals(24, v.down)
        assertEquals(20, v.downvoted.size) // the file lists at most 20
        assertEquals("Memes item 2", v.downvoted[0].caption)
        assertEquals(listOf("topic", "production", "colour", "embedding"), v.compare.map { it.name })
        val topic = v.compare[0]
        assertEquals(0.896, topic.auc!!, 1e-9)
        assertEquals(0.738, topic.loAdj!!, 1e-9)
        assertNull(topic.behindBest)
        assertEquals(0.59, v.compare[1].behindBest!!, 1e-9)
        assertEquals(0.78, v.compare[2].coverage, 1e-9)
        assertEquals(16, v.neighbourVis!!.downItems)
        assertEquals(0.889, v.neighbourCap!!.p!!, 1e-9)
        assertEquals(0.1, v.baseRate!!, 1e-9)
        assertTrue(v.rates.getValue("purpose").any { it.value == "news" && it.down == 10 })
        assertTrue(v.colourRates.any { it.value == "hue lime" })
        assertTrue(v.conclusions.first().startsWith("topic predicts downvotes best"))
    }

    @Test fun fullSampleListsAndObservations() {
        val r = full()
        assertEquals(5, r.comments.size)
        assertEquals("zu laut", r.comments[0].text)
        assertEquals("History item 59", r.top[0].caption)
        assertEquals(0.89, r.top[0].residual!!, 1e-9)
        assertTrue(r.more.isNotEmpty() && r.less.isNotEmpty())
        assertTrue(r.more[0].startsWith("topic memes"))
    }

    @Test fun tooFewVotes() {
        val r = few()
        assertEquals(2, r.schema)
        assertEquals(1052, r.basis.impressions)
        assertFalse(r.votes.full)
        assertEquals("too_few", r.votes.state)
        assertEquals(0, r.votes.down)
        assertEquals(44, r.votes.legacyUpAll)
        assertEquals(10, r.votes.minDown)
        assertTrue(r.votes.compare.isEmpty())
        assertNull(r.votes.neighbourVis)
        val news = r.groups["purpose"]!!.first { it.value == "news" }
        assertEquals(0, news.votedN)
        assertEquals(0.459, news.meanResidual!!, 1e-9)
        assertEquals("too fast to read", r.comments[0].text)
        assertTrue(r.top[0].dwellS!! > 400)
    }

    @Test fun schema1AndEmptyFilesParseWithDefaults() {
        val r = FeedbackReport.parse("""{"generated":"2026-11-01T05:00:00Z","basis":{"days":2},"groups":{"topic":[{"value":"a","n":9,"median_dwell_s":3.0,"mean_residual":0.1,"se":0.05,"like_rate":0.1,"likes":1,"back_rate":0,"comments":0}]}}""")!!
        assertEquals(1, r.schema)
        assertEquals(2, r.basis.days)
        assertEquals(8, r.minN)
        val g = r.groups["topic"]!!.single()
        assertEquals(0, g.votedN)
        assertEquals(0, g.up)
        assertEquals("too_few", r.votes.state)
        assertTrue(r.top.isEmpty() && r.comments.isEmpty() && r.more.isEmpty())
        assertNotNull(FeedbackReport.parse("{}"))
    }

    @Test fun wrongTypesAreIgnored() {
        val r = FeedbackReport.parse("""{"groups":{"topic":[5,{"value":"a","n":"x","mean_residual":null}]},"top":"no","votes":{"compare":{"topic":{"auc":null,"lo":null,"hi":null,"coverage":0.0,"columns":3}}}}""")!!
        val g = r.groups["topic"]!!.single()
        assertEquals(0, g.n)
        assertNull(g.meanResidual)
        val c = r.votes.compare.single()
        assertNull(c.auc)
        assertEquals(3, c.columns)
        assertTrue(r.top.isEmpty())
    }

    @Test fun dwellFactorIsExpOfResidual() {
        assertEquals("x1.00", dwellFactorText(0.0))
        assertEquals("x1.35", dwellFactorText(0.3))
        assertEquals("x0.74", dwellFactorText(-0.3))
    }

    @Test fun ageAndFormatHelpers() {
        val t = java.time.Instant.parse("2026-11-11T05:00:00Z").toEpochMilli()
        assertEquals(3 * 86_400_000L, AnalysisLogic.ageMs("2026-11-11T05:00:00Z", t + 3 * 86_400_000L))
        assertNull(AnalysisLogic.ageMs("yesterday", t))
        assertEquals("p < 0.001", AnalysisLogic.pText(0.0))
        assertEquals("p = 0.889", AnalysisLogic.pText(0.889))
        assertEquals("12%", AnalysisLogic.pct(0.123))
        val rows = full().groups["purpose"]!!
        assertTrue(AnalysisLogic.barScale(rows) >= 0.3)
    }

    @Test fun scoresTopAndBottom() {
        val m = (1..40).associate { "i$it" to it.toDouble() }
        val (top, bottom) = AnalysisLogic.topBottom(m, 15)
        assertEquals("i40", top.first().first)
        assertEquals(15, top.size)
        assertEquals("i1", bottom.first().first)
        assertEquals(15, bottom.size)
        assertTrue(top.map { it.first }.intersect(bottom.map { it.first }.toSet()).isEmpty())
        val (t2, b2) = AnalysisLogic.topBottom(mapOf("a" to 1.0, "b" to 2.0), 15)
        assertEquals(listOf("b", "a"), t2.map { it.first })
        assertTrue(b2.isEmpty())
        assertEquals(Math.E, AnalysisLogic.scoreFactor(5.0, 1.0, 1.0), 1e-9)
    }
}
