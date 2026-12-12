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
            while (true) {
                skipSpace()
                when {
                    s.startsWith("<?", i) -> i = indexAfter("?>")
                    s.startsWith("<!--", i) -> i = indexAfter("-->")
                    s.startsWith("<!DOCTYPE", i) || s.startsWith("<!ENTITY", i) -> fail("DTDs are not accepted.")
                    else -> return
                }
            }
        }

        private fun indexAfter(end: String): Int {
            val at = s.indexOf(end, i)
            if (at < 0) fail("Unterminated markup.")
            return at + end.length
        }

        private fun skipSpace() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        @Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth", "ComplexCondition", "MagicNumber") // One flat state loop.
        private fun parseElement(depth: Int): XmlNode {
            if (depth > MAX_DEPTH || ++nodes > MAX_NODES) fail("Document too deep or too large.")
            if (i >= s.length || s[i] != '<') fail("Expected an element.")
            i++
            val name = localName(readName())
            val attributes = linkedMapOf<String, String>()
            while (true) {
                skipSpace()
                if (i >= s.length) fail("Unterminated tag.")
                if (s[i] == '/' || s[i] == '>') break
                val key = localName(readName())
                skipSpace()
                if (i >= s.length || s[i] != '=') fail("Expected '='.")
                i++
                skipSpace()
                if (i >= s.length || (s[i] != '"' && s[i] != '\'')) fail("Expected a quoted value.")
                val quote = s[i++]
                val end = s.indexOf(quote, i)
                if (end < 0) fail("Unterminated attribute.")
                attributes[key] = decode(s.substring(i, end))
                i = end + 1
            }
            if (s[i] == '/') {
                if (!s.startsWith("/>", i)) fail("Malformed empty element.")
                i += 2
                return XmlNode(name, attributes, emptyList(), "")
            }
            i++
            val children = mutableListOf<XmlNode>()
            val text = StringBuilder()
            while (true) {
                if (i >= s.length) fail("Unterminated element.")
                if (s[i] != '<') {
                    val end = s.indexOf('<', i).let { if (it < 0) s.length else it }
                    text.append(decode(s.substring(i, end)))
                    i = end
                    continue
                }
                when {
                    s.startsWith("</", i) -> {
                        i += 2
                        val closing = localName(readName())
                        skipSpace()
                        if (i >= s.length || s[i] != '>') fail("Malformed closing tag.")
                        i++
                        if (closing != name) fail("Mismatched closing tag.")
                        return XmlNode(name, attributes, children, text.toString())
                    }
                    s.startsWith("<!--", i) -> i = indexAfter("-->")
                    s.startsWith("<![CDATA[", i) -> {
                        val end = s.indexOf("]]>", i)
                        if (end < 0) fail("Unterminated CDATA.")
                        text.append(s, i + 9, end)
                        i = end + 3
                    }
                    s.startsWith("<?", i) -> i = indexAfter("?>")
                    s.startsWith("<!", i) -> fail("DTDs are not accepted.")
                    else -> children += parseElement(depth + 1)
                }
            }
        }

        @Suppress("ComplexCondition") // One character-class test.
        private fun readName(): String {
            val start = i
            while (i < s.length && (s[i].isLetterOrDigit() || s[i] in "_-.:")) i++
            if (i == start) fail("Expected a name.")
            return s.substring(start, i)
        }

        private fun localName(qualified: String): String = qualified.substringAfter(':')

        @Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth", "MagicNumber") // UTF-16 entity arithmetic.
        private fun decode(raw: String): String {
            if ('&' !in raw) return raw
            val out = StringBuilder()
            var k = 0
            while (k < raw.length) {
                val c = raw[k]
                if (c != '&') {
                    out.append(c)
                    k++
                    continue
                }
                val semi = raw.indexOf(';', k)
                if (semi < 0 || semi - k > 10) fail("Bad entity.")
                when (val ref = raw.substring(k + 1, semi)) {
                    "amp" -> out.append('&')
                    "lt" -> out.append('<')
                    "gt" -> out.append('>')
                    "quot" -> out.append('"')
                    "apos" -> out.append('\'')
                    else -> {
                        val code = when {
                            ref.startsWith("#x") || ref.startsWith("#X") -> ref.drop(2).toIntOrNull(16)
                            ref.startsWith("#") -> ref.drop(1).toIntOrNull()
                            else -> null
                        } ?: fail("Unknown entity.")
                        if (code !in 1..0x10FFFF || code in 0xD800..0xDFFF) fail("Bad character reference.")
                        if (code <= 0xFFFF) {
                            out.append(code.toChar())
                        } else {
                            val v = code - 0x10000
                            out.append((0xD800 + (v shr 10)).toChar()).append((0xDC00 + (v and 0x3FF)).toChar())
                        }
                    }
                }
                k = semi + 1
            }
            return out.toString()
        }
    }
}
