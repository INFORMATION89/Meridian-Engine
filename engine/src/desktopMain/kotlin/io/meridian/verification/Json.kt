package io.meridian.verification

/** A tiny JSON reader for the committed sample files (no new dependency): objects, arrays, strings, numbers, null. */
internal object Json {
    fun parse(text: String): Any? = Reader(text).run { skip(); val v = value(); skip(); check(i == s.length) { "Trailing JSON text" }; v }

    private class Reader(val s: String) {
        var i = 0

        fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }

        fun value(): Any? {
            skip()
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                'n' -> { i += 4; null }
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                else -> if (c == '-' || c.isDigit()) num() else error("Unexpected '$c' at $i")
            }
        }

        fun obj(): Map<String, Any?> {
            val out = linkedMapOf<String, Any?>()
            i++; skip()
            if (s[i] == '}') { i++; return out }
            while (true) {
                skip(); val key = str(); skip(); check(s[i++] == ':'); out[key] = value(); skip()
                when (s[i++]) { ',' -> continue; '}' -> return out; else -> error("Bad object at $i") }
            }
        }

        fun arr(): List<Any?> {
            val out = mutableListOf<Any?>()
            i++; skip()
            if (s[i] == ']') { i++; return out }
            while (true) {
                out += value(); skip()
                when (s[i++]) { ',' -> continue; ']' -> return out; else -> error("Bad array at $i") }
            }
        }

        fun str(): String {
            check(s[i++] == '"')
            val sb = StringBuilder()
            while (s[i] != '"') {
                if (s[i] == '\\') { i++; sb.append(if (s[i] == 'n') '\n' else s[i]) } else sb.append(s[i])
                i++
            }
            i++
            return sb.toString()
        }

        fun num(): Number {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(start, i).toDouble()
        }
    }
}
