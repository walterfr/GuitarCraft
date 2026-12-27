package com.guitarcraft.audio

import com.guitarcraft.model.BarDirection
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BendPoint
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.TrackFx
import kotlin.math.roundToInt
import kotlin.math.roundToLong

const val PPQ = 960

sealed class MidiEvent(
    open val tick: Long,
    open val barIndex: Int,
    open val beatIndex: Int,
) {
    data class ProgramChange(
        override val tick: Long,
        override val barIndex: Int,
        override val beatIndex: Int,
        val channel: Int,
        val program: Int,
        val trackIndex: Int,
    ) : MidiEvent(tick, barIndex, beatIndex)

    data class NoteOn(
        override val tick: Long,
        override val barIndex: Int,
        override val beatIndex: Int,
        val channel: Int,
        val pitch: Int,
        val velocity: Int,
        val trackIndex: Int,
    ) : MidiEvent(tick, barIndex, beatIndex)

    data class NoteOff(
        override val tick: Long,
        override val barIndex: Int,
        override val beatIndex: Int,
        val channel: Int,
        val pitch: Int,
        val trackIndex: Int,
    ) : MidiEvent(tick, barIndex, beatIndex)

    data class PitchBend(
        override val tick: Long,
        override val barIndex: Int,
        override val beatIndex: Int,
        val channel: Int,
        val value: Int,
        val trackIndex: Int,
    ) : MidiEvent(tick, barIndex, beatIndex)

    data class BeatMarker(
        override val tick: Long,
        override val barIndex: Int,
        override val beatIndex: Int,
    ) : MidiEvent(tick, barIndex, beatIndex)

    data class TempoChange(
        override val tick: Long,
        override val barIndex: Int,
        override val beatIndex: Int,
        val tempoBpm: Int,
    ) : MidiEvent(tick, barIndex, beatIndex)
}

data class BarTickRange(
    val barIndex: Int,
    val startTick: Long,
    val endTick: Long,
)

data class SequencedScore(
    val tempoBpm: Int,
    val ppq: Int = PPQ,
    val totalTicks: Long,
    val events: List<MidiEvent>,
    val barTickRanges: List<BarTickRange> = emptyList(),
    /** Non-bypass per-track effects by track index. */
    val trackFx: Map<Int, TrackFx> = emptyMap(),
) {
    fun tickForPosition(barIndex: Int, beatIndex: Int = 0): Long {
        val exact = events.firstOrNull {
            it is MidiEvent.BeatMarker && it.barIndex == barIndex && it.beatIndex == beatIndex
        }
        if (exact != null) return exact.tick
        if (beatIndex > 0) {
            val barMarkers = events.filterIsInstance<MidiEvent.BeatMarker>()
                .filter { it.barIndex == barIndex }
            if (barMarkers.isNotEmpty()) {
                return barMarkers.last().tick
            }
        }
        return barTickRanges.firstOrNull { it.barIndex == barIndex }?.startTick ?: 0L
    }

    fun tickRangeForBars(startBar: Int, endBar: Int): Pair<Long, Long>? {
        if (barTickRanges.isEmpty()) return null
        val lo = minOf(startBar, endBar)
        val hi = maxOf(startBar, endBar)
        val firstIdx = barTickRanges.indexOfFirst { it.barIndex in lo..hi }
        if (firstIdx < 0) return null
        val startTick = barTickRanges[firstIdx].startTick
        var endTick = barTickRanges[firstIdx].endTick
        var i = firstIdx + 1
        while (i < barTickRanges.size) {
            val range = barTickRanges[i]
            if (range.barIndex !in lo..hi) break
            endTick = range.endTick
            if (range.barIndex == hi) break
            i++
        }
        if (barTickRanges.getOrNull(i)?.barIndex != hi && hi > lo) {
            val hiAfter = (firstIdx until barTickRanges.size).firstOrNull { barTickRanges[it].barIndex == hi }
            if (hiAfter != null) {
                endTick = barTickRanges[hiAfter].endTick
            }
        }
        return startTick to endTick
    }

    /**
     * The bar at [tick] and the beat of voice 1 of [track] that began last there; null before the first bar.
     * A [MidiEvent.BeatMarker] cannot tell: it counts the beats of one track, and the others have a rhythm of their own.
     */
    fun beatAt(track: Track, tick: Long): Pair<Int, Int>? {
        val range = barTickRanges.lastOrNull { it.startTick <= tick } ?: return null
        val beats = findBar(track, range.barIndex)?.voices?.firstOrNull()?.beats.orEmpty()
        var end = range.startTick
        val beat = beats.indexOfFirst {
            end += beatTicks(it)
            tick < end
        }
        return range.barIndex to if (beat >= 0) beat else beats.lastIndex.coerceAtLeast(0)
    }

    /** The tick of a beat of voice 1 of [track], the first time its bar plays. */
    fun tickForBeat(track: Track, barIndex: Int, beatIndex: Int): Long {
        val range = barTickRanges.firstOrNull { it.barIndex == barIndex } ?: return 0L
        val beats = findBar(track, barIndex)?.voices?.firstOrNull()?.beats.orEmpty()
        return (range.startTick + beats.take(beatIndex.coerceAtLeast(0)).sumOf { beatTicks(it) })
            .coerceIn(range.startTick, (range.endTick - 1L).coerceAtLeast(range.startTick))
    }
}

private fun findBar(track: Track, masterBarIndex: Int) =
    track.bars.getOrNull(masterBarIndex)?.takeIf { it.masterBarIndex == masterBarIndex }
        ?: track.bars.firstOrNull { it.masterBarIndex == masterBarIndex }

private fun beatTicks(beat: Beat): Long {
    var ticks = (PPQ * 4L) / beat.duration.denominator.coerceAtLeast(1).toLong()
    ticks = beat.augment(ticks)
    val tuplet = beat.tuplet
    if (tuplet != null && tuplet.enters > 0 && tuplet.times > 0) {
        ticks = (ticks * tuplet.times.toLong()) / tuplet.enters.toLong()
    }
    return ticks.coerceAtLeast(1L)
}

class ScoreSequencer {
    private data class NoteKey(
        val trackIndex: Int,
        val voiceIndex: Int,
        val string: Int,
    )

    private data class ActiveNote(
        val channel: Int,
        val pitch: Int,
        val trackIndex: Int,
        var endTick: Long,
        var endBarIndex: Int,
        var endBeatIndex: Int,
        var hasBend: Boolean,
    )

    fun sequence(score: Score): SequencedScore {
        val tempoBpm = score.tempo.coerceAtLeast(1)
        if (score.masterBars.isEmpty()) {
            return SequencedScore(
                tempoBpm = tempoBpm,
                ppq = PPQ,
                totalTicks = 0L,
                events = emptyList(),
            )
        }

        val events = mutableListOf<MidiEvent>()
        val trackChannels = IntArray(score.tracks.size) { idx ->
            resolveMidiChannel(score.tracks[idx])
        }

        for (i in score.tracks.indices) {
            val track = score.tracks[i]
            val channel = trackChannels[i]
            val program = resolveProgram(score, track)
            events.add(
                MidiEvent.ProgramChange(
                    tick = 0L,
                    barIndex = 0,
                    beatIndex = 0,
                    channel = channel,
                    program = program,
                    trackIndex = track.index,
                ),
            )
        }

        val barOrder = expandPlayOrder(score.masterBars)
        val barTickRanges = ArrayList<BarTickRange>(barOrder.size)
        val activeNotes = LinkedHashMap<NoteKey, ActiveNote>()
        val emittedTempoTicks = HashSet<Long>()
        var currentTick = 0L

        for (mbIndex in barOrder) {
            val barStartTick = currentTick
            val masterBar = score.masterBars[mbIndex]
            val nominalBarTicks = computeNominalBarTicks(masterBar)
            var maxNonRestVoiceTicks = 0L
            var maxVoiceTotalTicks = 0L

            for (tIdx in score.tracks.indices) {
                val track = score.tracks[tIdx]
                val channel = trackChannels[tIdx]
                val bar = findBar(track, mbIndex) ?: continue

                for (vIdx in bar.voices.indices) {
                    val voice = bar.voices[vIdx]
                    var voiceTick = currentTick
                    var voiceNonRestEndOffset = 0L

                    for (beatIdx in voice.beats.indices) {
                        val beat = voice.beats[beatIdx]
                        val beatTicks = computeBeatTicks(beat)
                        val beatStartTick = voiceTick

                        val autoTempo = beat.automation?.tempoBpm
                        if (autoTempo != null && emittedTempoTicks.add(beatStartTick)) {
                            events.add(
                                MidiEvent.TempoChange(
                                    tick = beatStartTick,
                                    barIndex = mbIndex,
                                    beatIndex = beatIdx,
                                    tempoBpm = autoTempo.coerceIn(20, 400),
                                ),
                            )
                        }

                        if (beat.isRest) {
                            flushVoiceActiveNotes(activeNotes, track.index, vIdx, beatStartTick, events)
                        } else if (!beat.isEmpty) {
                            for (note in beat.notes) {
                                processNote(
                                    track = track,
                                    channel = channel,
                                    voiceIndex = vIdx,
                                    barIndex = mbIndex,
                                    beatIndex = beatIdx,
                                    beat = beat,
                                    note = note,
                                    beatStartTick = beatStartTick,
                                    durationTicks = beatTicks,
                                    activeNotes = activeNotes,
                                    events = events,
                                )
                            }
                            if (beat.effects.tremoloBar.isNotEmpty() && beat.notes.none { it.effects.bendPoints.isNotEmpty() }) {
                                emitTremoloBarRamp(
                                    points = beat.effects.tremoloBar,
                                    startTick = beatStartTick,
                                    beatTicks = beatTicks,
                                    barIndex = mbIndex,
                                    beatIndex = beatIdx,
                                    channel = channel,
                                    trackIndex = track.index,
                                    events = events,
                                )
                            }
                            val endOffset = (beatStartTick - currentTick) + beatTicks
                            if (endOffset > voiceNonRestEndOffset) {
                                voiceNonRestEndOffset = endOffset
                            }
                        }

                        voiceTick += beatTicks
                    }

                    if (voiceTick - currentTick > maxVoiceTotalTicks) maxVoiceTotalTicks = voiceTick - currentTick
                    if (voiceNonRestEndOffset > maxNonRestVoiceTicks) {
                        maxNonRestVoiceTicks = voiceNonRestEndOffset
                    }
                }
            }

            emitBeatMarkersForBar(
                score = score,
                mbIndex = mbIndex,
                barStartTick = currentTick,
                events = events,
            )

            val barTicks = if (masterBar.hasFlexibleLength && maxVoiceTotalTicks > 0L) {
                maxVoiceTotalTicks
            } else {
                maxOf(nominalBarTicks, maxNonRestVoiceTicks)
            }
            currentTick += barTicks
            barTickRanges.add(
                BarTickRange(
                    barIndex = mbIndex,
                    startTick = barStartTick,
                    endTick = currentTick,
                ),
            )
        }

        for (key in activeNotes.keys.toList()) {
            flushActiveNote(activeNotes, key, events)
        }

        val sorted = events.sortedWith(
            compareBy<MidiEvent>({ it.tick }, { eventPriority(it) }),
        )
        val totalTicks = maxOf(currentTick, sorted.maxOfOrNull { it.tick } ?: 0L)

        return SequencedScore(
            tempoBpm = tempoBpm,
            ppq = PPQ,
            totalTicks = totalTicks,
            events = sorted,
            barTickRanges = barTickRanges,
            trackFx = score.tracks.filter { !it.fx.isBypass }.associate { it.index to it.fx },
        )
    }

    private fun processNote(
        track: Track,
        channel: Int,
        voiceIndex: Int,
        barIndex: Int,
        beatIndex: Int,
        beat: Beat,
        note: Note,
        beatStartTick: Long,
        durationTicks: Long,
        activeNotes: MutableMap<NoteKey, ActiveNote>,
        events: MutableList<MidiEvent>,
    ) {
        val pitch = computeMidiPitch(track, note) ?: return
        val gateTicks = computeGateTicks(durationTicks, note)
        val noteEndTick = beatStartTick + gateTicks
        val key = NoteKey(track.index, voiceIndex, note.string)

        if (note.isTied) {
            val active = activeNotes[key] ?: return
            if (noteEndTick > active.endTick) {
                active.endTick = noteEndTick
            }
            active.endBarIndex = barIndex
            active.endBeatIndex = beatIndex
            if (note.effects.bendPoints.isNotEmpty()) {
                emitBendRamp(
                    points = note.effects.bendPoints,
                    startTick = beatStartTick,
                    gateTicks = gateTicks,
                    barIndex = barIndex,
                    beatIndex = beatIndex,
                    channel = active.channel,
                    trackIndex = track.index,
                    events = events,
                )
                active.hasBend = true
            }
            return
        }

        val existing = activeNotes[key]
        if (existing != null) {
            if (existing.endTick > beatStartTick) {
                existing.endTick = beatStartTick
            }
            flushActiveNote(activeNotes, key, events)
        }

        val velocity = computeVelocity(beat, note)
        val grace = note.effects.graceNote
        var mainNoteOnTick = beatStartTick
        if (grace != null && !track.isPercussion && !note.isDead && note.string in 1..track.strings.size) {
            val graceTicks = minOf(durationTicks / 4L, 120L).coerceAtLeast(30L)
            val baseStringMidi = track.strings[note.string - 1]
            val gracePitch = (baseStringMidi + track.capo + grace.fret).coerceIn(0, 127)
            if (grace.onBeat || beatStartTick == 0L) {
                events.add(
                    MidiEvent.NoteOn(
                        tick = beatStartTick,
                        barIndex = barIndex,
                        beatIndex = beatIndex,
                        channel = channel,
                        pitch = gracePitch,
                        velocity = velocity,
                        trackIndex = track.index,
                    ),
                )
                events.add(
                    MidiEvent.NoteOff(
                        tick = beatStartTick + graceTicks,
                        barIndex = barIndex,
                        beatIndex = beatIndex,
                        channel = channel,
                        pitch = gracePitch,
                        trackIndex = track.index,
                    ),
                )
                mainNoteOnTick = beatStartTick + minOf(graceTicks, (noteEndTick - beatStartTick - 1L).coerceAtLeast(0L))
            } else {
                val graceStartTick = (beatStartTick - graceTicks).coerceAtLeast(0L)
                events.add(
                    MidiEvent.NoteOn(
                        tick = graceStartTick,
                        barIndex = barIndex,
                        beatIndex = beatIndex,
                        channel = channel,
                        pitch = gracePitch,
                        velocity = velocity,
                        trackIndex = track.index,
                    ),
                )
                events.add(
                    MidiEvent.NoteOff(
                        tick = beatStartTick,
                        barIndex = barIndex,
                        beatIndex = beatIndex,
                        channel = channel,
                        pitch = gracePitch,
                        trackIndex = track.index,
                    ),
                )
            }
        }

        events.add(
            MidiEvent.NoteOn(
                tick = mainNoteOnTick,
                barIndex = barIndex,
                beatIndex = beatIndex,
                channel = channel,
                pitch = pitch,
                velocity = velocity,
                trackIndex = track.index,
            ),
        )

        val hasBend = note.effects.bendPoints.isNotEmpty()
        if (hasBend) {
            emitBendRamp(
                points = note.effects.bendPoints,
                startTick = mainNoteOnTick,
                gateTicks = (noteEndTick - mainNoteOnTick).coerceAtLeast(1L),
                barIndex = barIndex,
                beatIndex = beatIndex,
                channel = channel,
                trackIndex = track.index,
                events = events,
            )
        }

        activeNotes[key] = ActiveNote(
            channel = channel,
            pitch = pitch,
            trackIndex = track.index,
            endTick = noteEndTick,
            endBarIndex = barIndex,
            endBeatIndex = beatIndex,
            hasBend = hasBend,
        )
    }

    private fun flushVoiceActiveNotes(
        activeNotes: MutableMap<NoteKey, ActiveNote>,
        trackIndex: Int,
        voiceIndex: Int,
        beforeTick: Long,
        events: MutableList<MidiEvent>,
    ) {
        val matching = activeNotes.keys.filter {
            it.trackIndex == trackIndex && it.voiceIndex == voiceIndex
        }
        for (key in matching) {
            val active = activeNotes[key] ?: continue
            if (active.endTick > beforeTick) {
                active.endTick = beforeTick
            }
            flushActiveNote(activeNotes, key, events)
        }
    }

    private fun flushActiveNote(
        activeNotes: MutableMap<NoteKey, ActiveNote>,
        key: NoteKey,
        events: MutableList<MidiEvent>,
    ) {
        val active = activeNotes.remove(key) ?: return
        events.add(
            MidiEvent.NoteOff(
                tick = active.endTick,
                barIndex = active.endBarIndex,
                beatIndex = active.endBeatIndex,
                channel = active.channel,
                pitch = active.pitch,
                trackIndex = active.trackIndex,
            ),
        )
        if (active.hasBend) {
            events.add(
                MidiEvent.PitchBend(
                    tick = active.endTick,
                    barIndex = active.endBarIndex,
                    beatIndex = active.endBeatIndex,
                    channel = active.channel,
                    value = 8192,
                    trackIndex = active.trackIndex,
                ),
            )
        }
    }

    private fun emitTremoloBarRamp(
        points: List<BendPoint>,
        startTick: Long,
        beatTicks: Long,
        barIndex: Int,
        beatIndex: Int,
        channel: Int,
        trackIndex: Int,
        events: MutableList<MidiEvent>,
    ) {
        val beforeSize = events.size
        emitBendRamp(
            points = points,
            startTick = startTick,
            gateTicks = beatTicks,
            barIndex = barIndex,
            beatIndex = beatIndex,
            channel = channel,
            trackIndex = trackIndex,
            events = events,
        )
        val endTick = startTick + beatTicks
        val lastEmitted = if (events.size > beforeSize) events.last() as? MidiEvent.PitchBend else null
        if (lastEmitted == null || lastEmitted.tick != endTick || lastEmitted.value != 8192) {
            events.add(
                MidiEvent.PitchBend(
                    tick = endTick,
                    barIndex = barIndex,
                    beatIndex = beatIndex,
                    channel = channel,
                    value = 8192,
                    trackIndex = trackIndex,
                ),
            )
        }
    }

    private fun emitBendRamp(
        points: List<BendPoint>,
        startTick: Long,
        gateTicks: Long,
        barIndex: Int,
        beatIndex: Int,
        channel: Int,
        trackIndex: Int,
        events: MutableList<MidiEvent>,
    ) {
        val sorted = points.sortedBy { it.position }
        if (sorted.isEmpty()) return

        val posScale = if (sorted.any { it.position > 60 }) 100.0 else 60.0
        val mapped = sorted.map { p ->
            val t = ((p.position.coerceAtLeast(0) / posScale) * gateTicks)
                .roundToLong()
                .coerceIn(0L, gateTicks)
            val b = (8192 + (p.value * 2048.0 / 100.0).roundToInt()).coerceIn(0, 16383)
            t to b
        }

        var lastTick = -1L
        var lastVal = -1

        fun emitIfChanged(tick: Long, bendVal: Int) {
            if (tick == lastTick && bendVal == lastVal) return
            if (bendVal == lastVal && lastTick >= 0L) return
            events.add(
                MidiEvent.PitchBend(
                    tick = tick,
                    barIndex = barIndex,
                    beatIndex = beatIndex,
                    channel = channel,
                    value = bendVal,
                    trackIndex = trackIndex,
                ),
            )
            lastTick = tick
            lastVal = bendVal
        }

        val (firstOffset, firstBend) = mapped.first()
        emitIfChanged(startTick + firstOffset, firstBend)

        for (i in 0 until mapped.size - 1) {
            val (t0, b0) = mapped[i]
            val (t1, b1) = mapped[i + 1]
            if (t1 > t0 && b1 != b0) {
                val steps = ((t1 - t0) / 30L).toInt().coerceIn(1, 16)
                for (s in 1 until steps) {
                    val frac = s.toDouble() / steps
                    val tick = startTick + t0 + ((t1 - t0) * frac).roundToLong()
                    val bend = (b0 + ((b1 - b0) * frac).roundToInt()).coerceIn(0, 16383)
                    emitIfChanged(tick, bend)
                }
            }
            emitIfChanged(startTick + t1, b1)
        }
    }

    private fun emitBeatMarkersForBar(
        score: Score,
        mbIndex: Int,
        barStartTick: Long,
        events: MutableList<MidiEvent>,
    ) {
        val primaryTrack = score.tracks.firstOrNull { track ->
            val bar = findBar(track, mbIndex)
            val v0 = bar?.voices?.firstOrNull()
            v0 != null && v0.beats.any { !it.isEmpty }
        } ?: score.tracks.firstOrNull()

        val beats = primaryTrack
            ?.let { findBar(it, mbIndex)?.voices?.firstOrNull()?.beats }
            ?.takeIf { it.isNotEmpty() }

        if (beats == null) {
            events.add(MidiEvent.BeatMarker(tick = barStartTick, barIndex = mbIndex, beatIndex = 0))
            return
        }

        var tick = barStartTick
        for (beatIdx in beats.indices) {
            val beat = beats[beatIdx]
            events.add(MidiEvent.BeatMarker(tick = tick, barIndex = mbIndex, beatIndex = beatIdx))
            tick += computeBeatTicks(beat)
        }
    }

    internal fun unrollMasterBars(masterBars: List<MasterBar>): List<Int> =
        expandPlayOrder(masterBars)

    internal fun expandPlayOrder(masterBars: List<MasterBar>): List<Int> {
        if (masterBars.isEmpty()) return emptyList()
        val maxBars = (masterBars.size * 8).coerceAtLeast(1)
        val maxJumps = (masterBars.size * 4).coerceAtLeast(1)
        val order = ArrayList<Int>(masterBars.size)
        val repeatTaken = IntArray(masterBars.size)

        var idx = 0
        var repeatStart = 0
        var pass = 1
        var inAltEnding = false
        var hasJumped = false
        var hasTakenToCoda = false
        var jumpCount = 0

        while (idx < masterBars.size && order.size < maxBars) {
            val mb = masterBars[idx]

            if (mb.alternateEndingMask != 0) {
                val passBit = 1 shl (pass - 1).coerceIn(0, 30)
                if ((mb.alternateEndingMask and passBit) == 0) {
                    idx++
                    continue
                }
                inAltEnding = true
            } else if (inAltEnding) {
                inAltEnding = false
                pass = 1
                repeatStart = idx
            }

            if (mb.isRepeatStart && pass == 1) {
                repeatStart = idx
            }

            order.add(idx)

            val totalPasses = when {
                mb.repeatCount <= 0 -> 1
                mb.repeatCount == 1 -> 2
                else -> mb.repeatCount
            }

            if (mb.repeatCount > 0 && repeatTaken[idx] < totalPasses - 1) {
                repeatTaken[idx]++
                pass++
                inAltEnding = false
                idx = repeatStart
                continue
            }

            if (mb.repeatCount > 0) {
                pass = 1
                inAltEnding = false
                repeatStart = idx + 1
            }

            val dirs = mb.directions
            if (hasJumped && BarDirection.FINE in dirs) {
                break
            }

            if (hasJumped && !hasTakenToCoda && BarDirection.TO_CODA in dirs && jumpCount < maxJumps) {
                val codaIdx = masterBars.indexOfFirst { BarDirection.CODA in it.directions }
                if (codaIdx >= 0) {
                    hasTakenToCoda = true
                    jumpCount++
                    pass = 1
                    inAltEnding = false
                    repeatStart = codaIdx
                    idx = codaIdx
                    continue
                }
            }

            if (!hasJumped && jumpCount < maxJumps) {
                val jumpTarget = when {
                    BarDirection.DC in dirs || BarDirection.DC_AL_FINE in dirs || BarDirection.DC_AL_CODA in dirs -> 0
                    BarDirection.DS in dirs || BarDirection.DS_AL_CODA in dirs || BarDirection.DS_AL_FINE in dirs -> {
                        val segnoIdx = masterBars.indexOfFirst { BarDirection.SEGNO in it.directions }
                        if (segnoIdx >= 0) segnoIdx else 0
                    }
                    else -> -1
                }
                if (jumpTarget >= 0) {
                    hasJumped = true
                    jumpCount++
                    pass = 1
                    inAltEnding = false
                    repeatStart = jumpTarget
                    idx = jumpTarget
                    continue
                }
            }

            idx++
        }

        return order
    }

    private fun resolveMidiChannel(track: Track): Int {
        if (track.isPercussion) return 9
        val candidate = if (track.channel >= 1) {
            (track.channel - 1).coerceIn(0, 15)
        } else {
            (track.index % 15).coerceIn(0, 14)
        }
        return if (candidate == 9) {
            val fallback = (track.index % 15).coerceIn(0, 14)
            if (fallback == 9) 10 else fallback
        } else {
            candidate
        }
    }

    private fun resolveProgram(score: Score, track: Track): Int {
        if (track.isPercussion) return 0
        val midiChannel = if (score.midiChannels.size == 64) {
            val portIdx = ((track.port - 1).coerceAtLeast(0)) * 16 + (track.channel - 1)
            score.midiChannels.getOrNull(portIdx)
                ?: score.midiChannels.getOrNull(track.channel - 1)
        } else {
            score.midiChannels.getOrNull(track.index)
                ?: score.midiChannels.getOrNull(track.channel - 1)
        }
        return (midiChannel?.instrument ?: 25).coerceIn(0, 127)
    }

    private fun computeNominalBarTicks(masterBar: MasterBar): Long {
        val num = masterBar.timeSignature.numerator.coerceAtLeast(1).toLong()
        val den = masterBar.timeSignature.denominator.coerceAtLeast(1).toLong()
        return ((PPQ * 4L * num) / den).coerceAtLeast(1L)
    }

    internal fun computeBeatTicks(beat: Beat): Long = beatTicks(beat)

    private fun computeMidiPitch(track: Track, note: Note): Int? {
        if (track.isPercussion) {
            return note.fret.coerceIn(0, 127)
        }
        if (note.string !in 1..track.strings.size) {
            return null
        }
        return (track.strings[note.string - 1] + track.capo + note.fret).coerceIn(0, 127)
    }

    private fun computeGateTicks(durationTicks: Long, note: Note): Long {
        if (note.isDead) return minOf(durationTicks, 60L).coerceAtLeast(1L)
        if (note.effects.staccato) return ((durationTicks * 45L) / 100L).coerceAtLeast(1L)
        if (note.effects.palmMute) return ((durationTicks * 55L) / 100L).coerceAtLeast(1L)
        return durationTicks.coerceAtLeast(1L)
    }

    private fun computeVelocity(beat: Beat, note: Note): Int {
        var vel = (if (note.dynamic > 0) note.dynamic else beat.dynamic).toDouble()
        if (note.effects.accent) vel *= 1.15
        if (note.effects.heavyAccent) vel *= 1.25
        if (note.isDead) vel *= 0.7
        if (note.isGhost) vel *= 0.6
        val autoVolume = beat.automation?.volume
        if (autoVolume != null) {
            vel *= (autoVolume.coerceIn(0, 127) / 127f).toDouble()
        }
        return vel.roundToInt().coerceIn(1, 127)
    }

    private fun eventPriority(event: MidiEvent): Int = when (event) {
        is MidiEvent.ProgramChange -> 0
        is MidiEvent.TempoChange -> 1
        is MidiEvent.NoteOff -> 2
        is MidiEvent.PitchBend -> 3
        is MidiEvent.NoteOn -> 4
        is MidiEvent.BeatMarker -> 5
    }
}
