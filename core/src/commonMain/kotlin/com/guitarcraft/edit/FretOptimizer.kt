package com.guitarcraft.edit

import com.guitarcraft.model.Beat
import com.guitarcraft.model.Note
import com.guitarcraft.model.SlideType
import com.guitarcraft.model.Track
import kotlin.math.abs
import kotlin.math.max

private const val MAX_STATES_PER_BEAT = 64
private const val HIGH_FRET_START = 5
private const val HIGH_FRET_WEIGHT = 0.05

private class Cand(val assign: IntArray, val local: Double, val pos: Double)

private class St(val cand: Cand, val full: IntArray, val cost: Double, val pos: Double, val prev: Int)

/**
 * Re-chooses string/fret of every note in [bars] so sounding pitch is unchanged but hand movement is minimal.
 *
 * Viterbi over the non-rest beats of each voice. State cost = chord span (max - min non-zero fret)
 * + [HIGH_FRET_WEIGHT] per fret above [HIGH_FRET_START]; transition cost = |difference of mean non-zero fret|.
 * Open strings are free. Tied notes follow the string of the note they tie from; notes that cannot be
 * placed (out of range) keep their original string/fret. Percussion tracks are returned untouched.
 */
fun optimizeFretPositions(
    track: Track,
    bars: IntRange = track.bars.indices,
    maxFret: Int = track.fretCount,
): Track {
    if (track.isPercussion || track.strings.isEmpty()) return track
    val voiceCount = track.bars.maxOfOrNull { it.voices.size } ?: 0
    // (barIndex, voiceIndex, beatIndex) -> new notes
    val changes = HashMap<Triple<Int, Int, Int>, List<Note>>()
    for (v in 0 until voiceCount) optimizeVoice(track, v, bars, maxFret, changes)
    if (changes.isEmpty()) return track
    return track.copy(
        bars = track.bars.mapIndexed { bi, bar ->
            bar.copy(
                voices = bar.voices.mapIndexed { vi, voice ->
                    voice.copy(
                        beats = voice.beats.mapIndexed { ti, beat -> changes[Triple(bi, vi, ti)]?.let { beat.copy(notes = it) } ?: beat },
                    )
                },
            )
        },
    )
}

private fun optimizeVoice(
    track: Track,
    v: Int,
    range: IntRange,
    maxFret: Int,
    changes: MutableMap<Triple<Int, Int, Int>, List<Note>>,
) {
    class Pos(val bar: Int, val beat: Int, val notes: List<Note>)

    val seq = ArrayList<Pos>()
    track.bars.forEachIndexed { bi, bar ->
        bar.voices.getOrNull(v)?.beats?.forEachIndexed { ti, b: Beat ->
            if (!b.isRest && b.notes.isNotEmpty()) seq.add(Pos(bi, ti, b.notes))
        }
    }
    val open = track.strings
    val n = open.size
    fun pitch(note: Note) = if (note.string in 1..n) open[note.string - 1] + track.capo + note.fret else -1
    fun fretOn(p: Int, s: Int) = p - open[s - 1] - track.capo
    val inRange = seq.map { it.bar in range }
    val pitches = seq.map { p -> p.notes.map(::pitch) }

    // link[i][k] = index of the note in seq[i-1] that note k of seq[i] must share a string with
    // (tie, hammer-on/pull-off or shift/legato slide into it), or -1
    val link = seq.mapIndexed { i, p ->
        IntArray(p.notes.size) { k ->
            val note = p.notes[k]
            val j = if (i == 0) -1 else seq[i - 1].notes.indexOfFirst { it.string == note.string }
            val legatoFrom = j >= 0 && seq[i - 1].notes[j].effects.let {
                it.hammerOnPullOff || SlideType.SHIFT in it.slideTypes || SlideType.LEGATO in it.slideTypes
            }
            if (note.isTied || legatoFrom) j else -1
        }
    }

    val res = arrayOfNulls<IntArray>(seq.size) // final string per note; null = unchanged

    // ---- DP over in-range beats (contiguous in seq) ----
    val first = inRange.indexOf(true)
    if (first >= 0) {
        val last = inRange.lastIndexOf(true)
        val layers = ArrayList<List<St>>()
        // role per note: 0 = free, 1 = pinned (original), 2 = linked to predecessor
        for (i in first..last) {
            val notes = seq[i].notes
            val role = IntArray(notes.size) { k ->
                when {
                    link[i][k] >= 0 && i > first -> 2
                    pitches[i][k] < 0 -> 1
                    notes[k].isTied -> 1
                    // Grace/trill frets and harmonics are tied to the note's current string.
                    notes[k].effects.let { it.graceNote != null || it.trillFret != null || it.harmonic != null } -> 1
                    else -> 0
                }
            }
            val options = notes.indices.map { k ->
                if (role[k] != 0) emptyList()
                else (1..n).filter { s -> fretOn(pitches[i][k], s) in 0..maxFret }
            }
            for (k in notes.indices) if (role[k] == 0 && options[k].isEmpty()) role[k] = 1
            val free = notes.indices.filter { role[it] == 0 }
            var pinnedMask = 0L
            for (k in notes.indices) if (role[k] == 1 && notes[k].string in 1..n) pinnedMask = pinnedMask or (1L shl notes[k].string)
            val pinnedFrets = notes.indices.filter { role[it] == 1 }.map { notes[it].fret }

            val cands = ArrayList<Cand>()
            val cur = IntArray(free.size)
            fun gen(d: Int, mask: Long) {
                if (d == free.size) {
                    val frets = pinnedFrets + free.indices.map { fretOn(pitches[i][free[it]], cur[it]) }
                    val nz = frets.filter { it > 0 }
                    val span = if (nz.size > 1) nz.max() - nz.min() else 0
                    val high = nz.sumOf { max(0, it - HIGH_FRET_START) } * HIGH_FRET_WEIGHT
                    cands.add(Cand(cur.copyOf(), span + high, if (nz.isEmpty()) Double.NaN else nz.average()))
                    return
                }
                for (s in options[free[d]]) {
                    if (mask and (1L shl s) != 0L) continue
                    cur[d] = s
                    gen(d + 1, mask or (1L shl s))
                }
            }
            gen(0, pinnedMask)
            val top = cands.sortedBy { it.local }.take(MAX_STATES_PER_BEAT)

            val prevLayer = layers.lastOrNull()
            val states = ArrayList<St>()
            for (c in top) {
                var best: St? = null
                val prevs = prevLayer ?: listOf(null)
                for ((pi, p) in prevs.withIndex()) {
                    val full = IntArray(notes.size)
                    var fi = 0
                    var ok = true
                    for (k in notes.indices) {
                        full[k] = when (role[k]) {
                            0 -> c.assign[fi++]
                            1 -> notes[k].string
                            else -> p!!.full[link[i][k]]
                        }
                        if (role[k] == 2 && fretOn(pitches[i][k], full[k]).let { it < 0 || it > maxFret }) ok = false
                    }
                    if (!ok || full.distinct().size != full.size) continue
                    val trans = if (p == null || p.pos.isNaN() || c.pos.isNaN()) 0.0 else abs(c.pos - p.pos)
                    val cost = (p?.cost ?: 0.0) + c.local + trans
                    if (best == null || cost < best.cost) {
                        best = St(c, full, cost, if (c.pos.isNaN()) (p?.pos ?: Double.NaN) else c.pos, pi)
                    }
                }
                best?.let { states.add(it) }
            }
            if (states.isEmpty()) return // ponytail: unsatisfiable tie conflict -> leave voice unchanged
            layers.add(states)
        }
        var idx = layers.last().indices.minBy { layers.last()[it].cost }
        for (l in layers.indices.reversed()) {
            val s = layers[l][idx]
            res[first + l] = s.full
            idx = s.prev
        }
    }

    // ---- tie chains continuing past the range follow the moved note ----
    for (i in (inRange.lastIndexOf(true) + 1).coerceAtLeast(1) until seq.size) {
        val prev = res[i - 1] ?: continue
        val notes = seq[i].notes
        val full = IntArray(notes.size) { notes[it].string }
        var changed = false
        for (k in notes.indices) {
            val j = link[i][k]
            if (j >= 0 && prev[j] != notes[k].string) {
                full[k] = prev[j]
                changed = true
            }
        }
        if (changed && full.distinct().size == full.size &&
            notes.indices.all { fretOn(pitches[i][it], full[it]) in 0..maxFret || full[it] == notes[it].string }
        ) {
            res[i] = full
        }
    }

    for (i in seq.indices) {
        val full = res[i] ?: continue
        val old = seq[i].notes
        val moved = old.mapIndexed { k, note ->
            if (full[k] == note.string || pitches[i][k] < 0) note
            else note.copy(string = full[k], fret = fretOn(pitches[i][k], full[k]))
        }
        val sorted = moved.sortedBy { it.string }
        if (sorted != old) changes[Triple(seq[i].bar, v, seq[i].beat)] = sorted
    }
}
