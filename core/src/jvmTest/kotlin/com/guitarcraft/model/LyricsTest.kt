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
        assertEquals(listOf("Hel-", "lo", "world"), lyricSyllables("Hel-lo  world"))
        assertEquals(
            mapOf((1 to 1) to "a-", (1 to 2) to "b"),
            lyricSyllablesByBeat(track, LyricLine(1, "a-b extra")),
        )
        assertEquals(4, lyricSyllablesByBeat(track, LyricLine(0, "x y z w")).size)
    }
}
