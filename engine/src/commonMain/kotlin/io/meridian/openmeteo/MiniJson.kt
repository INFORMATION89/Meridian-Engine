package io.meridian.openmeteo

/** Thrown for any malformed JSON. Carries no part of the input, so no source text can leak. */
internal class JsonFormatException : Exception("Malformed JSON.")

/**
 * A small JSON reader (objects, arrays, strings, numbers, booleans, null) so the adapter needs
 * no serialization dependency. Numbers are Doubles. Nesting and size are bounded.
 */
internal object MiniJson {
    private const val MAX_DEPTH = 8

    fun parse(text: String): Any? {
        val reader = Reader(text)
        try {
            reader.skip()
            val value = reader.value(0)
            reader.skip()
            if (reader.i != text.length) throw JsonFormatException()
            return value
        } catch (failure: JsonFormatException) {
            throw failure
        } catch (failure: Exception) {
            // Index and number-format errors from malformed input.
            throw JsonFormatException()
        }
    }

    private class Reader(val s: String) {
        var i = 0

        fun skip() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++
        }

        fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw JsonFormatException()
            skip()
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                'n' -> literal("null", null)
                't' -> literal("true", true)
                'f' -> literal("false", false)
                else -> if (c == '-' || c in '0'..'9') num() else throw JsonFormatException()
            }
        }

        private fun literal(word: String, result: Any?): Any? {
            if (!s.startsWith(word, i)) throw JsonFormatException()
            i += word.length
            return result
        }

        private fun obj(depth: Int): Map<String, Any?> {
            val out = linkedMapOf<String, Any?>()
            i++
            skip()
            if (s[i] == '}') { i++; return out }
            while (true) {
                skip()
                val key = str()
                skip()
                if (s[i++] != ':') throw JsonFormatException()
                out[key] = value(depth + 1)
                skip()
                when (s[i++]) {
                    ',' -> continue
                    '}' -> return out
                    else -> throw JsonFormatException()
                }
            }
        }

        private fun arr(depth: Int): List<Any?> {
            val out = mutableListOf<Any?>()
            i++
            skip()
            if (s[i] == ']') { i++; return out }
            while (true) {
                out += value(depth + 1)
                skip()
                when (s[i++]) {
                    ',' -> continue
                    ']' -> return out
                    else -> throw JsonFormatException()
                }
            }
        }

        private fun str(): String {
            if (s[i++] != '"') throw JsonFormatException()
            val sb = StringBuilder()
            while (s[i] != '"') {
                val c = s[i]
                if (c == '\\') {
                    i++
                    when (val e = s[i]) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        '"', '\\', '/' -> sb.append(e)
                        'u' -> {
                            sb.append(s.substring(i + 1, i + 5).toInt(16).toChar())
                            i += 4
                        }
                        else -> throw JsonFormatException()
                    }
                } else {
                    sb.append(c)
                }
                i++
            }
            i++
            return sb.toString()
        }

        private fun num(): Double {
            val start = i
            while (i < s.length && (s[i] in '0'..'9' || s[i] == '-' || s[i] == '+' || s[i] == '.' || s[i] == 'e' || s[i] == 'E')) i++
            return s.substring(start, i).toDouble()
        }
    }
}
