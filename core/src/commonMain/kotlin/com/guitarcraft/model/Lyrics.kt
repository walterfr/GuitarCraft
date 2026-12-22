package com.guitarcraft.model

private val SYLLABLE_BREAK = Regex("[ \\t\\u000B\\u000C]|[\\r\\n]+")
private val WORD_PART = Regex("[^-]+-?|-")

/**
 * Splits lyrics text into syllables, one for each beat. A blank and a run of line breaks end a syllable (a no-break
 * space does not), so each further blank makes an empty one: a beat without a syllable. A syllable also ends after
 * each '-' (hyphen kept, marking a word continuing).
 */
fun lyricSyllables(text: String): List<String> =
    text.split(SYLLABLE_BREAK)
        .flatMap { word -> WORD_PART.findAll(word).map { it.value }.toList().ifEmpty { listOf("") } }
        .dropLastWhile { it.isEmpty() }

/** The text that [lyricSyllables] splits into these syllables; white space inside one becomes a no-break space. */
fun lyricText(syllables: List<String>): String = buildString {
    syllables.forEachIndexed { i, syllable ->
        append(syllable.replace(Regex("\\s+"), "\u00A0"))
        if (!syllable.endsWith("-") || syllables.getOrNull(i + 1).isNullOrEmpty()) append(' ')
    }
}.trimEnd(' ')

/** Maps (barIndex, beatIndex in voice 1) -> syllable; syllables attach to successive non-rest beats from [LyricLine.startBar]. */
fun lyricSyllablesByBeat(track: Track, line: LyricLine): Map<Pair<Int, Int>, String> {
    val syllables = lyricSyllables(line.text).iterator()
    val out = LinkedHashMap<Pair<Int, Int>, String>()
    for (at in sungBeats(track, line.startBar)) {
        if (!syllables.hasNext()) break
        val syllable = syllables.next()
        if (syllable.isNotEmpty()) out[at] = syllable
    }
    return out
}

/** The line that puts these syllables on these beats: the inverse of [lyricSyllablesByBeat]. */
fun lyricLine(track: Track, byBeat: Map<Pair<Int, Int>, String>): LyricLine {
    val startBar = byBeat.keys.minOfOrNull { it.first } ?: 0
    return LyricLine(startBar, lyricText(sungBeats(track, startBar).map { byBeat[it].orEmpty() }.toList()))
}

private fun sungBeats(track: Track, startBar: Int): Sequence<Pair<Int, Int>> = sequence {
    for (barIdx in startBar.coerceAtLeast(0) until track.bars.size) {
        val beats = track.bars[barIdx].voices.firstOrNull()?.beats ?: continue
        for ((beatIdx, beat) in beats.withIndex()) {
            if (!beat.isRest && !beat.isEmpty && beat.notes.isNotEmpty()) yield(barIdx to beatIdx)
        }
    }
}
