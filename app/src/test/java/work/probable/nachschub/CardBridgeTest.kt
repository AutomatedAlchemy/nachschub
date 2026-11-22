package work.probable.nachschub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardBridgeTest {
    @Test fun readsNumbersLikeTheKit() {
        assertEquals(0.004, CardBridge.readNumber("0,004")!!, 0.0)
        assertEquals(0.004, CardBridge.readNumber(" 0.004 ")!!, 0.0)
        assertEquals(-5.0, CardBridge.readNumber("−5")!!, 0.0)
        assertEquals(0.001, CardBridge.readNumber("1e-3")!!, 0.0)
        assertEquals(0.5, CardBridge.readNumber(",5")!!, 0.0)
    }

    @Test fun refusesWhatTheKitRefuses() {
        for (s in listOf("", "1/2", "1.000,5", "0x10", "NaN", "Infinity", "1d", "1,2,3", "abc")) assertNull(s, CardBridge.readNumber(s))
    }

    private val match = CardBridge.Companion.GameShape(4, 4, true)
    private val sort = CardBridge.Companion.GameShape(5, 3, false)

    @Test fun countsClozeGaps() {
        assertEquals(2, CardBridge.countGaps("a ___ b ___ c"))
        assertNull(CardBridge.countGaps("no gap"))
        assertNull(CardBridge.countGaps("a ____ b ___"))
    }

    @Test fun gradesMatchAgainstTheCardAnswer() {
        val right = CardBridge.validateGame(match, listOf(1, 3, 0, 2), listOf(1, 3, 0, 2))!!
        assertEquals("[1,3,0,2]", right.first)
        assertTrue(right.second)
        assertFalse(CardBridge.validateGame(match, listOf(1, 3, 0, 2), listOf(0, 1, 2, 3))!!.second)
    }

    @Test fun matchRefusesOutOfRangeWrongShapeAndRepeats() {
        val ans = listOf(1, 3, 0, 2)
        assertNull(CardBridge.validateGame(match, ans, listOf(1, 3, 0, 4)))       // out of range
        assertNull(CardBridge.validateGame(match, ans, listOf(1, 3, 0, -2)))
        assertNull(CardBridge.validateGame(match, ans, listOf(1, 3, 0)))           // too short
        assertNull(CardBridge.validateGame(match, ans, listOf(1, 3, 0, 2, 2)))     // extra entry
        assertNull(CardBridge.validateGame(match, ans, listOf(1, 1, 0, 2)))        // repeated right item
        assertNull(CardBridge.validateGame(match, ans, null))
        assertNull(CardBridge.validateGame(match, null, listOf(1, 3, 0, 2)))       // card without a usable answer
        assertNull(CardBridge.validateGame(match, listOf(1, 3, 0, 9), listOf(1, 3, 0, 2)))
    }

    @Test fun sortAllowsRepeatsAndEmptyBins() {
        val ans = listOf(0, 1, 2, 1, 2)
        assertTrue(CardBridge.validateGame(sort, ans, listOf(0, 1, 2, 1, 2))!!.second)
        assertFalse(CardBridge.validateGame(sort, ans, listOf(0, 0, 0, 0, 0))!!.second)
        assertNull(CardBridge.validateGame(sort, ans, listOf(0, 1, 2, 1, 3)))      // bin 3 does not exist
    }

    @Test fun expiredTimerLogsAWrongAnswer() {
        val r = CardBridge.validateGame(sort, listOf(0, 1, 2, 1, 2), listOf(-1, -1, -1, -1, -1))!!
        assertEquals("[-1,-1,-1,-1,-1]", r.first)
        assertFalse(r.second)
        assertFalse(CardBridge.validateGame(match, listOf(1, 3, 0, 2), listOf(-1, -1, -1, -1))!!.second)
    }

    @Test fun orderAndClozeNeedDistinctEntries() {
        val order = CardBridge.Companion.GameShape(4, 4, true)
        assertTrue(CardBridge.validateGame(order, listOf(1, 3, 0, 2), listOf(1, 3, 0, 2))!!.second)
        assertNull(CardBridge.validateGame(order, listOf(1, 3, 0, 2), listOf(1, 3, 3, 2)))
        val cloze = CardBridge.Companion.GameShape(3, 5, true)
        assertTrue(CardBridge.validateGame(cloze, listOf(0, 1, 2), listOf(0, 1, 2))!!.second)
        assertNull(CardBridge.validateGame(cloze, listOf(0, 1, 2), listOf(0, 0, 2)))
        assertNull(CardBridge.validateGame(cloze, listOf(0, 1, 2), listOf(0, 1, 5)))
    }
}
