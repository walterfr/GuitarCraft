package com.guitarcraft.io.json

/**
 * Pure-Kotlin JSON AST node hierarchy.
 */
sealed class JsonValue {
    open fun asObject(): JsonObject? = null
    open fun asArray(): JsonArray? = null
    open fun asString(): String? = null
    open fun asInt(): Int? = null
    open fun asLong(): Long? = null
    open fun asDouble(): Double? = null
    open fun asBool(): Boolean? = null
    open fun field(name: String): JsonValue? = null
}

data class JsonObject(val fields: Map<String, JsonValue>) : JsonValue() {
    override fun asObject(): JsonObject = this
    override fun field(name: String): JsonValue? = fields[name]
    operator fun get(name: String): JsonValue? = fields[name]
}

data class JsonArray(val items: List<JsonValue>) : JsonValue() {
    override fun asArray(): JsonArray = this
    operator fun get(index: Int): JsonValue? = items.getOrNull(index)
}

data class JsonString(val value: String) : JsonValue() {
    override fun asString(): String = value
}

data class JsonNumber(val raw: String) : JsonValue() {
    override fun asDouble(): Double? = raw.toDoubleOrNull()

    override fun asLong(): Long? =
        raw.toLongOrNull() ?: raw.toDoubleOrNull()?.let { d ->
            if (d.isFinite() && d >= Long.MIN_VALUE.toDouble() && d <= Long.MAX_VALUE.toDouble()) {
                d.toLong()
            } else {
                null
            }
        }

    override fun asInt(): Int? =
        raw.toIntOrNull() ?: raw.toDoubleOrNull()?.let { d ->
            if (d.isFinite() && d >= Int.MIN_VALUE.toDouble() && d <= Int.MAX_VALUE.toDouble()) {
                d.toInt()
            } else {
                null
            }
        }
}

data class JsonBool(val value: Boolean) : JsonValue() {
    override fun asBool(): Boolean = value
}

data object JsonNull : JsonValue()

/**
 * RFC 8259 compliant pure-Kotlin recursive-descent JSON parser.
 * Strips an optional UTF-8 BOM and reports line/column on syntax errors.
 */
object SimpleJsonParser {
    fun parse(bytes: ByteArray): JsonValue = parse(bytes.decodeToString())

    fun parse(json: String): JsonValue {
        val clean = if (json.startsWith('\uFEFF')) json.substring(1) else json
        return Parser(clean).parseDocument()
    }

    private class Parser(private val src: String) {
        private var pos = 0
        private var line = 1
        private var col = 1

        fun parseDocument(): JsonValue {
            skipWhitespace()
            if (pos >= src.length) {
                fail("Empty JSON input")
            }
            val value = parseValue()
            skipWhitespace()
            if (pos < src.length) {
                fail("Unexpected trailing character '${src[pos]}'")
            }
            return value
        }

        private fun parseValue(): JsonValue {
            if (pos >= src.length) fail("Unexpected end of JSON input")
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonString(parseString())
                't' -> parseLiteral("true", JsonBool(true))
                'f' -> parseLiteral("false", JsonBool(false))
                'n' -> parseLiteral("null", JsonNull)
                '-', in '0'..'9' -> parseNumber()
                else -> fail("Unexpected character '${src[pos]}'")
            }
        }

        private fun parseObject(): JsonObject {
            advance() // '{'
            skipWhitespace()
            if (pos < src.length && src[pos] == '}') {
                advance()
                return JsonObject(emptyMap())
            }
            val fields = LinkedHashMap<String, JsonValue>()
            while (true) {
                if (pos >= src.length || src[pos] != '"') {
                    fail("Expected string key in object")
                }
                val key = parseString()
                skipWhitespace()
                if (pos >= src.length || src[pos] != ':') {
                    fail("Expected ':' after object key '$key'")
                }
                advance() // ':'
                skipWhitespace()
                fields[key] = parseValue()
                skipWhitespace()
                if (pos >= src.length) fail("Unterminated object")
                when (src[pos]) {
                    ',' -> {
                        advance()
                        skipWhitespace()
                    }
                    '}' -> {
                        advance()
                        return JsonObject(fields)
                    }
                    else -> fail("Expected ',' or '}' in object, found '${src[pos]}'")
                }
            }
        }

        private fun parseArray(): JsonArray {
            advance() // '['
            skipWhitespace()
            if (pos < src.length && src[pos] == ']') {
                advance()
                return JsonArray(emptyList())
            }
            val items = ArrayList<JsonValue>()
            while (true) {
                items.add(parseValue())
                skipWhitespace()
                if (pos >= src.length) fail("Unterminated array")
                when (src[pos]) {
                    ',' -> {
                        advance()
                        skipWhitespace()
                    }
                    ']' -> {
                        advance()
                        return JsonArray(items)
                    }
                    else -> fail("Expected ',' or ']' in array, found '${src[pos]}'")
                }
            }
        }

        private fun parseString(): String {
            advance() // opening '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos]
                when {
                    c == '"' -> {
                        advance()
                        return sb.toString()
                    }
                    c == '\\' -> {
                        advance()
                        if (pos >= src.length) fail("Unterminated escape sequence")
                        when (val esc = src[pos]) {
                            '"', '\\', '/' -> {
                                sb.append(esc)
                                advance()
                            }
                            'b' -> {
                                sb.append('\b')
                                advance()
                            }
                            'f' -> {
                                sb.append('\u000C')
                                advance()
                            }
                            'n' -> {
                                sb.append('\n')
                                advance()
                            }
                            'r' -> {
                                sb.append('\r')
                                advance()
                            }
                            't' -> {
                                sb.append('\t')
                                advance()
                            }
                            'u' -> {
                                advance()
                                sb.append(readUnicodeEscape())
                            }
                            else -> fail("Invalid escape sequence '\\$esc'")
                        }
                    }
                    c.code < 0x20 -> fail("Unescaped control character (0x${c.code.toString(16)}) in string")
                    else -> {
                        sb.append(c)
                        advance()
                    }
                }
            }
            fail("Unterminated string")
        }

        private fun readUnicodeEscape(): Char {
            if (pos + 4 > src.length) fail("Incomplete \\uXXXX escape sequence")
            var code = 0
            for (i in 0 until 4) {
                val ch = src[pos]
                val digit = when (ch) {
                    in '0'..'9' -> ch - '0'
                    in 'a'..'f' -> ch - 'a' + 10
                    in 'A'..'F' -> ch - 'A' + 10
                    else -> fail("Invalid hex digit '$ch' in \\uXXXX escape")
                }
                code = (code shl 4) or digit
                advance()
            }
            return code.toChar()
        }

        private fun parseNumber(): JsonNumber {
            val start = pos
            if (src[pos] == '-') {
                advance()
            }
            if (pos >= src.length) fail("Invalid number")
            if (src[pos] == '0') {
                advance()
                if (pos < src.length && src[pos] in '0'..'9') {
                    fail("Leading zeros are not allowed in JSON numbers")
                }
            } else if (src[pos] in '1'..'9') {
                while (pos < src.length && src[pos] in '0'..'9') {
                    advance()
                }
            } else {
                fail("Invalid number")
            }

            if (pos < src.length && src[pos] == '.') {
                advance()
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    fail("Expected digit after decimal point")
                }
                while (pos < src.length && src[pos] in '0'..'9') {
                    advance()
                }
            }

            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                advance()
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) {
                    advance()
                }
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    fail("Expected digit in exponent")
                }
                while (pos < src.length && src[pos] in '0'..'9') {
                    advance()
                }
            }

            return JsonNumber(src.substring(start, pos))
        }

        private fun <T : JsonValue> parseLiteral(expected: String, result: T): T {
            for (i in expected.indices) {
                if (pos >= src.length || src[pos] != expected[i]) {
                    fail("Expected '$expected'")
                }
                advance()
            }
            return result
        }

        private fun skipWhitespace() {
            while (pos < src.length) {
                when (src[pos]) {
                    ' ', '\t', '\n', '\r' -> advance()
                    else -> return
                }
            }
        }

        private fun advance() {
            if (src[pos] == '\n') {
                line++
                col = 1
            } else {
                col++
            }
            pos++
        }

        private fun fail(message: String): Nothing {
            throw IllegalArgumentException("$message at line $line, column $col")
        }
    }
}
