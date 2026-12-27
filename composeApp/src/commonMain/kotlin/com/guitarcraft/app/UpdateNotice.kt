package com.guitarcraft.app

import com.guitarcraft.io.json.SimpleJsonParser

/**
 * The newest release with an APK in GitHub's release list [json] that is newer than [running], or `null`.
 * Only a pre-release is offered pre-releases; a local build (`-dev`) is offered nothing.
 */
fun newerAndroidRelease(json: String, running: String): String? {
    val current = AppVersion.parse(running) ?: return null
    if (current.pre == listOf("dev")) return null
    return SimpleJsonParser.parse(json).asArray()?.items.orEmpty()
        .asSequence()
        .filter { it.field("draft")?.asBool() != true }
        .filter { current.pre.isNotEmpty() || it.field("prerelease")?.asBool() != true }
        .filter { release ->
            release.field("assets")?.asArray()?.items.orEmpty().any { it.field("name")?.asString()?.endsWith(".apk") == true }
        }
        .mapNotNull { it.field("tag_name")?.asString()?.let(AppVersion::parse) }
        .filter { it > current && (current.pre.isNotEmpty() || it.pre.isEmpty()) }
        .maxOrNull()
        ?.toString()
}

/** A semantic version. Parsing takes only plain characters, so its text is safe in a link. */
private class AppVersion(val core: List<Int>, val pre: List<String>) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int {
        core.zip(other.core).forEach { (a, b) -> if (a != b) return a.compareTo(b) }
        if (pre.isEmpty() || other.pre.isEmpty()) return other.pre.size.compareTo(pre.size)
        pre.zip(other.pre).forEach { (a, b) ->
            val (x, y) = a.toIntOrNull() to b.toIntOrNull()
            val order = when {
                x != null && y != null -> x.compareTo(y)
                x != null -> -1
                y != null -> 1
                else -> a.compareTo(b)
            }
            if (order != 0) return order
        }
        return pre.size.compareTo(other.pre.size)
    }

    override fun toString(): String = core.joinToString(".") + if (pre.isEmpty()) "" else "-" + pre.joinToString(".")

    companion object {
        private val PATTERN = Regex("""v?(\d{1,6})\.(\d{1,6})\.(\d{1,6})(?:-([0-9A-Za-z.-]{1,40}))?""")

        fun parse(text: String): AppVersion? {
            val (major, minor, patch, pre) = PATTERN.matchEntire(text)?.destructured ?: return null
            return AppVersion(listOf(major, minor, patch).map(String::toInt), if (pre.isEmpty()) emptyList() else pre.split('.'))
        }
    }
}
