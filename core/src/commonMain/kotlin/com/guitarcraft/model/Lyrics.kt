package com.guitarcraft.model

/** Splits lyrics text into syllables: on whitespace, and after each '-' (hyphen kept, marking a word continuing). */
fun lyricSyllables(text: String): List<String> =
    text.split(Regex("""\s+""")).filter { it.isNotEmpty() }.flatMap { word ->
        Regex("[^-]+-?|-").findAll(word).map { it.value }.toList()
    }

/** Maps (barIndex, beatIndex in voice 1) -> syllable; syllables attach to successive non-rest beats from [LyricLine.startBar]. */
fun lyricSyllablesByBeat(track: Track, line: LyricLine): Map<Pair<Int, Int>, String> {
    val syllables = lyricSyllables(line.text).iterator()
    val out = LinkedHashMap<Pair<Int, Int>, String>()
    for (barIdx in line.startBar.coerceAtLeast(0) until track.bars.size) {
        val beats = track.bars[barIdx].voices.firstOrNull()?.beats ?: continue
        for ((beatIdx, beat) in beats.withIndex()) {
            if (beat.isRest || beat.isEmpty || beat.notes.isEmpty()) continue
            if (!syllables.hasNext()) return out
            out[barIdx to beatIdx] = syllables.next()
        }
    }
    return out
}
