package com.guitarcraft.edit

/**
 * Buffers consecutive numeric keystrokes on the same [ScoreCursor] within [timeoutMs]
 * so two-digit fret numbers (e.g. `1` then `2` -> `12`) can be entered without a mode switch.
 */
class FretInputBuffer(private val timeoutMs: Long = 650L) {
    private var pendingDigit: Int? = null
    private var lastDigitMs: Long = 0L
    private var lastCursor: ScoreCursor? = null

    fun onDigit(digit: Int, nowMs: Long, maxFret: Int, cursor: ScoreCursor): Int {
        require(digit in 0..9) { "Digit must be in 0..9, got $digit" }
        val effectiveMax = maxFret.coerceAtLeast(0)
        val firstDigit = pendingDigit

        if (firstDigit != null && lastCursor == cursor && nowMs - lastDigitMs <= timeoutMs) {
            val combined = firstDigit * 10 + digit
            if (combined <= effectiveMax) {
                reset()
                return combined
            }
        }

        pendingDigit = digit
        lastDigitMs = nowMs
        lastCursor = cursor
        return digit.coerceIn(0, effectiveMax)
    }

    fun reset() {
        pendingDigit = null
        lastDigitMs = 0L
        lastCursor = null
    }
}
