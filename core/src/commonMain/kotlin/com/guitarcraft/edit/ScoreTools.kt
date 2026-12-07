package com.guitarcraft.edit

import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BeatEffects
import com.guitarcraft.model.Duration
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Score
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import com.guitarcraft.theory.MusicTheory

data class BarDurationIssue(
    val trackIndex: Int,
    val barIndex: Int,
    val voiceIndex: Int,
    val expectedTicks: Long,
    val actualTicks: Long,
)

data class ScaleMatch(
    val rootPitchClass: Int,
    val rootName: String,
    val scaleName: String,
    val matchedNotes: Int,
    val totalNotes: Int,
    val coverage: Float,
)

/** Clean-room rhythmic integrity, bar arrangement, and scale-finding tools. */
object ScoreTools {
    const val PPQ: Long = 960L
    const val WHOLE_TICKS: Long = PPQ * 4L

    private val STANDARD_DURATIONS_DESC = listOf(
        Duration.WHOLE,
        Duration.HALF,
        Duration.QUARTER,
        Duration.EIGHTH,
        Duration.SIXTEENTH,
        Duration.THIRTY_SECOND,
        Duration.SIXTY_FOURTH,
    )

    fun beatTicks(beat: Beat): Long {
        var ticks = WHOLE_TICKS / beat.duration.denominator.coerceAtLeast(1).toLong()
        ticks = beat.augment(ticks)
        val tuplet = beat.tuplet
        if (tuplet != null && tuplet.enters > 0 && tuplet.times > 0) {
            ticks = (ticks * tuplet.times.toLong()) / tuplet.enters.toLong()
        }
        return ticks.coerceAtLeast(1L)
    }

    fun expectedBarTicks(timeSignature: TimeSignature): Long {
        val num = timeSignature.numerator.coerceAtLeast(1).toLong()
        val den = timeSignature.denominator.coerceAtLeast(1).toLong()
        return ((WHOLE_TICKS * num) / den).coerceAtLeast(1L)
    }

    fun checkBarDurations(score: Score, trackIndex: Int? = null): List<BarDurationIssue> {
        val targetTracks = resolveTargetTrackIndices(score, trackIndex)
        if (targetTracks.isEmpty()) return emptyList()

        val issues = ArrayList<BarDurationIssue>()
        for (ti in targetTracks) {
            val track = score.tracks[ti]
            for (bi in track.bars.indices) {
                val bar = track.bars[bi]
                val masterBar = resolveMasterBar(score, bar, bi) ?: continue
                if (masterBar.hasFlexibleLength) continue
                val expected = expectedBarTicks(masterBar.timeSignature)

                if (bar.voices.isEmpty()) {
                    issues.add(
                        BarDurationIssue(
                            trackIndex = ti,
                            barIndex = bi,
                            voiceIndex = 0,
                            expectedTicks = expected,
                            actualTicks = 0L,
                        ),
                    )
                } else {
                    val maxVoice = minOf(bar.voices.lastIndex, 3)
                    for (vi in 0..maxVoice) {
                        val voice = bar.voices[vi]
                        if (vi > 0 && isVoiceEmpty(voice)) continue
                        val actual = voice.beats.sumOf { beatTicks(it) }
                        if (actual != expected) {
                            issues.add(
                                BarDurationIssue(
                                    trackIndex = ti,
                                    barIndex = bi,
                                    voiceIndex = vi,
                                    expectedTicks = expected,
                                    actualTicks = actual,
                                ),
                            )
                        }
                    }
                }
            }
        }

        return issues.sortedWith(compareBy({ it.trackIndex }, { it.barIndex }, { it.voiceIndex }))
    }

    fun completeOrReduceBarsWithRests(score: Score, trackIndex: Int? = null): Score {
        val targetTracks = resolveTargetTrackIndices(score, trackIndex).toSet()
        if (targetTracks.isEmpty()) return score

        val updatedTracks = score.tracks.mapIndexed { ti, track ->
            if (ti !in targetTracks) {
                track
            } else {
                val updatedBars = track.bars.mapIndexed { bi, bar ->
                    val masterBar = resolveMasterBar(score, bar, bi)
                    if (masterBar == null || masterBar.hasFlexibleLength) {
                        bar
                    } else {
                        val expected = expectedBarTicks(masterBar.timeSignature)
                        normalizeBarVoices(bar, expected)
                    }
                }
                track.copy(bars = updatedBars)
            }
        }
        return score.copy(tracks = updatedTracks)
    }

    fun arrangeBars(score: Score, trackIndex: Int): Score {
        if (trackIndex !in score.tracks.indices) return score
        val track = score.tracks[trackIndex]
        val baseMasterBars = if (score.masterBars.isNotEmpty()) {
            score.masterBars
        } else {
            listOf(MasterBar(index = 0, timeSignature = TimeSignature(4, 4)))
        }

        val queue = ArrayDeque<Beat>()
        for (bar in track.bars) {
            val v0 = bar.voices.firstOrNull() ?: continue
            for (beat in v0.beats) {
                if (beat.isEmpty && beat.notes.isEmpty() && beat.text == null && beat.chordName == null) {
                    continue
                }
                queue.addLast(beat)
            }
        }

        val packedVoice0PerBar = ArrayList<List<Beat>>()
        var barIdx = 0
        while (barIdx < baseMasterBars.size || queue.isNotEmpty()) {
            val mb = baseMasterBars.getOrNull(barIdx)
            val capacity = expectedBarTicks(
                mb?.timeSignature ?: baseMasterBars.last().timeSignature,
            )
            var remaining = capacity
            val barBeats = ArrayList<Beat>()

            while (queue.isNotEmpty() && remaining > 0L) {
                val next = queue.first()
                val ticks = beatTicks(next)
                if (ticks <= remaining) {
                    queue.removeFirst()
                    barBeats.add(next)
                    remaining -= ticks
                } else {
                    val split = trySplitBeat(next, remaining, ticks)
                    if (split != null) {
                        queue.removeFirst()
                        barBeats.addAll(split.first)
                        for (i in split.second.indices.reversed()) {
                            queue.addFirst(split.second[i])
                        }
                        remaining = 0L
                    } else {
                        // Unsplittable tuplet remainder: pad remaining gap or advance if current bar already has content.
                        if (barBeats.isEmpty()) {
                            queue.removeFirst()
                            barBeats.add(next)
                            remaining = 0L
                        } else {
                            if (remaining >= 60L) {
                                barBeats.addAll(restBeatsForTicks(remaining))
                            }
                            remaining = 0L
                        }
                    }
                }
            }

            if (remaining > 0L) {
                barBeats.addAll(restBeatsForTicks(remaining))
            }
            if (barBeats.isEmpty()) {
                barBeats.add(Beat(duration = Duration.QUARTER, isRest = true))
            }
            packedVoice0PerBar.add(barBeats)
            barIdx++
        }

        val totalBars = maxOf(baseMasterBars.size, packedVoice0PerBar.size)
        val templateMb = baseMasterBars.last()
        val updatedMasterBars = List(totalBars) { idx ->
            baseMasterBars.getOrNull(idx)?.copy(index = idx) ?: MasterBar(
                index = idx,
                timeSignature = templateMb.timeSignature,
                keySignature = templateMb.keySignature,
                tripletFeel = templateMb.tripletFeel,
            )
        }

        val updatedTracks = score.tracks.mapIndexed { ti, t ->
            if (ti == trackIndex) {
                val newBars = List(totalBars) { bi ->
                    val existingBar = t.bars.getOrNull(bi)
                    val expected = expectedBarTicks(updatedMasterBars[bi].timeSignature)
                    val nonEmptySecondaryVoices = existingBar?.voices
                        ?.drop(1)
                        ?.take(3)
                        ?.filter { !isVoiceEmpty(it) }
                        ?.map { normalizeVoice(it, expected) }
                        ?: emptyList()
                    Bar(
                        masterBarIndex = bi,
                        voices = listOf(Voice(beats = packedVoice0PerBar[bi])) + nonEmptySecondaryVoices,
                    )
                }
                t.copy(bars = newBars)
            } else {
                val newBars = List(totalBars) { bi ->
                    val existing = t.bars.getOrNull(bi)
                    if (existing != null) {
                        existing.copy(masterBarIndex = bi)
                    } else {
                        val expected = expectedBarTicks(updatedMasterBars[bi].timeSignature)
                        Bar(
                            masterBarIndex = bi,
                            voices = listOf(Voice(beats = restBeatsForTicks(expected))),
                        )
                    }
                }
                t.copy(bars = newBars)
            }
        }

        return score.copy(masterBars = updatedMasterBars, tracks = updatedTracks)
    }

    fun findMatchingScales(score: Score, trackIndex: Int): List<ScaleMatch> {
        val track = score.tracks.getOrNull(trackIndex) ?: return emptyList()
        if (track.isPercussion || track.strings.isEmpty()) return emptyList()

        val pitchClasses = ArrayList<Int>()
        for (bar in track.bars) {
            for (voice in bar.voices) {
                for (beat in voice.beats) {
                    if (beat.isEmpty || beat.isRest) continue
                    for (note in beat.notes) {
                        if (note.isDead) continue
                        if (note.string !in 1..track.strings.size) continue
                        val midi = track.strings[note.string - 1] + track.capo + note.fret
                        val pc = ((midi % 12) + 12) % 12
                        pitchClasses.add(pc)
                    }
                }
            }
        }

        val totalNotes = pitchClasses.size
        if (totalNotes == 0) return emptyList()

        data class RankedMatch(
            val match: ScaleMatch,
            val scaleSize: Int,
            val scaleIndex: Int,
        )

        val ranked = ArrayList<RankedMatch>(12 * MusicTheory.SCALES.size)
        for (root in 0 until 12) {
            val rootName = MusicTheory.NOTE_NAMES[root]
            for ((scaleIdx, scale) in MusicTheory.SCALES.withIndex()) {
                val scaleSet = MusicTheory.scalePitchClasses(root, scale)
                val matched = pitchClasses.count { it in scaleSet }
                if (matched == 0) continue
                val coverage = matched.toFloat() / totalNotes.toFloat()
                ranked.add(
                    RankedMatch(
                        match = ScaleMatch(
                            rootPitchClass = root,
                            rootName = rootName,
                            scaleName = scale.name,
                            matchedNotes = matched,
                            totalNotes = totalNotes,
                            coverage = coverage,
                        ),
                        scaleSize = scale.intervals.size,
                        scaleIndex = scaleIdx,
                    ),
                )
            }
        }

        return ranked
            .sortedWith(
                compareByDescending<RankedMatch> { it.match.coverage }
                    .thenByDescending { it.match.matchedNotes }
                    .thenBy { it.scaleSize }
                    .thenBy { it.scaleIndex }
                    .thenBy { it.match.rootPitchClass },
            )
            .take(15)
            .map { it.match }
    }

    private fun resolveTargetTrackIndices(score: Score, trackIndex: Int?): List<Int> {
        if (trackIndex == null) return score.tracks.indices.toList()
        return if (trackIndex in score.tracks.indices) listOf(trackIndex) else emptyList()
    }

    private fun resolveMasterBar(score: Score, bar: Bar, fallbackIndex: Int): MasterBar? =
        score.masterBars.getOrNull(bar.masterBarIndex) ?: score.masterBars.getOrNull(fallbackIndex)

    private fun isVoiceEmpty(voice: Voice): Boolean =
        voice.beats.isEmpty() || voice.beats.all { it.isEmpty }

    private fun normalizeBarVoices(bar: Bar, expectedTicks: Long): Bar {
        if (bar.voices.isEmpty()) {
            val rests = restBeatsForTicks(expectedTicks)
            val beats = if (rests.isNotEmpty()) rests else listOf(Beat(duration = Duration.QUARTER, isRest = true))
            return bar.copy(voices = listOf(Voice(beats = beats)))
        }
        val updatedVoices = bar.voices.mapIndexed { vi, voice ->
            if (vi > 0 && isVoiceEmpty(voice)) {
                voice
            } else {
                normalizeVoice(voice, expectedTicks)
            }
        }
        return bar.copy(voices = updatedVoices)
    }

    private fun normalizeVoice(voice: Voice, expectedTicks: Long): Voice {
        val actual = voice.beats.sumOf { beatTicks(it) }
        if (actual == expectedTicks) return voice

        if (actual < expectedTicks) {
            val addedRests = restBeatsForTicks(expectedTicks - actual)
            return voice.copy(beats = voice.beats + addedRests)
        }

        // Trim overflowing trailing beats cleanly, then pad any remaining deficit with standard rests.
        val kept = ArrayList<Beat>(voice.beats.size)
        var accumulated = 0L
        for (beat in voice.beats) {
            val t = beatTicks(beat)
            if (accumulated + t <= expectedTicks) {
                kept.add(beat)
                accumulated += t
            } else {
                break
            }
        }
        val deficit = expectedTicks - accumulated
        if (deficit > 0L) {
            kept.addAll(restBeatsForTicks(deficit))
        }
        if (kept.isEmpty()) {
            kept.add(Beat(duration = Duration.QUARTER, isRest = true))
        }
        return voice.copy(beats = kept)
    }

    private fun trySplitBeat(
        beat: Beat,
        firstPartTicks: Long,
        totalBeatTicks: Long,
    ): Pair<List<Beat>, List<Beat>>? {
        val secondPartTicks = totalBeatTicks - firstPartTicks
        if (firstPartTicks <= 0L || secondPartTicks <= 0L) return null
        val firstDurations = durationsForExactTicks(firstPartTicks) ?: return null
        val secondDurations = durationsForExactTicks(secondPartTicks) ?: return null

        val firstBeats = firstDurations.mapIndexed { idx, dur ->
            if (beat.isRest || beat.isEmpty) {
                Beat(duration = dur, isRest = beat.isRest, isEmpty = beat.isEmpty)
            } else if (idx == 0) {
                beat.copy(duration = dur, isDotted = false, isDoubleDotted = false, tuplet = null)
            } else {
                beat.copy(
                    duration = dur,
                    isDotted = false, isDoubleDotted = false,
                    tuplet = null,
                    text = null,
                    chordName = null,
                    notes = beat.notes.map { it.copy(isTied = true) },
                    effects = BeatEffects(),
                )
            }
        }
        val secondBeats = secondDurations.map { dur ->
            if (beat.isRest || beat.isEmpty) {
                Beat(duration = dur, isRest = beat.isRest, isEmpty = beat.isEmpty)
            } else {
                beat.copy(
                    duration = dur,
                    isDotted = false, isDoubleDotted = false,
                    tuplet = null,
                    text = null,
                    chordName = null,
                    notes = beat.notes.map { it.copy(isTied = true) },
                    effects = BeatEffects(),
                )
            }
        }
        return firstBeats to secondBeats
    }

    private fun durationsForExactTicks(targetTicks: Long): List<Duration>? {
        var remaining = targetTicks
        if (remaining <= 0L) return null
        val result = ArrayList<Duration>()
        for (duration in STANDARD_DURATIONS_DESC) {
            val durTicks = WHOLE_TICKS / duration.denominator.toLong()
            while (remaining >= durTicks) {
                result.add(duration)
                remaining -= durTicks
            }
        }
        return if (remaining == 0L) result else null
    }

    private fun restBeatsForTicks(totalTicks: Long): List<Beat> {
        var remaining = totalTicks
        if (remaining <= 0L) return emptyList()
        val rests = ArrayList<Beat>()
        for (duration in STANDARD_DURATIONS_DESC) {
            val durTicks = WHOLE_TICKS / duration.denominator.toLong()
            while (remaining >= durTicks) {
                rests.add(Beat(duration = duration, isRest = true))
                remaining -= durTicks
            }
        }
        return rests
    }
}
