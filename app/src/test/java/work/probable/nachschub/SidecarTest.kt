package work.probable.nachschub

import org.junit.Assert.assertEquals
import org.junit.Test

class SidecarTest {
    @Test fun pairsSameBaseNameInSameFolder() {
        val pairs = pairSounds(listOf("gifs/x.gif", "gifs/y.gif", "pngs/x.png"), listOf("gifs/x.ogg", "y.ogg"))
        assertEquals(mapOf("gifs/x.gif" to "gifs/x.ogg"), pairs)
    }

    @Test fun prefersOggAndIgnoresCaseOfExtension() {
        val pairs = pairSounds(listOf("a.b.GIF", "c.png"), listOf("a.b.mp3", "a.b.OGG", "c.wav", "c.txt"))
        assertEquals(mapOf("a.b.GIF" to "a.b.OGG", "c.png" to "c.wav"), pairs)
    }

    @Test fun baseNamesMustMatchExactly() {
        val pairs = pairSounds(listOf("x.gif", "noext", "dir.v2/clip"), listOf("X.ogg", "x .ogg", "noext.ogg", "dir.ogg"))
        assertEquals(emptyMap<String, String>(), pairs)
    }
}
