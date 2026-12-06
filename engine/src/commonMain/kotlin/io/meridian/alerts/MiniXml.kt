package io.meridian.alerts

internal class XmlFormatException(message: String) : Exception(message)

internal class XmlNode(
    /** Local name, without any namespace prefix. */
    val name: String,
    val attributes: Map<String, String>,
    val children: List<XmlNode>,
    val text: String,
) {
    fun child(name: String): XmlNode? = children.firstOrNull { it.name == name }
    fun all(name: String): List<XmlNode> = children.filter { it.name == name }
    fun textOf(name: String): String? = child(name)?.text?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * A small, strict XML reader for untrusted feeds. It never resolves external or declared
 * entities and rejects DOCTYPE, so it cannot be made to expand or fetch anything.
 */
internal object MiniXml {
    private const val MAX_DEPTH = 32
    private const val MAX_NODES = 20_000
    private const val MAX_ENTITY_LENGTH = 10
    private const val HEX_RADIX = 16
    private val NAMED_ENTITIES = mapOf("amp" to '&', "lt" to '<', "gt" to '>', "quot" to '"', "apos" to '\'')

    fun parse(input: String): XmlNode = Reader(input).parseDocument()

    private class Reader(private val s: String) {
        private var i = 0
        private var nodes = 0

        fun parseDocument(): XmlNode {
            if (s.startsWith("﻿")) i = 1
            skipMisc()
            val root = parseElement(0)
            skipMisc()
            if (i != s.length) fail("Content after the root element.")
            return root
        }

        private fun fail(message: String): Nothing = throw XmlFormatException(message)

        private fun skipMisc() {
            do {
                skipSpace()
            } while (skipNonContent())
            if (s.startsWith("<!DOCTYPE", i) || s.startsWith("<!ENTITY", i)) fail("DTDs are not accepted.")
        }

        /** Skips a processing instruction or comment at the cursor; false when neither starts here. */
        private fun skipNonContent(): Boolean {
            i = when {
                s.startsWith("<?", i) -> indexAfter("?>")
                s.startsWith("<!--", i) -> indexAfter("-->")
                else -> return false
            }
            return true
        }

        private fun indexAfter(end: String): Int {
            val at = s.indexOf(end, i)
            if (at < 0) fail("Unterminated markup.")
            return at + end.length
        }

        private fun skipSpace() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun at(c: Char) = i < s.length && s[i] == c

        private fun parseElement(depth: Int): XmlNode {
            if (depth > MAX_DEPTH || ++nodes > MAX_NODES) fail("Document too deep or too large.")
            if (!at('<')) fail("Expected an element.")
            i++
            val name = localName(readName())
            val attributes = readAttributes()
            if (at('/')) return emptyElement(name, attributes)
            i++
            return readContent(name, attributes, depth)
        }

        private fun emptyElement(name: String, attributes: Map<String, String>): XmlNode {
            if (!s.startsWith("/>", i)) fail("Malformed empty element.")
            i += 2
            return XmlNode(name, attributes, emptyList(), "")
        }

        /** Reads attributes up to the end of the start tag, leaving the cursor on `/` or `>`. */
        private fun readAttributes(): Map<String, String> {
            val attributes = linkedMapOf<String, String>()
            while (true) {
                skipSpace()
                if (i >= s.length) fail("Unterminated tag.")
                if (atEndOfTag()) return attributes
                val key = localName(readName())
                skipSpace()
                if (!at('=')) fail("Expected '='.")
                i++
                skipSpace()
                attributes[key] = readQuoted()
            }
        }

        private fun atEndOfTag() = at('/') || at('>')

        private fun readQuoted(): String {
            if (!(at('"') || at('\''))) fail("Expected a quoted value.")
            val quote = s[i++]
            val end = s.indexOf(quote, i)
            if (end < 0) fail("Unterminated attribute.")
            return decode(s.substring(i, end)).also { i = end + 1 }
        }

        private fun readContent(name: String, attributes: Map<String, String>, depth: Int): XmlNode {
            val children = mutableListOf<XmlNode>()
            val text = StringBuilder()
            while (true) {
                if (i >= s.length) fail("Unterminated element.")
                if (s.startsWith("</", i)) {
                    closeTag(name)
                    return XmlNode(name, attributes, children, text.toString())
                }
                readMarkup(text, children, depth)
            }
        }

        private fun readMarkup(text: StringBuilder, children: MutableList<XmlNode>, depth: Int) {
            when {
                s[i] != '<' -> readText(text)
                s.startsWith("<!", i) || s.startsWith("<?", i) -> readSpecial(text)
                else -> children += parseElement(depth + 1)
            }
        }

        /** A comment, processing instruction or CDATA section; any other `<!` markup is a DTD. */
        private fun readSpecial(text: StringBuilder) {
            when {
                skipNonContent() -> Unit
                s.startsWith("<![CDATA[", i) -> readCdata(text)
                else -> fail("DTDs are not accepted.")
            }
        }

        private fun readText(text: StringBuilder) {
            val end = s.indexOf('<', i).let { if (it < 0) s.length else it }
            text.append(decode(s.substring(i, end)))
            i = end
        }

        private fun readCdata(text: StringBuilder) {
            val end = s.indexOf("]]>", i)
            if (end < 0) fail("Unterminated CDATA.")
            text.append(s, i + "<![CDATA[".length, end)
            i = end + "]]>".length
        }

        private fun closeTag(name: String) {
            i += 2
            val closing = localName(readName())
            skipSpace()
            if (!at('>')) fail("Malformed closing tag.")
            i++
            if (closing != name) fail("Mismatched closing tag.")
        }

        private fun readName(): String {
            val start = i
            while (i < s.length && isNameChar(s[i])) i++
            if (i == start) fail("Expected a name.")
            return s.substring(start, i)
        }

        private fun isNameChar(c: Char) = c.isLetterOrDigit() || c in "_-.:"

        private fun localName(qualified: String): String = qualified.substringAfter(':')

        private fun decode(raw: String): String {
            if ('&' !in raw) return raw
            val out = StringBuilder()
            var k = 0
            while (true) {
                val amp = raw.indexOf('&', k)
                if (amp < 0) return out.append(raw, k, raw.length).toString()
                out.append(raw, k, amp)
                val semi = entityEnd(raw, amp)
                appendEntity(out, raw.substring(amp + 1, semi))
                k = semi + 1
            }
        }

        private fun entityEnd(raw: String, amp: Int): Int {
            val semi = raw.indexOf(';', amp)
            if (semi < 0 || semi - amp > MAX_ENTITY_LENGTH) fail("Bad entity.")
            return semi
        }

        private fun appendEntity(out: StringBuilder, ref: String) {
            val named = NAMED_ENTITIES[ref]
            if (named != null) out.append(named) else appendCodePoint(out, codePoint(ref))
        }

        private fun codePoint(ref: String): Int = when {
            ref.startsWith("#x", ignoreCase = true) -> ref.drop(2).toIntOrNull(HEX_RADIX)
            ref.startsWith("#") -> ref.drop(1).toIntOrNull()
            else -> null
        } ?: fail("Unknown entity.")

        // UTF-16 surrogate-pair arithmetic; the numbers are the Unicode definition and read best inline.
        @Suppress("MagicNumber")
        private fun appendCodePoint(out: StringBuilder, code: Int) {
            if (code !in 1..0x10FFFF || code in 0xD800..0xDFFF) fail("Bad character reference.")
            if (code <= 0xFFFF) {
                out.append(code.toChar())
            } else {
                val v = code - 0x10000
                out.append((0xD800 + (v shr 10)).toChar()).append((0xDC00 + (v and 0x3FF)).toChar())
            }
        }
    }
}
