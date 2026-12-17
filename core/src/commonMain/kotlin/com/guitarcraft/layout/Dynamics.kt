package com.guitarcraft.layout

import com.guitarcraft.model.Track
import com.guitarcraft.model.dynamicName

/**
 * The dynamic marks to draw on [track], by bar index and beat index of voice 1: one where a beat that plays a note
 * is louder or softer than the one before it. The track starts at f, so a score that never sets a dynamic has none.
 */
fun dynamicMarks(track: Track): Map<Pair<Int, Int>, String> {
    val marks = HashMap<Pair<Int, Int>, String>()
    var level = "f"
    track.bars.forEachIndexed { barIndex, bar ->
        bar.voices.firstOrNull()?.beats.orEmpty().forEachIndexed { beatIndex, beat ->
            if (beat.isRest || beat.isEmpty || beat.notes.isEmpty()) return@forEachIndexed
            val name = dynamicName(beat.dynamic)
            if (name != level) marks[barIndex to beatIndex] = name
            level = name
        }
    }
    return marks
}
