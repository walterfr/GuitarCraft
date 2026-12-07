package com.guitarcraft.io.gp5

import com.guitarcraft.model.Duration
import com.guitarcraft.model.LeftHandFinger
import com.guitarcraft.model.RightHandFinger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** No checked-in fixture has grace notes or fingerings, so decode hand-built byte sequences. */
class GraceFingeringBytesTest {
    @Test
    fun decodesFingeringPair() {
        val r = BinaryReader(byteArrayOf(2, -1, 0, 4))
        assertEquals(Pair<LeftHandFinger?, RightHandFinger?>(LeftHandFinger.MIDDLE, null), r.readFingering())
        assertEquals(LeftHandFinger.THUMB to RightHandFinger.C, r.readFingering())
        assertEquals(0, r.remaining)
    }

    @Test
    fun decodesGp5GraceWithFlagsAndGp4GraceWithout() {
        // fret 5, dynamic, transition 1 (slide), duration 2 (32nd), flags 0x02 (on beat)
        val gp5 = BinaryReader(byteArrayOf(5, 6, 1, 2, 0x02))
        val g5 = gp5.readGraceNote(hasFlags = true)
        assertEquals(5, g5.fret); assertEquals(Duration.THIRTY_SECOND, g5.duration)
        assertTrue(g5.onBeat); assertTrue(g5.isSlide)
        assertEquals(0, gp5.remaining)

        // fret 7, dynamic, transition 3 (hammer), duration 3 (16th), no flags byte
        val gp4 = BinaryReader(byteArrayOf(7, 6, 3, 3))
        val g4 = gp4.readGraceNote(hasFlags = false)
        assertEquals(Duration.SIXTEENTH, g4.duration); assertTrue(g4.isHopo)
        assertEquals(0, gp4.remaining)
    }
}
