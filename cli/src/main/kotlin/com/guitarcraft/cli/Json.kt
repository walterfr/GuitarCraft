package com.guitarcraft.cli

import com.guitarcraft.io.json.*

/** Minimal JSON encoder for Map/List/String/Number/Boolean/null and parsed [JsonValue]s. */
fun encodeJson(v: Any?): String = StringBuilder().also { enc(v, it) }.toString()

private fun enc(v: Any?, sb: StringBuilder) {
    when (v) {
        null, JsonNull -> sb.append("null")
        is String -> str(v, sb)
        is JsonString -> str(v.value, sb)
        is JsonNumber -> sb.append(v.raw)
        is JsonBool -> sb.append(v.value)
        is Boolean, is Int, is Long -> sb.append(v)
        is Double -> sb.append(if (v.isFinite()) v.toString() else "null")
        is Map<*, *> -> {
            sb.append('{')
            v.entries.forEachIndexed { i, e ->
                if (i > 0) sb.append(',')
                str(e.key.toString(), sb); sb.append(':'); enc(e.value, sb)
            }
            sb.append('}')
        }
        is JsonObject -> enc(v.fields, sb)
        is Iterable<*> -> {
            sb.append('[')
            v.forEachIndexed { i, x -> if (i > 0) sb.append(','); enc(x, sb) }
            sb.append(']')
        }
        is JsonArray -> enc(v.items, sb)
        else -> str(v.toString(), sb)
    }
}

private fun str(s: String, sb: StringBuilder) {
    sb.append('"')
    for (c in s) when {
        c == '"' -> sb.append("\\\"")
        c == '\\' -> sb.append("\\\\")
        c == '\n' -> sb.append("\\n")
        c == '\r' -> sb.append("\\r")
        c == '\t' -> sb.append("\\t")
        c < ' ' -> sb.append("\\u%04x".format(c.code))
        else -> sb.append(c)
    }
    sb.append('"')
}
