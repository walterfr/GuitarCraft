package com.guitarcraft.model

import kotlin.test.Test
import kotlin.test.assertEquals

class LyricsTest {
    private fun beat(rest: Boolean = false) =
        Beat(isRest = rest, notes = if (rest) emptyList() else listOf(Note(string = 1, fret = 0)))

    @Test
    fun syllablesAttachToNonRestBeatsFromStartBar() {
        val bars = listOf(
            Bar(0, listOf(Voice(listOf(beat(), beat())))),
            Bar(1, listOf(Voice(listOf(beat(rest = true), beat(), beat())))),
        )
        val track = Track(0, "T", false, listOf(64), bars = bars)
        assertEquals(listOf("Hel-", "lo", "world"), lyricSyllables("Hel-lo world"))
        assertEquals(
            mapOf((1 to 1) to "a-", (1 to 2) to "b"),
            lyricSyllablesByBeat(track, LyricLine(1, "a-b extra")),
        )
        assertEquals(4, lyricSyllablesByBeat(track, LyricLine(0, "x y z w")).size)
        assertEquals(mapOf((0 to 1) to "a-", (1 to 2) to "b"), lyricSyllablesByBeat(track, LyricLine(0, " a-  b")))
        for (line in listOf(LyricLine(0, " a-  b"), LyricLine(1, "a-b"), LyricLine(0, "x-y  z"))) {
            assertEquals(line, lyricLine(track, lyricSyllablesByBeat(track, line)))
        }
    }

    /** As the beats of a Guitar Pro 6 file hold them: a run of line breaks is one separator, every blank is one. */
    @Test
    fun eachBlankBeyondTheFirstSkipsABeat() {
        assertEquals(listOf("a", "", "b", "c-", "", "", "d"), lyricSyllables("a  b\r\n\r\nc-   d \n\n"))
        assertEquals(listOf("a", "", "b"), lyricSyllables("a \nb"))
        assertEquals(listOf("", "", "my\u00A0joy"), lyricSyllables("  my\u00A0joy"))
        assertEquals(emptyList(), lyricSyllables(" \n "))
    }
}
