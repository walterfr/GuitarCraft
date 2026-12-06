package com.guitarcraft.layout

import kotlin.test.Test
import kotlin.test.assertEquals

class PercussionMapTest {
    @Test
    fun mapsStandardKitPiecesAndFallback() {
        val kick = PercussionMap.pieceForMidi(36)
        assertEquals(PercussionNoteHead.NORMAL, kick.noteHead)
        assertEquals(-3, kick.staffStep)

        val snare = PercussionMap.pieceForMidi(38)
        assertEquals(PercussionNoteHead.NORMAL, snare.noteHead)
        assertEquals(1, snare.staffStep)

        val closedHh = PercussionMap.pieceForMidi(42)
        assertEquals(PercussionNoteHead.CROSS, closedHh.noteHead)
        assertEquals(5, closedHh.staffStep)

        val openHh = PercussionMap.pieceForMidi(46)
        assertEquals(PercussionNoteHead.CIRCLE_CROSS, openHh.noteHead)
        assertEquals(5, openHh.staffStep)

        val crash = PercussionMap.pieceForMidi(49)
        assertEquals(PercussionNoteHead.CROSS, crash.noteHead)
        assertEquals(6, crash.staffStep)

        val rideBell = PercussionMap.pieceForMidi(53)
        assertEquals(PercussionNoteHead.DIAMOND, rideBell.noteHead)
        assertEquals(4, rideBell.staffStep)

        val cowbell = PercussionMap.pieceForMidi(56)
        assertEquals(PercussionNoteHead.TRIANGLE, cowbell.noteHead)

        val fallback = PercussionMap.pieceForMidi(75)
        assertEquals(75, fallback.midi)
        assertEquals((75 % 7) - 3, fallback.staffStep)
        assertEquals(PercussionNoteHead.NORMAL, fallback.noteHead)
    }

    @Test
    fun legendSummaryReturnsSevenCoreKitPieces() {
        val legend = PercussionMap.legendSummary()
        assertEquals(7, legend.size)
        assertEquals(listOf(36, 38, 47, 42, 46, 49, 53), legend.map { it.midi })
    }
}
