package work.probable.nachschub

/**
 * A GIF with a time line: [frameAt] maps a time to a frame, [render] composites any frame. This is what
 * pausing and the progress bar need; AnimatedImageDrawable (Coil's GIF path) can neither resume where it
 * stopped nor seek. Pure Kotlin, so the JVM unit tests run it on real files.
 *
 * Compositing follows the browsers: the canvas starts transparent, disposal 2 clears the frame's rectangle
 * to transparent, disposal 3 restores the canvas from before the frame. Delays under 20 ms count as 100 ms,
 * like Coil, so a sound made for one loop stays in step.
 *
 * Not thread-safe: [render] and [trim] work on one canvas; call them from one thread at a time.
 */
class GifClip private constructor(
    private val data: ByteArray,
    val width: Int,
    val height: Int,
    private val global: IntArray?,
    private val frames: Array<Frame>,
    snapshotBytes: Long,
) {
    private class Frame(
        val x: Int, val y: Int, val w: Int, val h: Int,
        val interlaced: Boolean,
        val colors: IntArray?,
        val transparent: Int,
        val disposal: Int,
        val delayMs: Int,
        /** Offset of the LZW minimum code size byte in [data]. */
        val start: Int,
    )

    val frameCount get() = frames.size
    private val starts = LongArray(frames.size)

    /** Length of one loop in ms. */
    val durationMs: Long

    init {
        var t = 0L
        for (i in frames.indices) { starts[i] = t; t += frames[i].delayMs }
        durationMs = t
    }

    fun delayMs(index: Int) = frames[index].delayMs

    /** Index of the frame on screen at [timeMs]; times past the end wrap around the loop. */
    fun frameAt(timeMs: Long): Int {
        val t = Math.floorMod(timeMs, durationMs)
        var lo = 0
        var hi = frames.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (starts[mid] <= t) lo = mid else hi = mid - 1
        }
        return lo
    }

    private val canvas = IntArray(width * height)
    /** The canvas from before the current frame, kept while that frame has disposal 3. */
    private var before: IntArray? = null
    private var current = -1

    // Seeking backwards replays from frame 0, so copies of the canvas taken on the way serve as restart points.
    // They are made while playing through and dropped by trim() once the item leaves the screen.
    private val maxSnapshots = (snapshotBytes / (width.toLong() * height * 4)).toInt().coerceIn(0, 16)
    private val every = if (maxSnapshots == 0) Int.MAX_VALUE else (frames.size + maxSnapshots) / (maxSnapshots + 1)
    /** Frame index -> canvas before that frame was drawn (disposal of the previous frame applied). */
    private val snapshots = HashMap<Int, IntArray>()

    private val prefix = ShortArray(MAX_CODES)
    private val suffix = ByteArray(MAX_CODES).also { for (i in 0 until 256) it[i] = i.toByte() }
    private val stack = ByteArray(MAX_CODES + 1)

    /**
     * Composites frame [index] and returns the canvas as ARGB ints, row by row ([width] per row).
     * The array belongs to this clip and changes on the next call. [stop] is asked between frames; when it
     * says yes, render returns early with an earlier frame (the clip stays consistent).
     */
    fun render(index: Int, stop: () -> Boolean = { false }): IntArray {
        require(index in frames.indices) { "frame $index of ${frames.size}" }
        if (index == current) return canvas
        val forward = if (current in 0 until index) index - current else Int.MAX_VALUE
        var s = index / every * every
        while (s > 0 && s !in snapshots) s -= every
        if (index - s + 1 <= forward) {
            if (s == 0) canvas.fill(0) else snapshots.getValue(s).copyInto(canvas)
            draw(s)
            current = s
        }
        while (current < index && !stop()) {
            dispose(frames[current])
            val next = current + 1
            if (next % every == 0 && snapshots.size < maxSnapshots && next !in snapshots) snapshots[next] = canvas.copyOf()
            draw(next)
            current = next
        }
        return canvas
    }

    /** Drops the restart points; seeking stays correct, only slower. */
    fun trim() = snapshots.clear()

    private fun dispose(f: Frame) {
        when (f.disposal) {
            2 -> if (f.x < width) {
                val x1 = minOf(f.x + f.w, width)
                for (y in f.y until minOf(f.y + f.h, height)) canvas.fill(0, y * width + f.x, y * width + x1)
            }
            3 -> before?.copyInto(canvas)
        }
    }

    private fun draw(index: Int) {
        val f = frames[index]
        if (f.disposal == 3) canvas.copyInto(before ?: IntArray(canvas.size).also { before = it })
        decode(f)
    }

    /** Decodes [f]'s LZW data straight onto the canvas. Corrupt or missing data ends the frame early. */
    private fun decode(f: Frame) {
        val colors = f.colors ?: global ?: NO_COLORS
        val transparent = f.transparent
        var pos = f.start
        val minSize = data[pos++].toInt() and 0xFF
        if (minSize !in 1..8) return
        val clear = 1 shl minSize
        val end = clear + 1
        var codeSize = minSize + 1
        var mask = (1 shl codeSize) - 1
        var avail = clear + 2
        var old = -1
        var first = 0
        var datum = 0
        var bits = 0
        var left = 0 // bytes left in the current sub-block

        val visible = minOf(f.w, width - f.x) // columns of the frame that fall on the canvas
        var remaining = f.w * f.h
        var col = 0
        var row = 0
        var pass = 0
        fun rowStart(r: Int) = if (r < f.h && f.y + r < height && visible > 0) (f.y + r) * width + f.x else -1
        var rowOff = rowStart(0)

        while (remaining > 0) {
            while (bits < codeSize) {
                if (left == 0) {
                    if (pos >= data.size) return
                    left = data[pos++].toInt() and 0xFF
                    if (left == 0) return
                }
                if (pos >= data.size) return
                datum = datum or ((data[pos++].toInt() and 0xFF) shl bits)
                bits += 8
                left--
            }
            var code = datum and mask
            datum = datum ushr codeSize
            bits -= codeSize
            if (code == clear) {
                codeSize = minSize + 1
                mask = (1 shl codeSize) - 1
                avail = clear + 2
                old = -1
                continue
            }
            if (code == end) return
            var sp = 0
            if (old == -1) {
                if (code > end) return
                stack[sp++] = suffix[code]
                old = code
                first = code
            } else {
                val inCode = code
                if (code >= avail) {
                    if (code > avail) return
                    stack[sp++] = first.toByte()
                    code = old
                }
                while (code >= clear) {
                    stack[sp++] = suffix[code]
                    code = prefix[code].toInt()
                }
                first = suffix[code].toInt() and 0xFF
                stack[sp++] = first.toByte()
                if (avail < MAX_CODES) {
                    prefix[avail] = old.toShort()
                    suffix[avail] = first.toByte()
                    avail++
                    if ((avail and mask) == 0 && avail < MAX_CODES) {
                        codeSize++
                        mask = (1 shl codeSize) - 1
                    }
                }
                old = inCode
            }
            while (sp > 0) {
                val c = stack[--sp].toInt() and 0xFF
                if (rowOff >= 0 && col < visible && c != transparent) {
                    canvas[rowOff + col] = if (c < colors.size) colors[c] else OPAQUE_BLACK
                }
                if (--remaining == 0) return
                if (++col == f.w) {
                    col = 0
                    if (f.interlaced) {
                        row += PASS_STEP[pass]
                        while (row >= f.h && pass < 3) row = PASS_START[++pass]
                    } else {
                        row++
                    }
                    rowOff = rowStart(row)
                }
            }
        }
    }

    companion object {
        private const val MAX_CODES = 4096
        /** Bigger canvases are left to Coil, which scales them down. 4 MP is about two phone screens. */
        private const val MAX_CANVAS = 4L shl 20
        /** Frames are decoded row by row without a buffer; this only bounds the time a broken file costs. */
        private const val MAX_FRAME = 16L shl 20
        private const val OPAQUE_BLACK = 0xFF000000.toInt()
        private val NO_COLORS = IntArray(0)
        private val PASS_START = intArrayOf(0, 4, 2, 1)
        private val PASS_STEP = intArrayOf(8, 8, 4, 2)

        /** Frame delay in ms from the GIF's centiseconds; 0 and 1 mean "as fast as possible", shown as 100 ms. */
        fun delayMs(centiseconds: Int) = if (centiseconds < 2) 100 else centiseconds * 10

        /**
         * Reads the frame table of [data]; null when it is not a GIF, has no frame or is too big.
         * [snapshotBytes] caps the memory for restart points.
         */
        fun parse(data: ByteArray, snapshotBytes: Long = 24L shl 20): GifClip? {
            if (data.size < 13) return null
            val signature = String(data, 0, 6, Charsets.ISO_8859_1)
            if (signature != "GIF87a" && signature != "GIF89a") return null
            var pos = 6
            fun u8(): Int = if (pos < data.size) data[pos++].toInt() and 0xFF else { pos++; 0 }
            fun u16(): Int { val lo = u8(); return lo or (u8() shl 8) }
            fun table(n: Int) = IntArray(n) { OPAQUE_BLACK or (u8() shl 16) or (u8() shl 8) or u8() }
            fun skipBlocks() { while (pos < data.size) { val n = u8(); if (n == 0) return; pos += n } }

            var width = u16()
            var height = u16()
            val flags = u8()
            u8() // background colour index: browsers clear to transparent instead
            u8() // pixel aspect ratio
            val global = if ((flags and 0x80) != 0) table(2 shl (flags and 7)) else null

            val frames = ArrayList<Frame>()
            var disposal = 0
            var transparent = -1
            var delay = 0
            while (pos < data.size) {
                when (u8()) {
                    0x21 -> {
                        if (u8() == 0xF9) {
                            val n = u8()
                            val next = pos + n
                            if (n >= 4) {
                                val packed = u8()
                                delay = u16()
                                val index = u8()
                                disposal = (packed shr 2) and 7
                                transparent = if ((packed and 1) != 0) index else -1
                            }
                            pos = next
                        }
                        skipBlocks()
                    }
                    0x2C -> {
                        val x = u16()
                        val y = u16()
                        val w = u16()
                        val h = u16()
                        val packed = u8()
                        val local = if ((packed and 0x80) != 0) table(2 shl (packed and 7)) else null
                        val start = pos
                        if (start >= data.size) break
                        if (w.toLong() * h > MAX_FRAME) return null
                        u8()
                        skipBlocks()
                        frames += Frame(x, y, w, h, (packed and 0x40) != 0, local, transparent, disposal, delayMs(delay), start)
                        disposal = 0
                        transparent = -1
                        delay = 0
                    }
                    else -> break // 0x3B trailer, or bytes that are not a block: keep the frames read so far
                }
            }
            if (frames.isEmpty()) return null
            if (width == 0 || height == 0) {
                width = frames[0].x + frames[0].w
                height = frames[0].y + frames[0].h
            }
            if (width == 0 || height == 0 || width.toLong() * height > MAX_CANVAS) return null
            return GifClip(data, width, height, global, frames.toTypedArray(), snapshotBytes)
        }
    }
}
