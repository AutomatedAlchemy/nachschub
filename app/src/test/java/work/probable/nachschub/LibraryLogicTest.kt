package work.probable.nachschub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryLogicTest {
    private val stats = mapOf(
        "a.gif" to ItemStats(views = 3, viewMs = 30_000, vote = 1, lastVote = 500, lastSeen = 900),
        "b.gif" to ItemStats(views = 1, viewMs = 5_000, vote = -1, lastVote = 700, lastSeen = 100),
        "c.gif" to ItemStats(views = 10, viewMs = 90_000, vote = 0, lastVote = 300, lastSeen = 800), // voted, then took it back
        "d.gif" to ItemStats(views = 0, viewMs = 0, vote = 1, lastVote = 100, lastSeen = 0), // voted before the log has an impression
        "e.gif" to ItemStats(), // nothing
        "f.gif" to ItemStats(comments = 1),
        "g/h.gif" to ItemStats(views = 2, viewMs = 30_000, lastSeen = 50),
    )
    private val rows = LibraryLogic.rows(stats) { LibraryLogic.nameOf(it) }

    private fun keys(f: LibFilter, s: LibSort, asc: Boolean = false) = LibraryLogic.view(rows, f, s, asc).map { it.key }

    @Test fun rowsKeepOnlyInteractedItems() {
        assertEquals(setOf("a.gif", "b.gif", "c.gif", "d.gif", "f.gif", "g/h.gif"), rows.map { it.key }.toSet())
        assertEquals("h", rows.first { it.key == "g/h.gif" }.caption)
    }

    @Test fun filters() {
        assertEquals(6, LibraryLogic.filter(rows, LibFilter.All).size)
        assertEquals(setOf("a.gif", "d.gif"), keys(LibFilter.Up, LibSort.Views).toSet())
        assertEquals(listOf("b.gif"), keys(LibFilter.Down, LibSort.Views))
        assertEquals(setOf("c.gif", "f.gif", "g/h.gif"), keys(LibFilter.NotVoted, LibSort.Views).toSet())
    }

    @Test fun sortsDescendingByDefault() {
        assertEquals(listOf("c.gif", "a.gif", "g/h.gif", "b.gif", "f.gif", "d.gif").take(4), keys(LibFilter.All, LibSort.WatchTime).take(4))
        assertEquals("c.gif", keys(LibFilter.All, LibSort.Views).first())
        assertEquals("a.gif", keys(LibFilter.All, LibSort.LastSeen).first())
        assertEquals("b.gif", keys(LibFilter.All, LibSort.LastVote).first())
    }

    @Test fun watchTimeTieGoesByKey() {
        // a.gif and g/h.gif both have 30 s; a.gif has the longer watch time tie-break equal, so the key decides
        val order = keys(LibFilter.All, LibSort.WatchTime)
        assertTrue(order.indexOf("a.gif") < order.indexOf("g/h.gif"))
    }

    @Test fun upAndDownFirst() {
        val up = keys(LibFilter.All, LibSort.UpFirst)
        assertEquals(setOf("a.gif", "d.gif"), up.take(2).toSet())
        assertEquals("b.gif", up.last())
        val down = keys(LibFilter.All, LibSort.DownFirst)
        assertEquals("b.gif", down.first())
        assertEquals(setOf("a.gif", "d.gif"), down.takeLast(2).toSet())
    }

    @Test fun ascendingReverses() {
        val d = keys(LibFilter.All, LibSort.LastSeen)
        val a = keys(LibFilter.All, LibSort.LastSeen, asc = true)
        assertEquals(d.reversed(), a)
        assertEquals("a.gif", d.first())
        assertEquals("f.gif", a.first()) // f.gif and d.gif tie at 0; the reversed order puts f.gif first
    }

    @Test fun summaryCounts() {
        val s = LibraryLogic.summary(rows)
        assertEquals(6, s.items)
        assertEquals(2, s.up)
        assertEquals(1, s.down)
        assertEquals(155_000L, s.viewMs)
        assertEquals(LibraryLogic.Summary(0, 0, 0, 0), LibraryLogic.summary(emptyList()))
    }

    @Test fun nameOfDropsFolderAndExtension() {
        assertEquals("0001_mensa", LibraryLogic.nameOf("gifs/0001_mensa.gif"))
        assertEquals("card-id", LibraryLogic.nameOf("card-id"))
    }

    @Test fun itemLogReadsCommentsAnswersAndVotes() {
        val raw = listOf(
            "#gifscroll-events v2",
            "comment\t100\tS.1\t2000\ttoo loud\ta.gif",
            "comment\t110\tS.1\t2000\tother item\tb.gif",
            "answer\t120\tS.1\tq1\t\"x\"\t1\t1\t\ta.gif",
            "vote\t130\tS.1\t-1\ta.gif",
            "vote\t140\tS.1\t0\ta.gif",
            "like\t5\tS.0\ta.gif",
            "vote\tbroken\tS.1\t1\ta.gif",
            "\u0000\u0000vote\t150\tS.1\t1\ta.gif",
        ).joinToString("\n")
        val l = ItemLog.parse(raw, "a.gif")
        assertEquals(listOf(ItemLog.Comment(100, "too loud")), l.comments)
        assertEquals(1, l.answers.size)
        assertTrue(l.answers[0].correct && l.answers[0].first)
        assertEquals("q1", l.answers[0].cardId)
        assertEquals(listOf(1, -1, 0, 1), l.votes.map { it.value })
        assertEquals(listOf(5L, 130L, 140L, 150L), l.votes.map { it.at })
    }

    @Test fun navigationBackStack() {
        var n = MenuNav()
        assertEquals(MenuTab.Library, n.tab)
        assertNull(n.back())
        n = n.push(Route.Detail("a.gif"))
        assertEquals(MenuTab.Library, n.tab)
        assertEquals(Route.Library, n.back()!!.top)
        n = n.select(MenuTab.Analysis).push(Route.AnalysisPage(AnalysisPageId.Votes))
        assertEquals(MenuTab.Analysis, n.tab)
        assertEquals(2, n.stack.size)
        assertEquals(Route.Analysis, n.back()!!.top)
        assertNull(n.back()!!.back())
        assertEquals(listOf<Route>(Route.Settings), n.select(MenuTab.Settings).stack)
    }

    @Test
    fun cardLabelNamesWordPuzzles() {
        assertEquals("Word", LibraryLogic.cardLabel("""{"front":"x","input":{"widget": "word","tries":6}}"""))
        assertEquals("Quiz", LibraryLogic.cardLabel("""{"front":"word","input":{"widget":"radio","options":["word"]}}"""))
        assertEquals("Quiz", LibraryLogic.cardLabel("{}"))
        assertEquals("Zuordnen", LibraryLogic.cardLabel("""{"input":{"widget":"game","engine":"match","params":{}}}"""))
        assertEquals("Reihenfolge", LibraryLogic.cardLabel("""{"input":{"widget":"game","engine":"order"}}"""))
        assertEquals("Sortieren", LibraryLogic.cardLabel("""{"input":{"widget":"game","engine":"sort"}}"""))
        assertEquals("Lücken", LibraryLogic.cardLabel("""{"input":{"widget":"game","engine":"cloze"}}"""))
        assertEquals("Quiz", LibraryLogic.cardLabel("""{"input":{"widget":"game","engine":"memory"}}"""))
    }
}
