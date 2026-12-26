package com.guitarcraft.io.gpif

import com.guitarcraft.model.Note
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice

/**
 * Strings for the notes of wind and keyboard tracks, which have only a pitch in GPIF. As in the MusicXML reader, a note
 * takes the lowest fret on a string that is free in its beat, and a track without a tuning gets a guitar's.
 */
internal object GpifPitches {
    /** The string of a note that has only a pitch, which its fret (and the fret of its grace note) then holds. */
    const val PITCH_ONLY = 0

    private const val MAX_FRET = 24
    private val GUITAR_STRINGS = listOf(64, 59, 55, 50, 45, 40)

    /** For tracks that do not fit on a guitar, such as a piano: keys 21 to 112. */
    private val WIDE_STRINGS = listOf(88, 76, 67, 59, 52, 45, 40, 33, 28, 21)

    fun placed(track: Track): Track {
        val beats = track.bars.flatMap { it.voices }.flatMap { it.beats }
        if (beats.none { beat -> beat.notes.any { it.string == PITCH_ONLY } }) return track
        val strings = when {
            track.isPercussion || track.strings.isNotEmpty() -> track.strings
            beats.all { null !in chord(it.notes, GUITAR_STRINGS, track.capo, emptyMap()) } -> GUITAR_STRINGS
            else -> WIDE_STRINGS
        }
        val held = HashMap<Int, Map<Int, Int>>()
        fun notes(voice: Int, notes: List<Note>): List<Note> {
            // The fret of a drum note is its key.
            if (track.isPercussion) return notes.map { if (it.string == PITCH_ONLY) it.copy(string = 1) else it }
            // ponytail: a note that fits on no free string (past the range, or too many in a beat) is left out; the reader counts it.
            val placed = chord(notes, strings, track.capo, held[voice].orEmpty())
            held[voice] = notes.zip(placed).mapNotNull { (from, to) -> to?.let { from.fret to it.string } }.toMap()
            return placed.filterNotNull()
        }
        val bars = track.bars.map { bar ->
            val voices = bar.voices.mapIndexed { v, voice ->
                Voice(voice.beats.map { beat -> notes(v, beat.notes).let { beat.copy(notes = it, isRest = it.isEmpty()) } })
            }
            bar.copy(voices = voices)
        }
        return track.copy(strings = strings, bars = bars)
    }

    /**
     * The notes on their strings, or null for one that fits on none. [held] has the string of each pitch of the beat
     * before: a tied note stays there, since it goes on only on its string.
     */
    private fun chord(notes: List<Note>, strings: List<Int>, capo: Int, held: Map<Int, Int>): List<Note?> {
        val placed = notes.map { note -> note.takeIf { it.string != PITCH_ONLY } }.toMutableList()
        val free = (1..strings.size).filterTo(mutableListOf()) { s -> notes.none { it.string == s } }
        fun tiedTo(note: Note) = if (note.isTied) held[note.fret] else null
        // From the highest: it fits on the fewest strings that the others can do without.
        val order = notes.indices.filter { placed[it] == null }.sortedWith(compareBy({ tiedTo(notes[it]) == null }, { -notes[it].fret }))
        for (i in order) {
            val note = notes[i]
            val grace = note.effects.graceNote
            fun open(string: Int) = strings[string - 1] + capo
            val fitting = free.filter { s -> listOfNotNull(note.fret, grace?.fret).all { it - open(s) in 0..MAX_FRET } }
            val string = tiedTo(note)?.takeIf { it in fitting } ?: fitting.maxByOrNull { open(it) } ?: continue
            free.remove(string)
            val effects = note.effects.copy(graceNote = grace?.copy(fret = grace.fret - open(string)))
            placed[i] = note.copy(string = string, fret = note.fret - open(string), effects = effects)
        }
        return placed
    }
}
