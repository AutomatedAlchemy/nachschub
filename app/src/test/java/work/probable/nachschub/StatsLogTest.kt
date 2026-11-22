package work.probable.nachschub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StatsLogTest {
    private fun tmp() = File.createTempFile("events", ".tsv").apply { delete(); deleteOnExit() }

    private fun imp(key: String, pos: Int, start: Long, dwell: Long, exit: String = "next") =
        Impression("s1.$pos", "s1", pos, key, "id-$key", "100-5", start, dwell, exit, "shuffle:7", pos - 1, 0.25)

    @Test fun writesHeaderAndRows() {
        val f = tmp()
        val log = StatsLog(f)
        log.recordSession("s1", 1000, 60, "0.2")
        log.recordImpression(imp("a/x.gif", 1, 1000, 120, "next"))
        log.recordVote("a/x.gif", "s1.1", 1, 1050)
        val lines = f.readLines()
        assertEquals(StatsLog.HEADER, lines[0])
        assertEquals("session\ts1\t1000\t60\t0.2", lines[1])
        assertEquals("imp\ts1.1\ts1\t1\t1000\t120\tnext\tshuffle:7\t0\t0.250000\t100-5\tid-a/x.gif\ta/x.gif", lines[2])
        assertEquals("vote\t1050\ts1.1\t1\ta/x.gif", lines[3])
    }

    @Test fun foldsTotalsAndKeepsShortSkips() {
        val log = StatsLog(tmp())
        log.recordImpression(imp("a/x.gif", 1, 1000, 2500))
        log.recordImpression(imp("a/x.gif", 2, 9000, 40, "back")) // a 40 ms flick is still an impression
        log.recordVote("a/x.gif", "s1.2", 1, 9010)
        log.recordVote("a/x.gif", "s1.2", 0, 9030) // takes the vote back
        val s = log.get("a/x.gif")
        assertEquals(2, s.views)
        assertEquals(2540, s.viewMs)
        assertEquals(0, s.vote)
        assertEquals(9030, s.lastVote)
        assertEquals(9040, s.lastSeen)
    }

    @Test fun reloadGivesSameTotals() {
        val f = tmp()
        StatsLog(f).apply {
            recordImpression(imp("tab\there.gif", 1, 1, 10))
            recordVote("tab\there.gif", "s1.1", -1, 2)
        }
        val s = StatsLog(f).get("tab\there.gif")
        assertEquals(1, s.views)
        assertEquals(-1, s.vote)
        assertEquals(2, s.lastVote)
    }

    @Test fun soundRowsAreWrittenAndDoNotChangeTotals() {
        val f = tmp()
        val log = StatsLog(f)
        log.recordSound("gifs/x.gif", "s1.1", 1010, "on", "200-7")
        log.recordImpression(imp("gifs/x.gif", 1, 1000, 500))
        log.recordSound("gifs/x.gif", "s1.1", 1200, "muted", "200-7")
        assertEquals("snd\t1010\ts1.1\ton\t200-7\tgifs/x.gif", f.readLines()[1])
        assertEquals(1, log.get("gifs/x.gif").views)
        assertEquals(500, StatsLog(f).get("gifs/x.gif").viewMs)
    }

    @Test fun pauseAndSeekRowsAreWrittenAndDoNotChangeTotals() {
        val f = tmp()
        val log = StatsLog(f)
        log.recordPause("gifs/x.gif", "s1.1", 1100, 2500, 730, 5700)
        log.recordSeek("gifs/x.gif", "s1.1", 4000, 900, 3100, 5700)
        log.recordPause("gifs/x.gif", "s1.1", 4500, 900, 3200, 5700, "tap")
        log.recordImpression(imp("gifs/x.gif", 1, 1000, 6000))
        assertEquals("pause\t1100\ts1.1\t2500\t730\t5700\thold\tgifs/x.gif", f.readLines()[1])
        assertEquals("seek\t4000\ts1.1\t900\t3100\t5700\tgifs/x.gif", f.readLines()[2])
        assertEquals("pause\t4500\ts1.1\t900\t3200\t5700\ttap\tgifs/x.gif", f.readLines()[3])
        val again = StatsLog(f).get("gifs/x.gif")
        assertEquals(1, again.views)
        assertEquals(6000, again.viewMs)
    }

    @Test fun videoRowsAreWrittenAndDoNotChangeTotals() {
        val f = tmp()
        val log = StatsLog(f)
        log.recordVideo("clips/x.mp4", "s1.1", 1050, "error")
        log.recordImpression(imp("clips/x.mp4", 1, 1000, 800))
        assertEquals("video\t1050\ts1.1\terror\tclips/x.mp4", f.readLines()[1])
        assertEquals(800, StatsLog(f).get("clips/x.mp4").viewMs)
    }

    @Test fun nulBytesBeforeARowAreSkipped() {
        val f = tmp()
        f.writeText("${StatsLog.HEADER}\n\u0000\u0000\u0000")
        f.appendText(listOf("imp", "s.1", "s", 1, 0, 700, "next", "newest", 0, "1", "1-2", "", "a.gif").joinToString("\t") + "\n")
        assertEquals(700, StatsLog(f).get("a.gif").viewMs)
    }

    private fun row(vararg f: Any) = f.joinToString("\t") + "\n"

    @Test fun legacyLikeCountsAsUpvoteAndUnlikeAsZero() {
        val f = tmp()
        f.writeText(StatsLog.HEADER + "\n" + row("like", 10, "s.1", "a.gif") + row("like", 20, "s.1", "b.gif") +
            row("unlike", 30, "s.1", "b.gif"))
        val log = StatsLog(f)
        assertEquals(1, log.get("a.gif").vote)
        assertEquals(10, log.get("a.gif").lastVote)
        assertEquals(0, log.get("b.gif").vote)
        assertEquals(30, log.get("b.gif").lastVote)
        assertEquals(0, log.get("c.gif").vote)
        assertEquals(0, log.get("c.gif").lastVote)
    }

    @Test fun voteRowsOverrideLegacyRowsAndLastRowWins() {
        val f = tmp()
        f.writeText(StatsLog.HEADER + "\n" + row("like", 10, "s.1", "a.gif") + row("vote", 20, "s.1", -1, "a.gif") +
            row("vote", 30, "s.1", 1, "b.gif") + row("unlike", 40, "s.1", "b.gif") +
            row("vote", 50, "s.1", 1, "c.gif") + row("vote", 60, "s.1", 0, "c.gif") + row("like", 70, "s.1", "c.gif"))
        val log = StatsLog(f)
        assertEquals(-1, log.get("a.gif").vote)
        assertEquals(0, log.get("b.gif").vote)
        assertEquals(1, log.get("c.gif").vote)
        assertEquals(70, log.get("c.gif").lastVote)
    }

    @Test fun badVoteRowsAreIgnored() {
        val f = tmp()
        f.writeText(StatsLog.HEADER + "\n" + row("vote", 10, "s.1", 1, "a.gif") + row("vote", 20, "s.1", 2, "a.gif") +
            row("vote", "x", "s.1", -1, "a.gif") + row("vote", 30, "s.1", "a.gif"))
        assertEquals(1, StatsLog(f).get("a.gif").vote)
    }

    @Test fun nulBytesBeforeAVoteRowAreSkipped() {
        val f = tmp()
        f.writeText("${StatsLog.HEADER}\n\u0000\u0000" + row("vote", 5, "s.1", -1, "a.gif"))
        assertEquals(-1, StatsLog(f).get("a.gif").vote)
    }

    @Test fun csvHasVoteColumns() {
        val log = StatsLog(tmp())
        log.recordVote("a.gif", "", -1, 77)
        val lines = log.csv().lines()
        assertEquals("file,views,view_seconds,vote,last_vote,last_seen", lines[0])
        assertEquals("\"a.gif\",0,0.0,-1,77,0", lines[1])
    }

    @Test fun unknownRowTypesAreSkipped() {
        val f = tmp()
        f.writeText("${StatsLog.HEADER}\nfuture\t1\t2\ta.gif\n\n")
        val log = StatsLog(f)
        log.recordImpression(imp("a.gif", 1, 0, 100))
        assertEquals(1, log.get("a.gif").views)
    }

    @Test fun commentRowFormatCleaningAndCount() {
        val f = tmp()
        val log = StatsLog(f)
        assertTrue(log.recordComment("a/x.gif", "s1.1", 2000, 4500, "  funny\tone\nreally\r\n  "))
        assertEquals("comment\t2000\ts1.1\t4500\tfunny one really\ta/x.gif", f.readLines()[1])
        assertEquals(1, log.get("a/x.gif").comments)
    }

    @Test fun emptyCommentWritesNothing() {
        val f = tmp()
        val log = StatsLog(f)
        assertTrue(!log.recordComment("a/x.gif", "s1.1", 2000, 10, " \t\n "))
        assertEquals(listOf(StatsLog.HEADER), f.readLines())
        assertEquals(0, log.get("a/x.gif").comments)
    }

    @Test fun longCommentIsCutAndCountSurvivesReload() {
        val f = tmp()
        val log = StatsLog(f)
        log.recordComment("a/x.gif", "s1.1", 1, 10, "x".repeat(2500))
        log.recordComment("a/x.gif", "s1.1", 2, 20, "second")
        log.recordImpression(imp("a/x.gif", 1, 0, 100))
        assertEquals("x".repeat(2000), f.readLines()[1].split('\t')[4])
        val again = StatsLog(f).get("a/x.gif")
        assertEquals(2, again.comments)
        assertEquals(1, again.views)
    }

    @Test fun csvQuotesNames() {
        val log = StatsLog(tmp())
        log.recordImpression(imp("say \"hi\".gif", 1, 0, 1500))
        assertEquals("\"say \"\"hi\"\".gif\",1,1.5,0,,1500", log.csv().lines()[1])
    }

    @Test fun answerRowHasNineFieldsAndFirstFollowsTheLog() {
        val f = tmp()
        val log = StatsLog(f)
        assertTrue(log.recordAnswer("card-x", "s1.1", 2000, "AMW_I-1-1", "0.004", true, null))
        assertTrue(!log.recordAnswer("card-x", "s1.3", 3000, "AMW_I-1-1", "0.01", false, null))
        assertTrue(log.recordAnswer("card-w", "s1.2", 2500, "fun-1", "[\"KORN\",\"KERN\"]", false, 2))
        val rows = f.readLines().filter { it.startsWith("answer") }
        assertEquals("answer\t2000\ts1.1\tAMW_I-1-1\t0.004\t1\t1\t\tcard-x", rows[0])
        assertEquals("answer\t3000\ts1.3\tAMW_I-1-1\t0.01\t0\t0\t\tcard-x", rows[1])
        assertEquals("answer\t2500\ts1.2\tfun-1\t[\"KORN\",\"KERN\"]\t0\t1\t2\tcard-w", rows[2])
        assertTrue(rows.all { it.split('\t').size == 9 })
        // a restart reads the earlier answers, so the next answer to the same card is not the first
        assertTrue(!StatsLog(f).recordAnswer("card-x", "s2.1", 9000, "AMW_I-1-1", "0.004", true, null))
    }

    @Test fun answerRowsSetSolvedAndCountAndSurviveARestart() {
        val f = tmp()
        val log = StatsLog(f)
        log.recordAnswer("card-a", "s1.1", 1000, "A", "\"x\"", false, null)
        assertEquals(ItemStats(answers = 1, solved = false), log.get("card-a"))
        log.recordAnswer("card-a", "s1.2", 2000, "A", "\"y\"", true, null) // wrong first, right on the retry
        log.recordAnswer("card-b", "s1.3", 3000, "B", "[\"KORN\"]", false, 1)
        assertTrue(log.get("card-a").solved)
        assertEquals(2, log.get("card-a").answers)
        assertTrue(!log.get("card-b").solved)
        val again = StatsLog(f)
        assertEquals(setOf("card-a"), FeedOrder.solvedKeys(again.all()))
        assertEquals(setOf("card-b"), FeedOrder.keysToReset(again.all()) { true } - setOf("card-a"))
    }

    @Test fun retryAfterAResetIsNotTheFirstAnswer() {
        val log = StatsLog(tmp())
        assertTrue(log.recordAnswer("card-w", "s1.1", 1000, "W", "[\"KORN\"]", false, 1))
        assertTrue(!log.recordAnswer("card-w", "s2.1", 9000, "W", "[\"KERN\"]", true, 1))
    }

    @Test fun commentRowOnACardKeyCounts() {
        val f = tmp()
        val log = StatsLog(f)
        assertTrue(log.recordComment("AMW_I-1-1_card", "s1.1", 1000, 500, "Aufgabe unklar"))
        assertEquals(1, log.get("AMW_I-1-1_card").comments)
        assertEquals(1, StatsLog(f).get("AMW_I-1-1_card").comments)
    }
}

class ExitForTest {
    @org.junit.Test fun downvoteThenNext() = org.junit.Assert.assertEquals("downvote", exitFor("next", "a", "a"))
    @org.junit.Test fun otherExitsKeepName() {
        for (e in listOf("back", "stats", "background", "reorder")) org.junit.Assert.assertEquals(e, exitFor(e, "a", "a"))
    }
    @org.junit.Test fun noDownvoteOrOtherItem() {
        org.junit.Assert.assertEquals("next", exitFor("next", null, "a"))
        org.junit.Assert.assertEquals("next", exitFor("next", "b", "a"))
    }

    @Test fun freshInstallAdoptsTheFolderLog() {
        fun tmp() = File.createTempFile("events", ".tsv").apply { delete(); deleteOnExit() }
        val oldFile = tmp()
        StatsLog(oldFile).recordVote("gifs/a.gif", "i1", 1, 1000)
        val old = oldFile.readText()
        val f = tmp()
        val log = StatsLog(f)
        log.recordSession("s1", 5, 60, "0.15.0")
        assertFalse(log.hasData)
        assertTrue(log.adoptIfFresh(old))
        assertTrue(log.hasData)
        assertEquals(1, log.get("gifs/a.gif").vote)
        assertTrue(f.readText().startsWith(old))
        assertTrue(f.readText().trimEnd().endsWith("0.15.0"))
        assertFalse(log.adoptIfFresh(old))                    // has data now: never twice
        assertFalse(StatsLog(tmp()).adoptIfFresh("not a log"))
        assertTrue(StatsLog(f).hasData)                       // survives a restart
    }
}
