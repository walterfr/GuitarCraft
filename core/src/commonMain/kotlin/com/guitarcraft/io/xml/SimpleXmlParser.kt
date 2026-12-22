package com.guitarcraft.io.xml

data class XmlElement(
    val name: String,
    val attributes: Map<String, String> = emptyMap(),
    val children: List<XmlElement> = emptyList(),
    val text: String = "",
    /** [text] with the white space around it. */
    val rawText: String = text,
) {
    fun child(name: String): XmlElement? = children.firstOrNull { it.name == name }

    fun children(name: String): List<XmlElement> = children.filter { it.name == name }

    fun childText(name: String): String? = child(name)?.text

    fun attr(name: String): String? = attributes[name]
}

/**
 * Minimal pure-Kotlin XML DOM parser supporting UTF-8 BOM, PIs, comments,
 * CDATA sections, attributes, and numeric/named XML entities.
 */
object SimpleXmlParser {
    fun parse(xml: String): XmlElement {
        val parser = Parser(if (xml.startsWith('\uFEFF')) xml.substring(1) else xml)
        return parser.parseDocument()
    }

    private class Parser(private val src: String) {
        private var pos = 0

        fun parseDocument(): XmlElement {
            skipMisc()
            if (pos >= src.length || src[pos] != '<') {
                error("Expected root XML element at offset $pos")
            }
            return parseElement()
        }

        private fun skipMisc() {
            while (pos < src.length) {
                skipWhitespace()
                when {
                    src.startsWith("<?", pos) -> {
                        val end = src.indexOf("?>", pos + 2)
                        pos = if (end >= 0) end + 2 else src.length
                    }
                    src.startsWith("<!--", pos) -> {
                        val end = src.indexOf("-->", pos + 4)
                        pos = if (end >= 0) end + 3 else src.length
                    }
                    src.startsWith("<!DOCTYPE", pos, ignoreCase = true) -> {
                        skipDoctype()
                    }
                    else -> return
                }
            }
        }

        private fun skipDoctype() {
            pos += 9
            var depth = 1
            while (pos < src.length && depth > 0) {
                when (src[pos++]) {
                    '<' -> depth++
                    '>' -> depth--
                    '[' -> {
                        while (pos < src.length && src[pos] != ']') pos++
                        if (pos < src.length) pos++
                    }
                }
            }
        }

        private fun parseElement(): XmlElement {
            pos++ // consume '<'
            val tagName = readName()
            val attrs = mutableMapOf<String, String>()

            while (pos < src.length) {
                skipWhitespace()
                if (src.startsWith("/>", pos)) {
                    pos += 2
                    return XmlElement(name = tagName, attributes = attrs)
                }
                if (src[pos] == '>') {
                    pos++
                    break
                }
                val attrName = readName()
                skipWhitespace()
                var attrValue = ""
                if (pos < src.length && src[pos] == '=') {
                    pos++
                    skipWhitespace()
                    attrValue = readAttrValue()
                }
                attrs[attrName] = attrValue
            }

            val children = mutableListOf<XmlElement>()
            val textBuf = StringBuilder()

            while (pos < src.length) {
                if (src[pos] == '<') {
                    when {
                        src.startsWith("</", pos) -> {
                            pos += 2
                            readName()
                            skipWhitespace()
                            if (pos < src.length && src[pos] == '>') pos++
                            return XmlElement(
                                name = tagName,
                                attributes = attrs,
                                children = children,
                                text = textBuf.toString().trim(),
                                rawText = textBuf.toString(),
                            )
                        }
                        src.startsWith("<!--", pos) -> {
                            val end = src.indexOf("-->", pos + 4)
                            pos = if (end >= 0) end + 3 else src.length
                        }
                        src.startsWith("<![CDATA[", pos) -> {
                            val end = src.indexOf("]]>", pos + 9)
                            if (end >= 0) {
                                textBuf.append(src, pos + 9, end)
                                pos = end + 3
                            } else {
                                textBuf.append(src, pos + 9, src.length)
                                pos = src.length
                            }
                        }
                        src.startsWith("<?", pos) -> {
                            val end = src.indexOf("?>", pos + 2)
                            pos = if (end >= 0) end + 2 else src.length
                        }
                        else -> children.add(parseElement())
                    }
                } else {
                    val nextTag = src.indexOf('<', pos)
                    val end = if (nextTag >= 0) nextTag else src.length
                    textBuf.append(decodeEntities(src.substring(pos, end)))
                    pos = end
                }
            }

            return XmlElement(
                name = tagName,
                attributes = attrs,
                children = children,
                text = textBuf.toString().trim(),
                rawText = textBuf.toString(),
            )
        }

        private fun readName(): String {
            val start = pos
            while (pos < src.length) {
                val c = src[pos]
                if (c.isWhitespace() || c == '>' || c == '/' || c == '=') break
                pos++
            }
            return src.substring(start, pos)
        }

        private fun readAttrValue(): String {
            if (pos >= src.length) return ""
            val quote = src[pos]
            if (quote != '"' && quote != '\'') {
                val start = pos
                while (pos < src.length && !src[pos].isWhitespace() && src[pos] != '>') pos++
                return decodeEntities(src.substring(start, pos))
            }
            pos++
            val end = src.indexOf(quote, pos)
            if (end < 0) {
                val raw = src.substring(pos)
                pos = src.length
                return decodeEntities(raw)
            }
            val raw = src.substring(pos, end)
            pos = end + 1
            return decodeEntities(raw)
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }

    private fun decodeEntities(s: String): String {
        if ('&' !in s) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '&') {
                val semi = s.indexOf(';', i + 1)
                if (semi > i) {
                    val entity = s.substring(i + 1, semi)
                    val decoded = when {
                        entity == "amp" -> "&"
                        entity == "lt" -> "<"
                        entity == "gt" -> ">"
                        entity == "quot" -> "\""
                        entity == "apos" -> "'"
                        entity.startsWith("#x", ignoreCase = true) ->
                            entity.substring(2).toIntOrNull(16)?.toChar()?.toString()
                        entity.startsWith("#") ->
                            entity.substring(1).toIntOrNull()?.toChar()?.toString()
                        else -> null
                    }
                    if (decoded != null) {
                        sb.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(s[i++])
        }
        return sb.toString()
    }
}
