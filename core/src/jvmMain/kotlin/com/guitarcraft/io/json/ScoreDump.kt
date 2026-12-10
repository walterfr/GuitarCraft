package com.guitarcraft.io.json

import com.guitarcraft.model.Score
import java.lang.reflect.Modifier
import java.util.Locale

/**
 * Canonical JSON of a parsed [Score]: the reference output another implementation must reproduce
 * (format rules in fixtures/dumps/README.md). Reflects over the model classes so a new field can't be forgotten.
 */
fun dumpScore(score: Score): String = StringBuilder().also { dump(score, it) }.append('\n').toString()

private fun dump(v: Any?, sb: StringBuilder) {
    when (v) {
        null, is Boolean, is Int, is Long -> sb.append(v)
        is Float, is Double -> sb.append("%.4f".format(Locale.ROOT, v))
        is String -> dumpString(v, sb)
        is Enum<*> -> dumpString(v.name, sb)
        // Sets have no order: sort the names.
        is Set<*> -> dump(v.map { (it as Enum<*>).name }.sorted(), sb)
        is List<*> -> {
            sb.append('[')
            v.forEachIndexed { i, x ->
                if (i > 0) sb.append(',')
                // One object per line, so a difference shows up as a few lines of diff.
                if (x != null && isModel(x)) sb.append('\n')
                dump(x, sb)
            }
            sb.append(']')
        }
        else -> {
            check(isModel(v)) { "No canonical form for ${v.javaClass.name}" }
            sb.append('{')
            v.javaClass.declaredFields
                .filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
                .sortedBy { it.name }
                .forEachIndexed { i, f ->
                    if (i > 0) sb.append(',')
                    dumpString(f.name, sb)
                    sb.append(':')
                    f.isAccessible = true
                    dump(f.get(v), sb)
                }
            sb.append('}')
        }
    }
}

private fun isModel(v: Any) = v !is Enum<*> && v.javaClass.name.startsWith("com.guitarcraft.model.")

private fun dumpString(s: String, sb: StringBuilder) {
    sb.append('"')
    for (c in s) when {
        c == '"' || c == '\\' -> sb.append('\\').append(c)
        c < ' ' -> sb.append("\\u%04x".format(Locale.ROOT, c.code))
        else -> sb.append(c)
    }
    sb.append('"')
}
