package com.guitarcraft.layout

import com.guitarcraft.model.Bar
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track

data class MultirestGroup(
    val startBarIndex: Int,
    val count: Int,
)

/**
 * Groups consecutive empty/rest-only bars in [track] that share identical barline,
 * time signature, and key signature properties into collapsible multirest runs.
 */
object MultirestGrouper {
    fun groupEmptyBars(score: Score, track: Track): Map<Int, MultirestGroup> {
        val masterBars = score.masterBars
        if (masterBars.size < 2) return emptyMap()

        val result = LinkedHashMap<Int, MultirestGroup>()
        var runStart = -1
        var runCount = 0
        var runSignatureBar: MasterBar? = null

        fun flushRun() {
            if (runStart >= 0 && runCount >= 2) {
                result[runStart] = MultirestGroup(startBarIndex = runStart, count = runCount)
            }
            runStart = -1
            runCount = 0
            runSignatureBar = null
        }

        for (i in masterBars.indices) {
            val mb = masterBars[i]
            val bar = findBar(track, i)
            if (!isBarCollapsible(mb, bar)) {
                flushRun()
                continue
            }

            val prev = runSignatureBar
            if (prev == null) {
                runStart = i
                runCount = 1
                runSignatureBar = mb
            } else if (prev.timeSignature == mb.timeSignature && prev.keySignature == mb.keySignature) {
                runCount++
            } else {
                flushRun()
                runStart = i
                runCount = 1
                runSignatureBar = mb
            }
        }
        flushRun()

        return result
    }

    private fun findBar(track: Track, masterBarIndex: Int): Bar? =
        track.bars.getOrNull(masterBarIndex)?.takeIf { it.masterBarIndex == masterBarIndex }
            ?: track.bars.firstOrNull { it.masterBarIndex == masterBarIndex }

    private fun isBarCollapsible(mb: MasterBar, bar: Bar?): Boolean {
        if (mb.isRepeatStart ||
            mb.repeatCount != 0 ||
            mb.alternateEndingMask != 0 ||
            mb.endBarline != com.guitarcraft.model.BarlineStyle.NORMAL ||
            mb.isFreeTime ||
            mb.isAnacrusis ||
            mb.marker != null ||
            mb.directions.isNotEmpty()
        ) {
            return false
        }

        if (bar == null) return true

        return bar.voices.all { voice ->
            voice.beats.all { beat ->
                (beat.isRest || beat.isEmpty || beat.notes.isEmpty()) &&
                    beat.text.isNullOrEmpty() &&
                    beat.chordName.isNullOrEmpty() &&
                    beat.automation == null
            }
        }
    }
}
