package com.guitarcraft.edit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FretInputBufferTest {
    private val cursorA = ScoreCursor(trackIndex = 0, barIndex = 0, voiceIndex = 0, beatIndex = 0, string = 1)
    private val cursorB = ScoreCursor(trackIndex = 0, barIndex = 0, voiceIndex = 0, beatIndex = 1, string = 1)

    @Test
    fun singleDigitEntryReturnsDigit() {
        val buffer = FretInputBuffer()
        assertEquals(0, buffer.onDigit(0, nowMs = 100L, maxFret = 24, cursor = cursorA))

        buffer.reset()
        assertEquals(7, buffer.onDigit(7, nowMs = 200L, maxFret = 24, cursor = cursorA))
    }

    @Test
    fun validTwoDigitFretsCombineWithinTimeout() {
        val buffer = FretInputBuffer()

        assertEquals(1, buffer.onDigit(1, nowMs = 1000L, maxFret = 24, cursor = cursorA))
        assertEquals(12, buffer.onDigit(2, nowMs = 1200L, maxFret = 24, cursor = cursorA))

        assertEquals(2, buffer.onDigit(2, nowMs = 2000L, maxFret = 24, cursor = cursorA))
        assertEquals(24, buffer.onDigit(4, nowMs = 2650L, maxFret = 24, cursor = cursorA))

        assertEquals(0, buffer.onDigit(0, nowMs = 3000L, maxFret = 24, cursor = cursorA))
        assertEquals(5, buffer.onDigit(5, nowMs = 3100L, maxFret = 24, cursor = cursorA))
    }

    @Test
    fun overflowResetsPendingDigitToLatestDigit() {
        val buffer = FretInputBuffer()

        assertEquals(3, buffer.onDigit(3, nowMs = 100L, maxFret = 24, cursor = cursorA))
        assertEquals(5, buffer.onDigit(5, nowMs = 200L, maxFret = 24, cursor = cursorA))

        // Pending digit is now 5; 51 > 24 so pressing 1 returns 1 and sets pending to 1.
        assertEquals(1, buffer.onDigit(1, nowMs = 300L, maxFret = 24, cursor = cursorA))
        // Now 1 + 9 = 19 <= 24.
        assertEquals(19, buffer.onDigit(9, nowMs = 400L, maxFret = 24, cursor = cursorA))
    }

    @Test
    fun timeoutExpirationResetsPendingDigit() {
        val buffer = FretInputBuffer()

        assertEquals(1, buffer.onDigit(1, nowMs = 1000L, maxFret = 24, cursor = cursorA))
        assertEquals(2, buffer.onDigit(2, nowMs = 1651L, maxFret = 24, cursor = cursorA))
        assertEquals(21, buffer.onDigit(1, nowMs = 1800L, maxFret = 24, cursor = cursorA))
    }

    @Test
    fun cursorChangeResetsPendingDigit() {
        val buffer = FretInputBuffer()

        assertEquals(1, buffer.onDigit(1, nowMs = 1000L, maxFret = 24, cursor = cursorA))
        assertEquals(2, buffer.onDigit(2, nowMs = 1100L, maxFret = 24, cursor = cursorB))
        assertEquals(23, buffer.onDigit(3, nowMs = 1200L, maxFret = 24, cursor = cursorB))
    }

    @Test
    fun thirdDigitAfterCompletedTwoDigitFretStartsNewSequence() {
        val buffer = FretInputBuffer()

        assertEquals(1, buffer.onDigit(1, nowMs = 100L, maxFret = 24, cursor = cursorA))
        assertEquals(12, buffer.onDigit(2, nowMs = 200L, maxFret = 24, cursor = cursorA))
        assertEquals(1, buffer.onDigit(1, nowMs = 300L, maxFret = 24, cursor = cursorA))
        assertEquals(15, buffer.onDigit(5, nowMs = 400L, maxFret = 24, cursor = cursorA))
    }

    @Test
    fun resetClearsPendingState() {
        val buffer = FretInputBuffer()

        assertEquals(1, buffer.onDigit(1, nowMs = 100L, maxFret = 24, cursor = cursorA))
        buffer.reset()
        assertEquals(2, buffer.onDigit(2, nowMs = 150L, maxFret = 24, cursor = cursorA))
    }

    @Test
    fun invalidDigitThrows() {
        val buffer = FretInputBuffer()
        assertFailsWith<IllegalArgumentException> {
            buffer.onDigit(-1, nowMs = 100L, maxFret = 24, cursor = cursorA)
        }
        assertFailsWith<IllegalArgumentException> {
            buffer.onDigit(10, nowMs = 100L, maxFret = 24, cursor = cursorA)
        }
    }
}
