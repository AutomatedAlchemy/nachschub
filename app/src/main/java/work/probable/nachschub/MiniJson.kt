package work.probable.nachschub

/**
 * A small JSON reader with no Android types, so JVM tests can use it (org.json is only a stub there).
 * Objects become Map, arrays List, numbers Double, plus String, Boolean and null. Python's NaN and
 * Infinity are read as numbers. Returns null for text that is not JSON; use [parse] to tell that from a JSON null.
 */
object MiniJson {
    class Bad(msg: String) : Exception(msg)

    /** The parsed value, or [Bad] thrown. */
    fun parse(text: String): Any? {
        val p = Reader(text)
        p.ws()
        val v = p.value(0)
        p.ws()
        if (p.i != text.length) throw Bad("trailing text at ${p.i}")
        return v
    }

    fun parseOrNull(text: String): Any? = try { parse(text) } catch (e: Bad) { null } catch (e: StackOverflowError) { null }

    private class Reader(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(depth: Int): Any? {
            if (depth > 60) throw Bad("too deep")
            if (i >= s.length) throw Bad("end of text")
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                'N' -> lit("NaN", Double.NaN)
                'I' -> lit("Infinity", Double.POSITIVE_INFINITY)
                else -> if (c == '-' || c in '0'..'9') num() else throw Bad("unexpected '$c' at $i")
            }
        }
        fun lit(word: String, v: Any?): Any? {
            if (!s.startsWith(word, i)) throw Bad("bad literal at $i")
            i += word.length
            return v
        }
        fun num(): Any {
            if (s.startsWith("-Infinity", i)) { i += 9; return Double.NEGATIVE_INFINITY }
            val st = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i] in '0'..'9' || s[i] in ".eE+-")) i++
            return s.substring(st, i).toDoubleOrNull() ?: throw Bad("bad number at $st")
        }
        fun str(): String {
            i++ // opening quote
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) throw Bad("open string")
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) throw Bad("open escape")
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw Bad("short \\u")
                                sb.append((s.substring(i, i + 4).toIntOrNull(16) ?: throw Bad("bad \\u")).toChar())
                                i += 4
                            }
                            else -> throw Bad("bad escape")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }
        fun arr(depth: Int): List<Any?> {
            i++
            val out = ArrayList<Any?>()
            ws()
            if (i < s.length && s[i] == ']') { i++; return out }
            while (true) {
                ws()
                out.add(value(depth + 1))
                ws()
                if (i >= s.length) throw Bad("open array")
                if (s[i] == ',') { i++; continue }
                if (s[i] == ']') { i++; return out }
                throw Bad("bad array at $i")
            }
        }
        fun obj(depth: Int): Map<String, Any?> {
            i++
            val out = LinkedHashMap<String, Any?>()
            ws()
            if (i < s.length && s[i] == '}') { i++; return out }
            while (true) {
                ws()
                if (i >= s.length || s[i] != '"') throw Bad("object key expected at $i")
                val k = str()
                ws()
                if (i >= s.length || s[i] != ':') throw Bad("':' expected at $i")
                i++
                ws()
                out[k] = value(depth + 1)
                ws()
                if (i >= s.length) throw Bad("open object")
                if (s[i] == ',') { i++; continue }
                if (s[i] == '}') { i++; return out }
                throw Bad("bad object at $i")
            }
        }
    }
}
