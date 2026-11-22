package work.probable.nachschub

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.random.Random

/** Writes small GIF89a files with a real LZW encoder, so code-size steps and a full code table get exercised. */
private object TestGif {
    class Frame(
        val w: Int, val h: Int, val indices: IntArray,
        val x: Int = 0, val y: Int = 0,
        val colors: IntArray? = null, val transparent: Int = -1, val disposal: Int = 0, val delayCs: Int = 10,
        val interlaced: Boolean = false, val minCodeSize: Int = 2,
    )

    fun write(width: Int, height: Int, global: IntArray?, frames: List<Frame>, clearWhenFull: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v and 0xFF); out.write(v shr 8) }
        fun table(c: IntArray) = c.forEach { out.write(it shr 16 and 0xFF); out.write(it shr 8 and 0xFF); out.write(it and 0xFF) }
        fun bitsFor(n: Int) = (1..8).first { (2 shl (it - 1)) >= n }
        out.write("GIF89a".toByteArray())
        u16(width); u16(height)
        out.write(if (global != null) 0x80 or (bitsFor(global.size) - 1) else 0)
        out.write(0); out.write(0)
        if (global != null) table(global.copyOf(2 shl (bitsFor(global.size) - 1)))
        for (f in frames) {
            out.write(0x21); out.write(0xF9); out.write(4)
            out.write((f.disposal shl 2) or (if (f.transparent >= 0) 1 else 0))
            u16(f.delayCs); out.write(maxOf(f.transparent, 0)); out.write(0)
            out.write(0x2C); u16(f.x); u16(f.y); u16(f.w); u16(f.h)
            val local = f.colors
            out.write((if (local != null) 0x80 or (bitsFor(local.size) - 1) else 0) or (if (f.interlaced) 0x40 else 0))
            if (local != null) table(local.copyOf(2 shl (bitsFor(local.size) - 1)))
            val rows = if (f.interlaced) interlaceOrder(f.h) else (0 until f.h).toList()
            val stream = IntArray(f.w * f.h).also { s -> rows.forEachIndexed { i, r -> f.indices.copyInto(s, i * f.w, r * f.w, r * f.w + f.w) } }
            out.write(f.minCodeSize)
            val packed = lzw(stream, f.minCodeSize, clearWhenFull)
            var i = 0
            while (i < packed.size) { val n = minOf(255, packed.size - i); out.write(n); out.write(packed, i, n); i += n }
            out.write(0)
        }
        out.write(0x3B)
        return out.toByteArray()
    }

    fun interlaceOrder(h: Int) = listOf(0 to 8, 4 to 8, 2 to 4, 1 to 2).flatMap { (s, step) -> (s until h step step).toList() }

    /** GIF LZW with the code-size rule of giflib's encoder; [clearWhenFull] false keeps 12-bit codes once the table is full. */
    fun lzw(px: IntArray, minSize: Int, clearWhenFull: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        var acc = 0L
        var nbits = 0
        val clear = 1 shl minSize
        var codeSize = minSize + 1
        var next = clear + 2
        val dict = HashMap<Long, Int>()
        fun put(code: Int) {
            acc = acc or (code.toLong() shl nbits); nbits += codeSize
            while (nbits >= 8) { out.write((acc and 0xFF).toInt()); acc = acc ushr 8; nbits -= 8 }
            if (next >= (1 shl codeSize) && codeSize < 12) codeSize++
        }
        put(clear)
        var prefix = px[0]
        for (i in 1 until px.size) {
            val c = px[i]
            val key = (prefix.toLong() shl 8) or c.toLong()
            val found = dict[key]
            if (found != null) { prefix = found; continue }
            put(prefix)
            if (next < 4096) dict[key] = next++
            else if (clearWhenFull) { put(clear); dict.clear(); next = clear + 2; codeSize = minSize + 1 }
            prefix = c
        }
        put(prefix)
        put(clear + 1)
        if (nbits > 0) out.write((acc and 0xFF).toInt())
        return out.toByteArray()
    }
}

class GifClipTest {
    private val R = 0xFFFF0000.toInt()
    private val G = 0xFF00FF00.toInt()
    private val B = 0xFF0000FF.toInt()
    private val W = 0xFFFFFFFF.toInt()
    private val palette = intArrayOf(R, G, B, W)

    private fun solid(w: Int, h: Int, c: Int) = IntArray(w * h) { c }

    @Test fun delaysAndTimeLine() {
        val f = { cs: Int -> TestGif.Frame(1, 1, intArrayOf(0), delayCs = cs) }
        val clip = GifClip.parse(TestGif.write(1, 1, palette, listOf(f(5), f(0), f(1), f(2))))!!
        assertEquals(listOf(50, 100, 100, 20), (0 until clip.frameCount).map(clip::delayMs))
        assertEquals(270L, clip.durationMs)
        assertEquals(0, clip.frameAt(0)); assertEquals(0, clip.frameAt(49)); assertEquals(1, clip.frameAt(50))
        assertEquals(3, clip.frameAt(269)); assertEquals(0, clip.frameAt(270)); assertEquals(1, clip.frameAt(270 + 60))
        assertEquals(3, clip.frameAt(-1))
    }

    @Test fun disposalNoneBackgroundAndPrevious() {
        // 3x1 canvas. Frame 0 fills red; frame 1 paints green at x=1 (disposal 2 clears it afterwards);
        // frame 2 paints blue at x=2 (disposal 3 puts back what was there); frame 3 paints white at x=0.
        val frames = listOf(
            TestGif.Frame(3, 1, solid(3, 1, 0)),
            TestGif.Frame(1, 1, intArrayOf(1), x = 1, disposal = 2),
            TestGif.Frame(1, 1, intArrayOf(2), x = 2, disposal = 3),
            TestGif.Frame(1, 1, intArrayOf(3), x = 0),
        )
        val clip = GifClip.parse(TestGif.write(3, 1, palette, frames))!!
        val expected = listOf(intArrayOf(R, R, R), intArrayOf(R, G, R), intArrayOf(R, 0, B), intArrayOf(W, 0, R))
        expected.forEachIndexed { i, e -> assertArrayEquals("frame $i", e, clip.render(i).copyOf()) }
        // Same results when jumping around, backwards included.
        for (i in listOf(3, 1, 2, 0, 3, 2)) assertArrayEquals("seek $i", expected[i], clip.render(i).copyOf())
    }

    @Test fun transparencyKeepsWhatIsBelow() {
        val frames = listOf(
            TestGif.Frame(2, 1, intArrayOf(0, 3), transparent = 3), // index 3 transparent: canvas stays clear there
            TestGif.Frame(2, 1, intArrayOf(3, 1), transparent = 3),
        )
        val clip = GifClip.parse(TestGif.write(2, 1, palette, frames))!!
        assertArrayEquals(intArrayOf(R, 0), clip.render(0).copyOf())
        assertArrayEquals(intArrayOf(R, G), clip.render(1).copyOf())
    }

    @Test fun interlacedLocalTableAndClipping() {
        val h = 11
        val idx = IntArray(2 * h) { (it / 2) % 4 } // row r has colour r % 4
        val local = intArrayOf(W, B, G, R) // reversed palette
        // The frame hangs one column and two rows over the canvas edge; those pixels are dropped.
        val f = TestGif.Frame(2, h, idx, x = 1, y = 0, colors = local, interlaced = true)
        val clip = GifClip.parse(TestGif.write(2, h - 2, palette, listOf(f)))!!
        val out = clip.render(0)
        for (r in 0 until h - 2) {
            assertEquals("row $r col 0", 0, out[r * 2])
            assertEquals("row $r col 1", local[r % 4], out[r * 2 + 1])
        }
    }

    @Test fun noisyFramesFillTheCodeTable() {
        val rnd = Random(7)
        val colors = IntArray(256) { 0xFF000000.toInt() or (it * 0x010203 and 0xFFFFFF) }
        for (clearWhenFull in listOf(true, false)) {
            val frames = List(3) { TestGif.Frame(64, 64, IntArray(64 * 64) { rnd.nextInt(256) }, minCodeSize = 8) }
            val clip = GifClip.parse(TestGif.write(64, 64, colors, frames, clearWhenFull))!!
            for (i in listOf(0, 1, 2, 0, 2, 1)) {
                assertArrayEquals("clear=$clearWhenFull frame $i", frames[i].indices.map { colors[it] }.toIntArray(), clip.render(i).copyOf())
            }
        }
    }

    @Test fun seeksMatchPlayingThroughWithFewSnapshots() {
        val rnd = Random(3)
        val frames = List(40) { i ->
            TestGif.Frame(4, 4, IntArray(16) { rnd.nextInt(4) }, x = i % 5, y = i % 3, disposal = listOf(0, 1, 2, 3)[i % 4],
                transparent = if (i % 2 == 0) 2 else -1)
        }
        val bytes = TestGif.write(8, 6, palette, frames)
        val reference = GifClip.parse(bytes, snapshotBytes = 0)!!
        val expected = (0 until 40).map { reference.render(it).copyOf() }
        val clip = GifClip.parse(bytes, snapshotBytes = 3L * 8 * 6 * 4)!! // room for 3 restart points
        val order = (0 until 40).toList() + List(200) { rnd.nextInt(40) }
        for ((n, i) in order.withIndex()) {
            assertArrayEquals("step $n frame $i", expected[i], clip.render(i))
            if (n == 120) clip.trim()
        }
    }

    @Test fun renderStopsWhenAsked() {
        val frames = List(10) { i -> TestGif.Frame(1, 1, intArrayOf(i % 4)) }
        val clip = GifClip.parse(TestGif.write(1, 1, palette, frames), snapshotBytes = 0)!!
        var asked = 0
        clip.render(9) { ++asked > 3 } // stops after a few frames
        assertArrayEquals(intArrayOf(palette[9 % 4]), clip.render(9).copyOf()) // and goes on correctly
        assertEquals(4, asked)
    }

    @Test fun hugeCanvasIsLeftToCoil() {
        assertNull(GifClip.parse(TestGif.write(4097, 1024, palette, listOf(TestGif.Frame(1, 1, intArrayOf(0))))))
        assertEquals(2048, GifClip.parse(TestGif.write(2048, 2048, palette, listOf(TestGif.Frame(1, 1, intArrayOf(0)))))!!.width)
    }

    @Test fun brokenFilesAreRejectedOrCutShort() {
        assertNull(GifClip.parse(ByteArray(0)))
        assertNull(GifClip.parse("GIF89a".toByteArray() + ByteArray(20)))
        assertNull(GifClip.parse("PNG...".toByteArray() + ByteArray(20)))
        val good = TestGif.write(4, 4, palette, List(3) { TestGif.Frame(4, 4, IntArray(16) { it % 4 }) })
        // Cut in the middle of the last frame's data: earlier frames stay, rendering does not throw.
        for (cut in 20 until good.size) {
            val clip = GifClip.parse(good.copyOf(cut)) ?: continue
            for (i in 0 until clip.frameCount) clip.render(i)
        }
        // Garbage in the LZW data must not throw either.
        val rnd = Random(1)
        repeat(200) {
            val bad = good.copyOf()
            repeat(4) { bad[30 + rnd.nextInt(bad.size - 31)] = rnd.nextInt(256).toByte() }
            val clip = GifClip.parse(bad) ?: return@repeat
            for (i in 0 until clip.frameCount) clip.render(i)
        }
    }

    /**
     * Compares with Pillow on real files: set NACHSCHUB_GIFS to a folder of GIFs and NACHSCHUB_HASHES to an
     * output file; a reference script can then check the hashes. Skipped when the variables are unset.
     */
    @Test fun hashFolderOfGifs() {
        val dir = System.getenv("NACHSCHUB_GIFS")?.let(::File)
        val outFile = System.getenv("NACHSCHUB_HASHES")?.let(::File)
        assumeTrue(dir != null && outFile != null)
        val sb = StringBuilder()
        var nanos = 0L
        var frames = 0L
        for (f in dir!!.listFiles { x -> x.name.endsWith(".gif") }!!.sortedBy { it.name }) {
            val clip = GifClip.parse(f.readBytes())
            if (clip == null) { sb.append("${f.name}\t-1\t0\tnull\n"); continue }
            for (i in 0 until clip.frameCount) {
                val t0 = System.nanoTime()
                val px = clip.render(i)
                nanos += System.nanoTime() - t0
                frames++
                val rgb = ByteArray(px.size * 3)
                for (p in px.indices) {
                    val c = px[p]
                    if (c ushr 24 != 0) { rgb[3 * p] = (c shr 16).toByte(); rgb[3 * p + 1] = (c shr 8).toByte(); rgb[3 * p + 2] = c.toByte() }
                }
                val sha = MessageDigest.getInstance("SHA-1").digest(rgb).joinToString("") { "%02x".format(it) }
                sb.append("${f.name}\t$i\t${clip.delayMs(i)}\t$sha\n")
            }
        }
        outFile!!.writeText(sb.toString())
        println("rendered $frames frames, %.2f ms per frame".format(nanos / 1e6 / frames.coerceAtLeast(1)))
    }
}
