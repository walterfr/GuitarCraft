package com.guitarcraft.edit

import com.guitarcraft.model.Bar
import com.guitarcraft.model.BarDirection
import com.guitarcraft.model.BarlineStyle
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BeatAutomation
import com.guitarcraft.model.BendPoint
import com.guitarcraft.model.BrushDirection
import com.guitarcraft.model.Duration
import com.guitarcraft.model.ForcedAccidental
import com.guitarcraft.model.GraceNote
import com.guitarcraft.model.HarmonicType
import com.guitarcraft.model.LeftHandFinger
import com.guitarcraft.model.LyricLine
import com.guitarcraft.model.Marker
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.MidiChannel
import com.guitarcraft.model.Note
import com.guitarcraft.model.PickStroke
import com.guitarcraft.model.RightHandFinger
import com.guitarcraft.model.Score
import com.guitarcraft.model.SlideType
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.TrackFx
import com.guitarcraft.model.TripletFeel
import com.guitarcraft.model.Tuplet
import com.guitarcraft.model.Voice
import kotlin.math.abs
import kotlin.math.max

/** Named bend contour presets used by [ScoreEditor.setNoteBendPreset]. */
enum class BendPreset(
    val label: String,
    val points: List<BendPoint>,
) {
    NONE("Off", emptyList()),
    QUARTER("1/4", listOf(BendPoint(0, 0), BendPoint(50, 25), BendPoint(100, 25))),
    HALF("1/2", listOf(BendPoint(0, 0), BendPoint(50, 50), BendPoint(100, 50))),
    FULL("Full", listOf(BendPoint(0, 0), BendPoint(50, 100), BendPoint(100, 100))),
    FULL_RELEASE("Rel", listOf(BendPoint(0, 0), BendPoint(40, 100), BendPoint(80, 0), BendPoint(100, 0))),
    PRE_BEND("Pre", listOf(BendPoint(0, 100), BendPoint(100, 100))),
    ONE_AND_HALF("1.5", listOf(BendPoint(0, 0), BendPoint(50, 150), BendPoint(100, 150))),
}

/** Cursor identifying the active selection in a [Score]. */
data class ScoreCursor(
    val trackIndex: Int = 0,
    val barIndex: Int = 0,
    val voiceIndex: Int = 0,
    val beatIndex: Int = 0,
    val string: Int = 1,
)

/** Position of a beat within a track voice. */
data class BeatPosition(val barIndex: Int, val beatIndex: Int) : Comparable<BeatPosition> {
    override fun compareTo(other: BeatPosition): Int =
        compareValuesBy(this, other, { it.barIndex }, { it.beatIndex })
}

/** Contiguous beat range selection within a single track and voice. */
data class BeatSelection(
    val trackIndex: Int,
    val voiceIndex: Int,
    val anchor: BeatPosition,
    val focus: BeatPosition,
) {
    val start: BeatPosition get() = minOf(anchor, focus)
    val end: BeatPosition get() = maxOf(anchor, focus)

    fun contains(barIndex: Int, beatIndex: Int): Boolean {
        val pos = BeatPosition(barIndex, beatIndex)
        return pos in start..end
    }
}

/** Reversible edit operation on an immutable [Score]. */
interface ScoreCommand {
    val description: String
    fun execute(score: Score): Score
    fun undo(score: Score): Score
}

/** Bounded undo/redo command stack operating on immutable [Score] instances. */
class CommandStack(private val maxDepth: Int = 200) {
    init {
        require(maxDepth > 0) { "maxDepth must be positive" }
    }

    private val undoStack = ArrayDeque<ScoreCommand>()
    private val redoStack = ArrayDeque<ScoreCommand>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoDescription: String? get() = undoStack.lastOrNull()?.description
    val redoDescription: String? get() = redoStack.lastOrNull()?.description

    fun apply(current: Score, command: ScoreCommand): Score {
        val next = command.execute(current)
        undoStack.addLast(command)
        if (undoStack.size > maxDepth) {
            undoStack.removeFirst()
        }
        redoStack.clear()
        return next
    }

    fun undo(current: Score): Score {
        if (undoStack.isEmpty()) return current
        val command = undoStack.removeLast()
        redoStack.addLast(command)
        return command.undo(current)
    }

    fun redo(current: Score): Score {
        if (redoStack.isEmpty()) return current
        val command = redoStack.removeLast()
        undoStack.addLast(command)
        return command.execute(current)
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}

private class SnapshotCommand(
    override val description: String,
    private val before: Score,
    private val after: Score,
) : ScoreCommand {
    override fun execute(score: Score): Score = after
    override fun undo(score: Score): Score = before
}

/** Stateful tablature editor with cursor navigation and undo/redo history. */
class ScoreEditor(
    initialScore: Score,
    initialCursor: ScoreCursor = ScoreCursor(),
) {
    private val commandStack = CommandStack()

    var score: Score = initialScore
        private set

    var cursor: ScoreCursor = clampCursor(initialScore, initialCursor)
        private set

    var selection: BeatSelection? = null
        private set

    val canUndo: Boolean get() = commandStack.canUndo
    val canRedo: Boolean get() = commandStack.canRedo
    val undoDescription: String? get() = commandStack.undoDescription
    val redoDescription: String? get() = commandStack.redoDescription

    fun reset(newScore: Score, newCursor: ScoreCursor = ScoreCursor()) {
        commandStack.clear()
        score = newScore
        cursor = clampCursor(newScore, newCursor)
        selection = null
    }

    fun clearSelection() {
        selection = null
    }

    fun moveLeft() {
        selection = null
        cursor = stepLeft(clampCursor(score, cursor))
    }

    fun moveRight() {
        selection = null
        cursor = stepRight(clampCursor(score, cursor))
    }

    fun extendSelectionLeft() = extendSelection(stepLeft(clampCursor(score, cursor)))

    fun extendSelectionRight() = extendSelection(stepRight(clampCursor(score, cursor)))

    /** Extends (or starts) the selection from the current anchor to the given beat; used by pointer drag. */
    fun extendSelectionTo(barIndex: Int, beatIndex: Int) {
        val c = clampCursor(score, cursor)
        extendSelection(clampCursor(score, c.copy(barIndex = barIndex, beatIndex = beatIndex)))
    }

    fun moveUp() {
        val c = clampCursor(score, cursor)
        cursor = clampCursor(score, c.copy(string = c.string - 1))
    }

    fun moveDown() {
        val c = clampCursor(score, cursor)
        cursor = clampCursor(score, c.copy(string = c.string + 1))
    }

    fun selectTrack(trackIndex: Int) {
        selection = null
        cursor = clampCursor(score, cursor.copy(trackIndex = trackIndex))
    }

    fun setCursor(barIndex: Int, beatIndex: Int, string: Int) {
        selection = null
        cursor = clampCursor(score, cursor.copy(barIndex = barIndex, beatIndex = beatIndex, string = string))
    }

    fun setFret(fret: Int) {
        val track = currentTrack() ?: return
        val clampedFret = fret.coerceIn(0, max(0, track.fretCount))
        val targetString = cursor.string
        editCurrentBeat("Set fret $clampedFret") { beat ->
            val existingIndex = beat.notes.indexOfFirst { it.string == targetString }
            val updatedNotes = if (existingIndex >= 0) {
                beat.notes.mapIndexed { idx, note ->
                    if (idx == existingIndex) note.copy(fret = clampedFret) else note
                }
            } else {
                (beat.notes + Note(string = targetString, fret = clampedFret)).sortedBy { it.string }
            }
            beat.copy(notes = updatedNotes, isRest = false, isEmpty = false)
        }
    }

    /** Re-fingers the current track (or the selected bar range when [selectionOnly] and a selection exists) as one undo step. */
    fun optimizeFingering(selectionOnly: Boolean = false) {
        val ti = clampCursor(score, cursor).trackIndex
        val track = score.tracks.getOrNull(ti) ?: return
        val sel = selection?.takeIf { selectionOnly && it.trackIndex == ti }
        val range = if (sel != null) sel.start.barIndex..sel.end.barIndex else track.bars.indices
        val optimized = optimizeFretPositions(track, range)
        applyCommand("Optimize fingering", score.copy(tracks = score.tracks.mapIndexed { i, t -> if (i == ti) optimized else t }))
    }

    fun setMidiNoteOnCursor(midi: Int) {
        val c = clampCursor(score, cursor)
        val track = score.tracks.getOrNull(c.trackIndex) ?: return
        if (track.isPercussion) {
            enterDrum(midi, toggle = false)
            return
        }

        if (track.strings.isEmpty()) return
        val maxFret = max(0, track.fretCount)
        val candidates = track.strings.indices.mapNotNull { sIdx ->
            val fret = midi - track.capo - track.strings[sIdx]
            if (fret in 0..maxFret) (sIdx + 1) to fret else null
        }
        if (candidates.isEmpty()) return

        val chosen = candidates.minWith(
            compareBy<Pair<Int, Int>>(
                { if (it.first == c.string) 0 else 1 },
                { it.second },
                { abs(it.first - c.string) },
                { it.first },
            ),
        )
        val targetString = chosen.first
        val targetFret = chosen.second
        editCurrentBeat("Set MIDI note $midi") { beat ->
            val existingIndex = beat.notes.indexOfFirst { it.string == targetString }
            val updatedNotes = if (existingIndex >= 0) {
                beat.notes.mapIndexed { idx, note ->
                    if (idx == existingIndex) note.copy(fret = targetFret) else note
                }
            } else {
                (beat.notes + Note(string = targetString, fret = targetFret)).sortedBy { it.string }
            }
            beat.copy(notes = updatedNotes, isRest = false, isEmpty = false)
        }
        cursor = clampCursor(score, c.copy(string = targetString))
    }

    /** Drum pad: switches the drum [midi] on or off in the beat under the cursor (one undo step). */
    fun toggleDrumOnCursor(midi: Int) {
        if (score.tracks.getOrNull(clampCursor(score, cursor).trackIndex)?.isPercussion == true) enterDrum(midi, toggle = true)
    }

    /**
     * Adds drum [midi] on the first free line (other drums stay) and moves the cursor there; with [toggle] a drum
     * already in the beat is removed instead, otherwise it stays. Does nothing when every line is taken.
     */
    private fun enterDrum(midi: Int, toggle: Boolean) {
        val c = clampCursor(score, cursor)
        val track = score.tracks.getOrNull(c.trackIndex) ?: return
        val drum = midi.coerceIn(0, 127)
        val notes = currentVoice(score, c)?.beats?.getOrNull(c.beatIndex)?.notes ?: return
        if (notes.any { it.fret == drum }) {
            if (toggle) {
                editCurrentBeat("Remove percussion MIDI $drum") { beat ->
                    val remaining = beat.notes.filterNot { it.fret == drum }
                    beat.copy(notes = remaining, isRest = remaining.isEmpty() || beat.isRest)
                }
            }
            return
        }
        val lines = track.strings.size.takeIf { it > 0 } ?: 6
        val free = (1..lines).firstOrNull { line -> notes.none { it.string == line } } ?: return
        editCurrentBeat("Set percussion MIDI $drum") { beat ->
            beat.copy(notes = (beat.notes + Note(string = free, fret = drum)).sortedBy { it.string }, isRest = false, isEmpty = false)
        }
        cursor = clampCursor(score, c.copy(string = free))
    }

    fun shiftNoteToAdjacentString(deltaString: Int): Boolean {
        if (deltaString == 0) return false
        val c = clampCursor(score, cursor)
        val track = score.tracks.getOrNull(c.trackIndex) ?: return false
        if (track.isPercussion || track.strings.isEmpty()) return false
        val targetString = c.string + deltaString
        if (targetString !in 1..track.strings.size) return false

        val beat = currentVoice(score, c)?.beats?.getOrNull(c.beatIndex) ?: return false
        val note = beat.notes.firstOrNull { it.string == c.string } ?: return false
        if (beat.notes.any { it.string == targetString }) return false

        val oldMidi = track.strings[c.string - 1] + track.capo + note.fret
        val newFret = oldMidi - track.strings[targetString - 1] - track.capo
        if (newFret !in 0..max(0, track.fretCount)) return false

        val nextScore = transformVoice(score, c) { voice ->
            if (c.beatIndex !in voice.beats.indices) {
                voice
            } else {
                voice.copy(
                    beats = voice.beats.mapIndexed { idx, b ->
                        if (idx != c.beatIndex) {
                            b
                        } else {
                            val updatedNotes = b.notes
                                .map { n ->
                                    if (n.string == c.string) n.copy(string = targetString, fret = newFret) else n
                                }
                                .sortedBy { it.string }
                            b.copy(notes = updatedNotes)
                        }
                    },
                )
            }
        } ?: return false

        applyCommand("Shift note to string $targetString", nextScore)
        cursor = clampCursor(score, c.copy(string = targetString))
        return true
    }

    fun deleteNote() {
        val targetString = cursor.string
        editCurrentBeat("Delete note") { beat ->
            val remaining = beat.notes.filterNot { it.string == targetString }
            beat.copy(
                notes = remaining,
                isRest = if (remaining.isEmpty()) true else beat.isRest,
            )
        }
    }

    fun toggleRest() {
        editCurrentBeat("Toggle rest") { beat ->
            beat.copy(notes = emptyList(), isRest = true, isEmpty = false)
        }
    }

    fun setDuration(duration: Duration) {
        editCurrentBeat("Set duration ${duration.name}") { beat ->
            beat.copy(duration = duration)
        }
    }

    fun toggleDot() {
        editCurrentBeat("Toggle dot") { beat ->
            beat.copy(isDotted = !beat.isDotted, isDoubleDotted = false)
        }
    }

    fun toggleDoubleDot() {
        editCurrentBeat("Toggle double dot") { beat ->
            beat.copy(isDoubleDotted = !beat.isDoubleDotted, isDotted = false)
        }
    }

    /** Cycles forced accidental on the cursor note: none -> sharp -> flat -> natural -> none. */
    fun cycleForcedAccidental() = editCurrentNote("Cycle accidental") { note ->
        val all = ForcedAccidental.entries
        note.copy(forcedAccidental = all[(note.forcedAccidental.ordinal + 1) % all.size])
    }

    fun toggleTriplet() {
        editCurrentBeat("Toggle triplet") { beat ->
            val nextTuplet = if (beat.tuplet == TRIPLET_TUPLET) null else TRIPLET_TUPLET
            beat.copy(tuplet = nextTuplet)
        }
    }

    fun insertBeatAfter() {
        val c = clampCursor(score, cursor)
        val insertIndex = c.beatIndex + 1
        val nextScore = transformVoice(score, c) { voice ->
            val clampedIdx = insertIndex.coerceIn(0, voice.beats.size)
            val newBeats = voice.beats.toMutableList().apply {
                add(clampedIdx, Beat(duration = Duration.QUARTER, isRest = true))
            }
            voice.copy(beats = newBeats)
        } ?: return
        applyCommand("Insert beat", nextScore)
        selection = null
        cursor = clampCursor(score, c.copy(beatIndex = insertIndex))
    }

    fun deleteBeat() {
        val c = clampCursor(score, cursor)
        val voice = currentVoice(score, c) ?: return
        if (voice.beats.isEmpty()) return
        if (voice.beats.size > 1) {
            val nextScore = transformVoice(score, c) { v ->
                v.copy(beats = v.beats.filterIndexed { idx, _ -> idx != c.beatIndex })
            } ?: return
            applyCommand("Delete beat", nextScore)
            cursor = clampCursor(score, c)
            selection = clampSelection(score, cursor, selection)
        } else {
            editCurrentBeat("Clear beat to rest") { beat ->
                beat.copy(notes = emptyList(), isRest = true, isEmpty = false)
            }
        }
    }

    fun appendBar() {
        val c = clampCursor(score, cursor)
        val lastMaster = score.masterBars.lastOrNull()
        val newIndex = score.masterBars.size
        val newMasterBar = MasterBar(
            index = newIndex,
            timeSignature = lastMaster?.timeSignature ?: TimeSignature(4, 4),
            keySignature = lastMaster?.keySignature ?: 0,
        )
        val updatedTracks = score.tracks.map { track ->
            val newBar = Bar(
                masterBarIndex = newIndex,
                voices = listOf(Voice(beats = listOf(Beat(duration = Duration.QUARTER, isRest = true)))),
            )
            track.copy(bars = track.bars + newBar)
        }
        val nextScore = score.copy(
            masterBars = score.masterBars + newMasterBar,
            tracks = updatedTracks,
        )
        applyCommand("Append bar", nextScore)
        selection = null
        val targetBarIndex = (score.tracks.getOrNull(c.trackIndex)?.bars?.lastIndex ?: 0)
        cursor = clampCursor(score, c.copy(barIndex = targetBarIndex, voiceIndex = 0, beatIndex = 0))
    }

    fun toggleTie() = editCurrentNote("Toggle tie") { it.copy(isTied = !it.isTied) }

    fun toggleDead() = editCurrentNote("Toggle dead note") { it.copy(isDead = !it.isDead) }

    fun toggleGhost() = editCurrentNote("Toggle ghost note") { it.copy(isGhost = !it.isGhost) }

    fun togglePalmMute() = editCurrentNote("Toggle palm mute") {
        it.copy(effects = it.effects.copy(palmMute = !it.effects.palmMute))
    }

    fun toggleLetRing() = editCurrentNote("Toggle let ring") {
        it.copy(effects = it.effects.copy(letRing = !it.effects.letRing))
    }

    fun toggleVibrato() = editCurrentNote("Toggle vibrato") {
        it.copy(effects = it.effects.copy(vibrato = !it.effects.vibrato))
    }

    fun toggleHammerOnPullOff() = editCurrentNote("Toggle hammer-on/pull-off") {
        it.copy(effects = it.effects.copy(hammerOnPullOff = !it.effects.hammerOnPullOff))
    }

    fun toggleSlide() = editCurrentNote("Toggle slide") { note ->
        val slides = note.effects.slideTypes
        val updated = if (SlideType.LEGATO in slides) slides - SlideType.LEGATO else slides + SlideType.LEGATO
        note.copy(effects = note.effects.copy(slideTypes = updated))
    }

    fun toggleBend() = editCurrentNote("Toggle bend") { note ->
        val updated = if (note.effects.bendPoints.isNotEmpty()) emptyList() else DEFAULT_BEND_POINTS
        note.copy(effects = note.effects.copy(bendPoints = updated))
    }

    fun updateSongMetadata(
        title: String = score.title,
        subtitle: String = score.subtitle,
        artist: String = score.artist,
        album: String = score.album,
        tempo: Int = score.tempo,
    ) {
        val nextScore = score.copy(
            title = title,
            subtitle = subtitle,
            artist = artist,
            album = album,
            tempo = tempo.coerceAtLeast(1),
        )
        applyCommand("Update song metadata", nextScore)
    }

    fun addTrack(
        name: String,
        isPercussion: Boolean = false,
        strings: List<Int> = listOf(64, 59, 55, 50, 45, 40),
        midiProgram: Int = 25,
    ) {
        val c = clampCursor(score, cursor)
        val newIndex = score.tracks.size
        val channel = allocateChannel(score.tracks, isPercussion)
        val effectChannel = if (isPercussion) 10 else nextNonPercussionChannel(channel)
        val barCount = max(1, score.masterBars.size)
        val masterBars = if (score.masterBars.isEmpty()) {
            listOf(MasterBar(index = 0, timeSignature = TimeSignature(4, 4)))
        } else {
            score.masterBars
        }
        val newBars = List(barCount) { idx ->
            Bar(
                masterBarIndex = masterBars.getOrNull(idx)?.index ?: idx,
                voices = listOf(defaultRestVoice()),
            )
        }
        val newTrack = Track(
            index = newIndex,
            name = name.ifBlank { "Track ${newIndex + 1}" },
            isPercussion = isPercussion,
            strings = if (strings.isEmpty()) STANDARD_GUITAR_TUNING else strings,
            channel = channel,
            effectChannel = effectChannel,
            bars = newBars,
        )
        val updatedTracks = score.tracks + newTrack
        val updatedChannels = withTrackProgram(
            midiChannels = score.midiChannels,
            tracks = updatedTracks,
            trackIndex = newIndex,
            program = if (isPercussion) 0 else midiProgram,
        )
        val nextScore = score.copy(
            masterBars = masterBars,
            tracks = updatedTracks,
            midiChannels = updatedChannels,
        )
        applyCommand("Add track ${newTrack.name}", nextScore)
        selection = null
        cursor = clampCursor(score, c.copy(trackIndex = newIndex, voiceIndex = 0, beatIndex = 0, string = 1))
    }

    fun duplicateCurrentTrack() {
        val c = clampCursor(score, cursor)
        val source = score.tracks.getOrNull(c.trackIndex) ?: return
        val newIndex = score.tracks.size
        val channel = allocateChannel(score.tracks, source.isPercussion)
        val effectChannel = if (source.isPercussion) 10 else nextNonPercussionChannel(channel)
        val duplicated = source.copy(
            index = newIndex,
            name = "${source.name} (Copy)",
            port = 1,
            channel = channel,
            effectChannel = effectChannel,
            bars = source.bars.map { bar ->
                bar.copy(voices = bar.voices.map { v -> v.copy(beats = v.beats.toList()) })
            },
        )
        val updatedTracks = score.tracks + duplicated
        val sourceProgram = resolveTrackProgram(score, source)
        val updatedChannels = withTrackProgram(
            midiChannels = score.midiChannels,
            tracks = updatedTracks,
            trackIndex = newIndex,
            program = sourceProgram,
        )
        val nextScore = score.copy(tracks = updatedTracks, midiChannels = updatedChannels)
        applyCommand("Duplicate track ${source.name}", nextScore)
        selection = null
        cursor = clampCursor(score, c.copy(trackIndex = newIndex))
    }

    fun deleteCurrentTrack(): Boolean {
        if (score.tracks.size <= 1) return false
        val c = clampCursor(score, cursor)
        val removed = score.tracks.getOrNull(c.trackIndex) ?: return false
        val remainingTracks = score.tracks
            .filterIndexed { idx, _ -> idx != c.trackIndex }
            .mapIndexed { idx, track -> track.copy(index = idx) }
        val updatedChannels = if (score.midiChannels.size != 64 && c.trackIndex in score.midiChannels.indices) {
            score.midiChannels.filterIndexed { idx, _ -> idx != c.trackIndex }
        } else {
            score.midiChannels
        }
        val nextScore = score.copy(tracks = remainingTracks, midiChannels = updatedChannels)
        applyCommand("Delete track ${removed.name}", nextScore)
        selection = null
        cursor = clampCursor(score, c.copy(trackIndex = c.trackIndex.coerceAtMost(score.tracks.lastIndex)))
        return true
    }

    fun moveCurrentTrack(delta: Int): Boolean {
        if (delta == 0) return false
        val c = clampCursor(score, cursor)
        val fromIdx = c.trackIndex
        val toIdx = fromIdx + delta
        if (fromIdx !in score.tracks.indices || toIdx !in score.tracks.indices) return false

        val mutableTracks = score.tracks.toMutableList()
        val movedTrack = mutableTracks[fromIdx]
        mutableTracks[fromIdx] = mutableTracks[toIdx]
        mutableTracks[toIdx] = movedTrack
        val reindexedTracks = mutableTracks.mapIndexed { idx, track -> track.copy(index = idx) }

        val updatedChannels = if (
            score.midiChannels.size != 64 &&
            fromIdx in score.midiChannels.indices &&
            toIdx in score.midiChannels.indices
        ) {
            score.midiChannels.toMutableList().apply {
                val ch = this[fromIdx]
                this[fromIdx] = this[toIdx]
                this[toIdx] = ch
            }
        } else {
            score.midiChannels
        }

        val nextScore = score.copy(tracks = reindexedTracks, midiChannels = updatedChannels)
        applyCommand("Move track ${movedTrack.name}", nextScore)
        selection = null
        cursor = clampCursor(score, c.copy(trackIndex = toIdx))
        return true
    }

    fun updateCurrentTrack(
        name: String? = null,
        strings: List<Int>? = null,
        capo: Int? = null,
        fretCount: Int? = null,
        isPercussion: Boolean? = null,
        colorRgb: Int? = null,
        midiProgram: Int? = null,
    ) {
        val c = clampCursor(score, cursor)
        val track = score.tracks.getOrNull(c.trackIndex) ?: return
        val newStrings = strings?.takeIf { it.isNotEmpty() } ?: track.strings
        val updatedTrack = track.copy(
            name = name?.takeIf { it.isNotBlank() } ?: track.name,
            strings = newStrings,
            bars = if (newStrings.size < track.strings.size) dropNotesAboveString(track.bars, newStrings.size) else track.bars,
            capo = capo?.coerceAtLeast(0) ?: track.capo,
            fretCount = fretCount?.coerceAtLeast(1) ?: track.fretCount,
            isPercussion = isPercussion ?: track.isPercussion,
            colorRgb = colorRgb ?: track.colorRgb,
        )
        val updatedTracks = score.tracks.mapIndexed { idx, t ->
            if (idx == c.trackIndex) updatedTrack else t
        }
        val updatedChannels = if (midiProgram != null) {
            withTrackProgram(score.midiChannels, updatedTracks, c.trackIndex, midiProgram)
        } else {
            score.midiChannels
        }
        val nextScore = score.copy(tracks = updatedTracks, midiChannels = updatedChannels)
        applyCommand("Update track ${updatedTrack.name}", nextScore)
        cursor = clampCursor(score, c)
    }

    /** Sets the current track's amp/pedalboard effects (values clamped); one undoable command. */
    fun setCurrentTrackFx(fx: TrackFx) {
        val c = clampCursor(score, cursor)
        val track = score.tracks.getOrNull(c.trackIndex) ?: return
        val clean = TrackFx(
            fx.lowDb.coerceIn(-12f, 12f), fx.midDb.coerceIn(-12f, 12f), fx.highDb.coerceIn(-12f, 12f),
            fx.drive.coerceIn(0f, 1f), fx.reverb.coerceIn(0f, 1f),
        )
        if (clean == track.fx) return
        val tracks = score.tracks.mapIndexed { i, t -> if (i == c.trackIndex) t.copy(fx = clean) else t }
        applyCommand("Track effects", score.copy(tracks = tracks))
    }

    /** Shows the current track's standard notation on a treble + bass grand staff (or back to one staff); undoable. */
    fun setCurrentTrackGrandStaff(on: Boolean) {
        val c = clampCursor(score, cursor)
        val track = score.tracks.getOrNull(c.trackIndex) ?: return
        if (on == track.grandStaff) return
        val tracks = score.tracks.mapIndexed { i, t -> if (i == c.trackIndex) t.copy(grandStaff = on) else t }
        applyCommand("Grand staff", score.copy(tracks = tracks))
    }

    /** Replaces the current track's lyrics (blank lines dropped); undoable. */
    fun setCurrentTrackLyrics(lines: List<LyricLine>) {
        val c = clampCursor(score, cursor)
        val track = score.tracks.getOrNull(c.trackIndex) ?: return
        val clean = lines.filter { it.text.isNotBlank() }.map { it.copy(startBar = it.startBar.coerceAtLeast(0)) }
        if (clean == track.lyrics) return
        val tracks = score.tracks.mapIndexed { i, t -> if (i == c.trackIndex) t.copy(lyrics = clean) else t }
        applyCommand("Edit lyrics", score.copy(tracks = tracks))
    }

    /** Removes notes on strings above [max]; beats left without notes become rests. */
    private fun dropNotesAboveString(bars: List<Bar>, max: Int): List<Bar> = bars.map { bar ->
        bar.copy(voices = bar.voices.map { v ->
            v.copy(beats = v.beats.map { b ->
                val kept = b.notes.filter { it.string <= max }
                if (kept.size == b.notes.size) b
                else if (kept.isEmpty()) b.copy(notes = kept, isRest = true, isEmpty = false)
                else b.copy(notes = kept)
            })
        })
    }

    fun insertBarAt(barIndex: Int = cursor.barIndex) {
        val c = clampCursor(score, cursor)
        val insertIdx = barIndex.coerceIn(0, score.masterBars.size)
        val template = score.masterBars.getOrNull(insertIdx)
            ?: score.masterBars.getOrNull((insertIdx - 1).coerceAtLeast(0))
        val newMaster = MasterBar(
            index = insertIdx,
            timeSignature = template?.timeSignature ?: TimeSignature(4, 4),
            keySignature = template?.keySignature ?: 0,
            tripletFeel = template?.tripletFeel ?: TripletFeel.NONE,
        )
        val updatedMasterBars = score.masterBars.toMutableList().apply {
            add(insertIdx, newMaster)
        }.mapIndexed { idx, mb -> mb.copy(index = idx) }

        val updatedTracks = score.tracks.map { track ->
            val trackInsertIdx = insertIdx.coerceIn(0, track.bars.size)
            val newBar = Bar(
                masterBarIndex = trackInsertIdx,
                voices = listOf(defaultRestVoice()),
            )
            val updatedBars = track.bars.toMutableList().apply {
                add(trackInsertIdx, newBar)
            }.mapIndexed { idx, bar -> bar.copy(masterBarIndex = idx) }
            track.copy(bars = updatedBars)
        }

        val nextScore = score.copy(masterBars = updatedMasterBars, tracks = updatedTracks)
        applyCommand("Insert bar at ${insertIdx + 1}", nextScore)
        cursor = clampCursor(score, c.copy(barIndex = insertIdx, voiceIndex = 0, beatIndex = 0))
        selection = clampSelection(score, cursor, selection)
    }

    fun deleteBarAt(barIndex: Int = cursor.barIndex): Boolean {
        if (score.masterBars.size <= 1) return false
        val c = clampCursor(score, cursor)
        val targetIdx = barIndex.coerceIn(0, score.masterBars.lastIndex)
        val updatedMasterBars = score.masterBars
            .filterIndexed { idx, _ -> idx != targetIdx }
            .mapIndexed { idx, mb -> mb.copy(index = idx) }
        val updatedTracks = score.tracks.map { track ->
            val updatedBars = if (targetIdx in track.bars.indices) {
                track.bars.filterIndexed { idx, _ -> idx != targetIdx }
            } else {
                track.bars.filterNot { it.masterBarIndex == targetIdx }
            }.mapIndexed { idx, bar -> bar.copy(masterBarIndex = idx) }
            track.copy(bars = updatedBars)
        }
        val nextScore = score.copy(masterBars = updatedMasterBars, tracks = updatedTracks)
        applyCommand("Delete bar ${targetIdx + 1}", nextScore)
        cursor = clampCursor(
            score,
            c.copy(barIndex = targetIdx.coerceAtMost(score.masterBars.lastIndex), voiceIndex = 0, beatIndex = 0),
        )
        selection = clampSelection(score, cursor, selection)
        return true
    }

    fun updateMasterBar(
        barIndex: Int = cursor.barIndex,
        timeSignature: TimeSignature? = null,
        keySignature: Int? = null,
        isRepeatStart: Boolean? = null,
        repeatCount: Int? = null,
        alternateEndingMask: Int? = null,
        markerTitle: String? = null,
        clearMarker: Boolean = false,
        tripletFeel: TripletFeel? = null,
        isFreeTime: Boolean? = null,
        isAnacrusis: Boolean? = null,
        barline: BarlineStyle? = null,
    ) {
        if (score.masterBars.isEmpty()) return
        val targetIdx = barIndex.coerceIn(0, score.masterBars.lastIndex)
        val mb = score.masterBars[targetIdx]
        val nextMarker = when {
            clearMarker -> null
            markerTitle != null -> {
                val trimmed = markerTitle.trim()
                if (trimmed.isEmpty()) null else Marker(trimmed, mb.marker?.colorRgb ?: DEFAULT_MARKER_COLOR)
            }
            else -> mb.marker
        }
        val updatedMb = mb.copy(
            timeSignature = timeSignature ?: mb.timeSignature,
            keySignature = keySignature?.coerceIn(-7, 7) ?: mb.keySignature,
            isRepeatStart = isRepeatStart ?: mb.isRepeatStart,
            repeatCount = repeatCount?.coerceAtLeast(0) ?: mb.repeatCount,
            alternateEndingMask = alternateEndingMask ?: mb.alternateEndingMask,
            marker = nextMarker,
            tripletFeel = tripletFeel ?: mb.tripletFeel,
            isFreeTime = isFreeTime ?: mb.isFreeTime,
            // pickup only makes sense on the first bar
            isAnacrusis = if (targetIdx == 0) isAnacrusis ?: mb.isAnacrusis else false,
            barline = barline ?: mb.barline,
            isDoubleBar = if (barline != null) barline == BarlineStyle.DOUBLE else mb.isDoubleBar,
        )
        val updatedMasterBars = score.masterBars.mapIndexed { idx, item ->
            if (idx == targetIdx) updatedMb else item
        }
        applyCommand("Update bar ${targetIdx + 1}", score.copy(masterBars = updatedMasterBars))
    }

    fun toggleFreeTime() {
        val mb = score.masterBars.getOrNull(cursor.barIndex) ?: return
        updateMasterBar(isFreeTime = !mb.isFreeTime)
    }

    fun toggleAnacrusis() {
        val mb = score.masterBars.firstOrNull() ?: return
        updateMasterBar(barIndex = 0, isAnacrusis = !mb.isAnacrusis)
    }

    fun setBarline(style: BarlineStyle) = updateMasterBar(barline = style)

    /**
     * Sets the manual Design Mode width scale (clamped to [MasterBar.MIN_WIDTH_SCALE]..[MasterBar.MAX_WIDTH_SCALE])
     * on [bars] as one undoable command. Defaults to the selected bar range, else the cursor bar.
     */
    fun setBarWidthScale(
        scale: Float,
        bars: IntRange = selection?.let { it.start.barIndex..it.end.barIndex } ?: cursor.barIndex..cursor.barIndex,
    ) {
        val clamped = if (scale.isFinite()) scale.coerceIn(MasterBar.MIN_WIDTH_SCALE, MasterBar.MAX_WIDTH_SCALE) else 1f
        val masterBars = score.masterBars.mapIndexed { idx, mb ->
            if (idx in bars) mb.copy(widthScale = clamped) else mb
        }
        applyCommand("Set bar width", score.copy(masterBars = masterBars))
    }

    fun resetBarWidthScale(bars: IntRange = selection?.let { it.start.barIndex..it.end.barIndex } ?: cursor.barIndex..cursor.barIndex) =
        setBarWidthScale(1f, bars)

    fun toggleMasterBarDirection(direction: BarDirection) {
        if (score.masterBars.isEmpty()) return
        val targetIdx = cursor.barIndex.coerceIn(0, score.masterBars.lastIndex)
        val mb = score.masterBars[targetIdx]
        val nextDirections = if (direction in mb.directions) {
            mb.directions - direction
        } else {
            mb.directions + direction
        }
        val updatedMasterBars = score.masterBars.mapIndexed { idx, item ->
            if (idx == targetIdx) item.copy(directions = nextDirections) else item
        }
        applyCommand("Toggle direction ${direction.name}", score.copy(masterBars = updatedMasterBars))
    }

    fun selectVoice(voiceIndex: Int) {
        val targetVoice = voiceIndex.coerceIn(0, 3)
        val c = clampCursor(score, cursor)
        val track = score.tracks.getOrNull(c.trackIndex) ?: return
        val bar = track.bars.getOrNull(c.barIndex) ?: return
        if (targetVoice != c.voiceIndex) {
            selection = null
        }
        if (targetVoice >= bar.voices.size) {
            val paddedVoices = bar.voices.toMutableList().apply {
                while (size <= targetVoice) add(defaultRestVoice())
            }
            val updatedBars = track.bars.mapIndexed { idx, b ->
                if (idx == c.barIndex) b.copy(voices = paddedVoices) else b
            }
            val updatedTracks = score.tracks.mapIndexed { idx, t ->
                if (idx == c.trackIndex) t.copy(bars = updatedBars) else t
            }
            applyCommand("Add voice ${targetVoice + 1}", score.copy(tracks = updatedTracks))
        }
        cursor = clampCursor(score, c.copy(voiceIndex = targetVoice))
    }

    fun setChordName(chordName: String?) {
        val normalized = chordName?.trim()?.takeIf { it.isNotEmpty() }
        editCurrentBeat(if (normalized == null) "Clear chord" else "Set chord $normalized") { beat ->
            beat.copy(chordName = normalized)
        }
    }

    fun setBeatText(text: String?) {
        val normalized = text?.trim()?.takeIf { it.isNotEmpty() }
        editCurrentBeat(if (normalized == null) "Clear text" else "Set text") { beat ->
            beat.copy(text = normalized)
        }
    }

    fun setBeatDynamic(dynamic: Int) {
        val clamped = dynamic.coerceIn(1, 127)
        editCurrentBeat("Set dynamic $clamped") { beat ->
            beat.copy(
                dynamic = clamped,
                notes = beat.notes.map { it.copy(dynamic = clamped) },
            )
        }
    }

    fun setNoteBendPreset(preset: BendPreset) = editCurrentNote("Set bend ${preset.label}") { note ->
        note.copy(effects = note.effects.copy(bendPoints = preset.points))
    }

    fun setNoteBendPoints(points: List<BendPoint>) {
        val normalized = normalizeBendPoints(points, minValue = 0, maxValue = 300)
        editCurrentNote("Edit bend curve") { note ->
            note.copy(effects = note.effects.copy(bendPoints = normalized))
        }
    }

    fun setBeatAutomation(automation: BeatAutomation?) {
        editCurrentBeat(if (automation == null) "Clear beat automation" else "Set beat automation") { beat ->
            beat.copy(automation = automation)
        }
    }

    fun setBeatTremoloBar(points: List<BendPoint>) {
        val normalized = normalizeBendPoints(points, minValue = -600, maxValue = 300)
        editCurrentBeat(if (normalized.isEmpty()) "Clear tremolo bar" else "Edit tremolo bar") { beat ->
            beat.copy(effects = beat.effects.copy(tremoloBar = normalized))
        }
    }

    fun setNoteSlide(slideType: SlideType?) = editCurrentNote(
        if (slideType == null) "Clear slide" else "Set slide ${slideType.name}",
    ) { note ->
        val updated = if (slideType == null) emptySet() else setOf(slideType)
        note.copy(effects = note.effects.copy(slideTypes = updated))
    }

    fun setNoteHarmonic(harmonic: HarmonicType?) = editCurrentNote(
        if (harmonic == null) "Clear harmonic" else "Set harmonic ${harmonic.name}",
    ) { note ->
        note.copy(effects = note.effects.copy(harmonic = harmonic))
    }

    fun toggleStaccato() = editCurrentNote("Toggle staccato") {
        it.copy(effects = it.effects.copy(staccato = !it.effects.staccato))
    }

    fun toggleAccent() = editCurrentNote("Toggle accent") {
        it.copy(effects = it.effects.copy(accent = !it.effects.accent))
    }

    fun toggleHeavyAccent() = editCurrentNote("Toggle heavy accent") {
        it.copy(effects = it.effects.copy(heavyAccent = !it.effects.heavyAccent))
    }

    fun toggleNoteStaccato() = toggleStaccato()

    fun toggleNoteAccent() = toggleAccent()

    fun toggleNoteHeavyAccent() = toggleHeavyAccent()

    fun toggleNoteTrill() {
        val maxFret = max(0, currentTrack()?.fretCount ?: 24)
        editCurrentNote("Toggle trill") { note ->
            val nextTrill = if (note.effects.trillFret != null) {
                null
            } else {
                (note.fret + 2).coerceAtMost(maxFret)
            }
            note.copy(effects = note.effects.copy(trillFret = nextTrill))
        }
    }

    fun toggleNoteTremoloPicking() = editCurrentNote("Toggle tremolo picking") { note ->
        val nextTremolo = if (note.effects.tremoloPicking != null) null else Duration.SIXTEENTH
        note.copy(effects = note.effects.copy(tremoloPicking = nextTremolo))
    }

    fun toggleBeatPickStroke(stroke: PickStroke) = editCurrentBeat("Toggle pick stroke") { beat ->
        val next = if (beat.effects.pickStroke == stroke) PickStroke.NONE else stroke
        beat.copy(effects = beat.effects.copy(pickStroke = next))
    }

    fun toggleBeatBrush(direction: BrushDirection) = editCurrentBeat("Toggle brush") { beat ->
        val next = if (beat.effects.brushDirection == direction) BrushDirection.NONE else direction
        beat.copy(effects = beat.effects.copy(brushDirection = next))
    }

    fun toggleBeatArpeggio() = editCurrentBeat("Toggle arpeggio") { beat ->
        beat.copy(effects = beat.effects.copy(arpeggio = !beat.effects.arpeggio))
    }

    fun toggleBeatTapping() = editCurrentBeat("Toggle tapping") { beat ->
        beat.copy(effects = beat.effects.copy(tapping = !beat.effects.tapping))
    }

    fun toggleBeatSlap() = editCurrentBeat("Toggle slap") { beat ->
        beat.copy(effects = beat.effects.copy(slap = !beat.effects.slap))
    }

    fun toggleBeatPop() = editCurrentBeat("Toggle pop") { beat ->
        beat.copy(effects = beat.effects.copy(pop = !beat.effects.pop))
    }

    fun toggleBeatFadeIn() = editCurrentBeat("Toggle fade-in") { beat ->
        beat.copy(effects = beat.effects.copy(fadeIn = !beat.effects.fadeIn))
    }

    fun completeOrReduceBarsWithRests(allTracks: Boolean = false) {
        val c = clampCursor(score, cursor)
        val nextScore = ScoreTools.completeOrReduceBarsWithRests(
            score = score,
            trackIndex = if (allTracks) null else c.trackIndex,
        )
        applyCommand(
            if (allTracks) "Complete/reduce bars (all tracks)" else "Complete/reduce bars",
            nextScore,
        )
        cursor = clampCursor(score, c)
        selection = clampSelection(score, cursor, selection)
    }

    fun arrangeCurrentTrackBars() {
        val c = clampCursor(score, cursor)
        val nextScore = ScoreTools.arrangeBars(score, c.trackIndex)
        applyCommand("Arrange bars", nextScore)
        cursor = clampCursor(score, c)
        selection = clampSelection(score, cursor, selection)
    }

    fun setTuplet(tuplet: Tuplet?) {
        val label = if (tuplet == null) "Clear tuplet" else "Set tuplet ${tuplet.enters}:${tuplet.times}"
        val sel = selection
        if (sel != null) {
            transformSelectedBeats(label, sel) { beat ->
                beat.copy(tuplet = tuplet)
            }
        } else {
            editCurrentBeat(label) { beat ->
                beat.copy(tuplet = tuplet)
            }
        }
    }

    fun setNoteGrace(grace: GraceNote?) = editCurrentNote(
        if (grace == null) "Clear grace note" else "Set grace note",
    ) { note ->
        note.copy(effects = note.effects.copy(graceNote = grace))
    }

    fun setNoteLeftFinger(finger: LeftHandFinger?) = editCurrentNote(
        if (finger == null) "Clear left finger" else "Set left finger ${finger.symbol}",
    ) { note ->
        note.copy(effects = note.effects.copy(leftFinger = finger))
    }

    fun setNoteRightFinger(finger: RightHandFinger?) = editCurrentNote(
        if (finger == null) "Clear right finger" else "Set right finger ${finger.symbol}",
    ) { note ->
        note.copy(effects = note.effects.copy(rightFinger = finger))
    }

    fun listSections(): List<Pair<Int, Marker>> =
        score.masterBars.mapNotNull { mb ->
            mb.marker?.takeIf { it.title.isNotBlank() }?.let { mb.index to it }
        }

    fun jumpToNextSection(): Boolean {
        val c = clampCursor(score, cursor)
        val target = score.masterBars.firstOrNull { mb ->
            mb.index > c.barIndex && mb.marker?.title?.isNotBlank() == true
        } ?: return false
        selection = null
        cursor = clampCursor(score, c.copy(barIndex = target.index, beatIndex = 0))
        return true
    }

    fun jumpToPrevSection(): Boolean {
        val c = clampCursor(score, cursor)
        val target = score.masterBars.lastOrNull { mb ->
            mb.index < c.barIndex && mb.marker?.title?.isNotBlank() == true
        } ?: return false
        selection = null
        cursor = clampCursor(score, c.copy(barIndex = target.index, beatIndex = 0))
        return true
    }

    fun copySelection(): List<Beat> {
        val range = activeSelectionRange() ?: return emptyList()
        return collectBeatsInRange(range)
    }

    fun cutSelection(): List<Beat> = clearSelectedBeatsToRests("Cut selection")

    fun deleteSelection() {
        clearSelectedBeatsToRests("Delete selection")
    }

    fun pasteSelection(beats: List<Beat>) {
        if (beats.isEmpty()) return
        val c = clampCursor(score, cursor)
        val track = score.tracks.getOrNull(c.trackIndex) ?: return
        if (track.bars.isEmpty() || c.voiceIndex !in 0..3) return

        val sanitized = beats.map { sanitizeBeatForTrack(it, track) }
        val mutableBars = track.bars.toMutableList()
        var barIdx = c.barIndex.coerceIn(0, mutableBars.lastIndex)
        var beatIdx = c.beatIndex.coerceAtLeast(0)
        var pasteIdx = 0

        while (pasteIdx < sanitized.size && barIdx <= mutableBars.lastIndex) {
            val bar = mutableBars[barIdx]
            val paddedVoices = if (c.voiceIndex < bar.voices.size) {
                bar.voices.toMutableList()
            } else {
                bar.voices.toMutableList().apply {
                    while (size <= c.voiceIndex) add(defaultRestVoice())
                }
            }
            val voice = paddedVoices[c.voiceIndex]
            val mutableBeats = voice.beats.toMutableList()
            var idx = beatIdx.coerceIn(0, mutableBeats.size)

            while (pasteIdx < sanitized.size && idx < mutableBeats.size) {
                mutableBeats[idx] = sanitized[pasteIdx]
                pasteIdx++
                idx++
            }

            if (pasteIdx < sanitized.size && barIdx == mutableBars.lastIndex) {
                while (pasteIdx < sanitized.size) {
                    mutableBeats.add(sanitized[pasteIdx])
                    pasteIdx++
                }
            }

            paddedVoices[c.voiceIndex] = voice.copy(beats = mutableBeats)
            mutableBars[barIdx] = bar.copy(voices = paddedVoices)
            barIdx++
            beatIdx = 0
        }

        val updatedTracks = score.tracks.mapIndexed { tIdx, t ->
            if (tIdx == c.trackIndex) t.copy(bars = mutableBars) else t
        }
        applyCommand("Paste selection", score.copy(tracks = updatedTracks))
        cursor = clampCursor(score, c)
        selection = null
    }

    fun transposeSelection(semitones: Int) {
        if (semitones == 0) return
        val range = activeSelectionRange() ?: return
        val track = score.tracks.getOrNull(range.trackIndex) ?: return
        if (track.isPercussion) return
        val maxFret = max(0, track.fretCount)
        val label = if (semitones > 0) "+$semitones" else "$semitones"
        transformSelectedBeats("Transpose selection $label", range) { beat ->
            if (beat.notes.isEmpty()) {
                beat
            } else {
                beat.copy(
                    notes = beat.notes.map { note ->
                        note.copy(fret = (note.fret + semitones).coerceIn(0, maxFret))
                    },
                )
            }
        }
    }

    fun copyCurrentBeat(): Beat? {
        val c = clampCursor(score, cursor)
        return currentVoice(score, c)?.beats?.getOrNull(c.beatIndex)
    }

    fun pasteBeat(beat: Beat) {
        val track = currentTrack() ?: return
        val sanitized = sanitizeBeatForTrack(beat, track)
        editCurrentBeat("Paste beat") { sanitized }
    }

    fun copyCurrentBar(): Bar? {
        val c = clampCursor(score, cursor)
        return score.tracks.getOrNull(c.trackIndex)?.bars?.getOrNull(c.barIndex)
    }

    fun pasteBar(bar: Bar, targetBarIndex: Int = cursor.barIndex) {
        val c = clampCursor(score, cursor)
        val track = score.tracks.getOrNull(c.trackIndex) ?: return
        if (targetBarIndex !in track.bars.indices) return
        val sanitizedVoices = if (bar.voices.isEmpty()) {
            listOf(defaultRestVoice())
        } else {
            bar.voices.map { voice ->
                val beats = if (voice.beats.isEmpty()) {
                    listOf(Beat(duration = Duration.QUARTER, isRest = true))
                } else {
                    voice.beats.map { sanitizeBeatForTrack(it, track) }
                }
                voice.copy(beats = beats)
            }
        }
        val pastedBar = bar.copy(masterBarIndex = targetBarIndex, voices = sanitizedVoices)
        val updatedBars = track.bars.mapIndexed { idx, existing ->
            if (idx == targetBarIndex) pastedBar else existing
        }
        val updatedTracks = score.tracks.mapIndexed { idx, t ->
            if (idx == c.trackIndex) t.copy(bars = updatedBars) else t
        }
        applyCommand("Paste bar ${targetBarIndex + 1}", score.copy(tracks = updatedTracks))
        cursor = clampCursor(score, c.copy(barIndex = targetBarIndex))
        selection = clampSelection(score, cursor, selection)
    }

    fun transposeTrack(semitones: Int, trackIndex: Int = cursor.trackIndex) {
        if (semitones == 0) return
        val track = score.tracks.getOrNull(trackIndex) ?: return
        if (track.isPercussion || track.strings.isEmpty()) return
        val transposed = transposeTrackData(track, semitones)
        if (transposed == track) return
        val updatedTracks = score.tracks.mapIndexed { idx, t ->
            if (idx == trackIndex) transposed else t
        }
        val label = if (semitones > 0) "+$semitones" else "$semitones"
        applyCommand("Transpose track $label", score.copy(tracks = updatedTracks))
    }

    fun transposeScore(semitones: Int) {
        if (semitones == 0) return
        val updatedTracks = score.tracks.map { track ->
            if (track.isPercussion || track.strings.isEmpty()) track else transposeTrackData(track, semitones)
        }
        val nextScore = score.copy(tracks = updatedTracks)
        val label = if (semitones > 0) "+$semitones" else "$semitones"
        applyCommand("Transpose score $label", nextScore)
    }

    fun undo(): Boolean {
        if (!commandStack.canUndo) return false
        score = commandStack.undo(score)
        cursor = clampCursor(score, cursor)
        selection = clampSelection(score, cursor, selection)
        return true
    }

    fun redo(): Boolean {
        if (!commandStack.canRedo) return false
        score = commandStack.redo(score)
        cursor = clampCursor(score, cursor)
        selection = clampSelection(score, cursor, selection)
        return true
    }

    private fun applyCommand(description: String, nextScore: Score) {
        if (nextScore == score) return
        score = commandStack.apply(score, SnapshotCommand(description, score, nextScore))
    }

    private fun stepLeft(c: ScoreCursor): ScoreCursor {
        val track = score.tracks.getOrNull(c.trackIndex) ?: return c
        return when {
            c.beatIndex > 0 -> c.copy(beatIndex = c.beatIndex - 1)
            c.barIndex > 0 -> {
                val prevBar = track.bars[c.barIndex - 1]
                val vi = if (prevBar.voices.isEmpty()) 0 else c.voiceIndex.coerceIn(0, prevBar.voices.lastIndex)
                val lastBeat = max(0, (prevBar.voices.getOrNull(vi)?.beats?.size ?: 1) - 1)
                clampCursor(score, c.copy(barIndex = c.barIndex - 1, voiceIndex = vi, beatIndex = lastBeat))
            }
            else -> c
        }
    }

    private fun stepRight(c: ScoreCursor): ScoreCursor {
        val track = score.tracks.getOrNull(c.trackIndex) ?: return c
        val bar = track.bars.getOrNull(c.barIndex) ?: return c
        val voice = bar.voices.getOrNull(c.voiceIndex) ?: return c
        return when {
            c.beatIndex < voice.beats.lastIndex -> c.copy(beatIndex = c.beatIndex + 1)
            c.barIndex < track.bars.lastIndex -> clampCursor(score, c.copy(barIndex = c.barIndex + 1, beatIndex = 0))
            else -> c
        }
    }

    private fun extendSelection(nextCursor: ScoreCursor) {
        val c = clampCursor(score, cursor)
        if (score.tracks.getOrNull(c.trackIndex)?.bars?.isEmpty() != false) return
        val existing = selection
        val anchor = if (
            existing != null &&
            existing.trackIndex == c.trackIndex &&
            existing.voiceIndex == c.voiceIndex
        ) {
            existing.anchor
        } else {
            BeatPosition(c.barIndex, c.beatIndex)
        }
        cursor = nextCursor
        val focus = BeatPosition(nextCursor.barIndex, nextCursor.beatIndex)
        selection = BeatSelection(
            trackIndex = c.trackIndex,
            voiceIndex = c.voiceIndex,
            anchor = anchor,
            focus = focus,
        )
    }

    private fun activeSelectionRange(): BeatSelection? {
        val sel = selection
        if (sel != null) {
            val track = score.tracks.getOrNull(sel.trackIndex)
            if (track != null && track.bars.isNotEmpty()) return sel
        }
        val c = clampCursor(score, cursor)
        if (score.tracks.getOrNull(c.trackIndex)?.bars?.isEmpty() != false) return null
        val pos = BeatPosition(c.barIndex, c.beatIndex)
        return BeatSelection(
            trackIndex = c.trackIndex,
            voiceIndex = c.voiceIndex,
            anchor = pos,
            focus = pos,
        )
    }

    private fun collectBeatsInRange(range: BeatSelection): List<Beat> {
        val track = score.tracks.getOrNull(range.trackIndex) ?: return emptyList()
        if (track.bars.isEmpty()) return emptyList()
        val start = range.start
        val end = range.end
        val fromBar = start.barIndex.coerceIn(0, track.bars.lastIndex)
        val toBar = end.barIndex.coerceIn(0, track.bars.lastIndex)
        if (fromBar > toBar) return emptyList()

        val collected = mutableListOf<Beat>()
        for (barIdx in fromBar..toBar) {
            val voice = track.bars[barIdx].voices.getOrNull(range.voiceIndex) ?: continue
            if (voice.beats.isEmpty()) continue
            val fromBeat = if (barIdx == start.barIndex) start.beatIndex.coerceIn(0, voice.beats.lastIndex) else 0
            val toBeat = if (barIdx == end.barIndex) end.beatIndex.coerceIn(0, voice.beats.lastIndex) else voice.beats.lastIndex
            for (beatIdx in fromBeat..toBeat) {
                collected.add(voice.beats[beatIdx])
            }
        }
        return collected
    }

    private fun clearSelectedBeatsToRests(description: String): List<Beat> {
        val range = activeSelectionRange() ?: return emptyList()
        val copied = collectBeatsInRange(range)
        transformSelectedBeats(description, range) { beat ->
            Beat(
                duration = beat.duration,
                isDotted = beat.isDotted,
                isDoubleDotted = beat.isDoubleDotted,
                tuplet = beat.tuplet,
                isRest = true,
            )
        }
        return copied
    }

    private inline fun transformSelectedBeats(
        description: String,
        range: BeatSelection,
        transform: (Beat) -> Beat,
    ) {
        val track = score.tracks.getOrNull(range.trackIndex) ?: return
        if (track.bars.isEmpty()) return
        val start = range.start
        val end = range.end
        val fromBar = start.barIndex.coerceIn(0, track.bars.lastIndex)
        val toBar = end.barIndex.coerceIn(0, track.bars.lastIndex)
        if (fromBar > toBar) return

        val updatedBars = track.bars.mapIndexed { barIdx, bar ->
            if (barIdx !in fromBar..toBar) {
                bar
            } else {
                val voice = bar.voices.getOrNull(range.voiceIndex)
                if (voice == null || voice.beats.isEmpty()) {
                    bar
                } else {
                    val fromBeat = if (barIdx == start.barIndex) start.beatIndex.coerceIn(0, voice.beats.lastIndex) else 0
                    val toBeat = if (barIdx == end.barIndex) end.beatIndex.coerceIn(0, voice.beats.lastIndex) else voice.beats.lastIndex
                    if (fromBeat > toBeat) {
                        bar
                    } else {
                        val updatedBeats = voice.beats.mapIndexed { beatIdx, beat ->
                            if (beatIdx in fromBeat..toBeat) transform(beat) else beat
                        }
                        val updatedVoices = bar.voices.mapIndexed { vIdx, v ->
                            if (vIdx == range.voiceIndex) v.copy(beats = updatedBeats) else v
                        }
                        bar.copy(voices = updatedVoices)
                    }
                }
            }
        }
        val updatedTracks = score.tracks.mapIndexed { tIdx, t ->
            if (tIdx == range.trackIndex) t.copy(bars = updatedBars) else t
        }
        applyCommand(description, score.copy(tracks = updatedTracks))
    }

    private fun normalizeBendPoints(points: List<BendPoint>, minValue: Int, maxValue: Int): List<BendPoint> =
        points
            .map {
                BendPoint(
                    position = it.position.coerceIn(0, 100),
                    value = it.value.coerceIn(minValue, maxValue),
                    vibrato = it.vibrato,
                )
            }
            .sortedBy { it.position }

    private fun clampSelection(targetScore: Score, currentCursor: ScoreCursor, sel: BeatSelection?): BeatSelection? {
        if (sel == null) return null
        if (sel.trackIndex != currentCursor.trackIndex) return null
        val track = targetScore.tracks.getOrNull(sel.trackIndex) ?: return null
        val start = sel.start
        val end = sel.end
        if (start.barIndex !in track.bars.indices || end.barIndex !in track.bars.indices) return null
        val startVoice = track.bars[start.barIndex].voices.getOrNull(sel.voiceIndex) ?: return null
        val endVoice = track.bars[end.barIndex].voices.getOrNull(sel.voiceIndex) ?: return null
        if (start.beatIndex !in startVoice.beats.indices || end.beatIndex !in endVoice.beats.indices) return null
        return sel
    }

    private fun currentTrack(): Track? = score.tracks.getOrNull(cursor.trackIndex)

    private fun currentVoice(targetScore: Score, c: ScoreCursor): Voice? =
        targetScore.tracks.getOrNull(c.trackIndex)
            ?.bars?.getOrNull(c.barIndex)
            ?.voices?.getOrNull(c.voiceIndex)

    private inline fun editCurrentNote(description: String, transform: (Note) -> Note) {
        val targetString = cursor.string
        editCurrentBeat(description) { beat ->
            if (beat.notes.none { it.string == targetString }) {
                beat
            } else {
                beat.copy(
                    notes = beat.notes.map { note ->
                        if (note.string == targetString) transform(note) else note
                    },
                )
            }
        }
    }

    private inline fun editCurrentBeat(description: String, transform: (Beat) -> Beat) {
        val c = clampCursor(score, cursor)
        val nextScore = transformVoice(score, c) { voice ->
            if (c.beatIndex !in voice.beats.indices) {
                voice
            } else {
                voice.copy(
                    beats = voice.beats.mapIndexed { idx, beat ->
                        if (idx == c.beatIndex) transform(beat) else beat
                    },
                )
            }
        } ?: return
        applyCommand(description, nextScore)
        cursor = clampCursor(score, c)
    }

    private inline fun transformVoice(
        targetScore: Score,
        c: ScoreCursor,
        transform: (Voice) -> Voice,
    ): Score? {
        val track = targetScore.tracks.getOrNull(c.trackIndex) ?: return null
        val bar = track.bars.getOrNull(c.barIndex) ?: return null
        if (c.voiceIndex !in 0..3) return null
        val baseVoices = if (c.voiceIndex < bar.voices.size) {
            bar.voices
        } else {
            bar.voices.toMutableList().apply {
                while (size <= c.voiceIndex) add(defaultRestVoice())
            }
        }

        val updatedVoices = baseVoices.mapIndexed { idx, voice ->
            if (idx == c.voiceIndex) transform(voice) else voice
        }
        val updatedBars = track.bars.mapIndexed { idx, b ->
            if (idx == c.barIndex) b.copy(voices = updatedVoices) else b
        }
        val updatedTracks = targetScore.tracks.mapIndexed { idx, t ->
            if (idx == c.trackIndex) t.copy(bars = updatedBars) else t
        }
        return targetScore.copy(tracks = updatedTracks)
    }

    private fun defaultRestVoice(): Voice =
        Voice(beats = listOf(Beat(duration = Duration.QUARTER, isRest = true)))

    private fun allocateChannel(tracks: List<Track>, isPercussion: Boolean): Int {
        if (isPercussion) return 10
        val used = tracks.map { it.channel }.toSet()
        for (ch in 1..16) {
            if (ch != 10 && ch !in used) return ch
        }
        val fallback = (tracks.size % 15) + 1
        return if (fallback >= 10) fallback + 1 else fallback
    }

    private fun nextNonPercussionChannel(channel: Int): Int {
        val next = (channel % 16) + 1
        return if (next == 10) 11 else next
    }

    private fun resolveTrackProgram(targetScore: Score, track: Track): Int {
        if (track.isPercussion) return 0
        val mc = if (targetScore.midiChannels.size == 64) {
            val portIdx = ((track.port - 1).coerceAtLeast(0)) * 16 + (track.channel - 1)
            targetScore.midiChannels.getOrNull(portIdx)
                ?: targetScore.midiChannels.getOrNull(track.channel - 1)
        } else {
            targetScore.midiChannels.getOrNull(track.index)
                ?: targetScore.midiChannels.getOrNull(track.channel - 1)
        }
        return (mc?.instrument ?: 25).coerceIn(0, 127)
    }

    private fun withTrackProgram(
        midiChannels: List<MidiChannel>,
        tracks: List<Track>,
        trackIndex: Int,
        program: Int,
    ): List<MidiChannel> {
        val clampedProgram = program.coerceIn(0, 127)
        if (midiChannels.size == 64) {
            val track = tracks.getOrNull(trackIndex) ?: return midiChannels
            val slot = (((track.port - 1).coerceAtLeast(0)) * 16 + (track.channel - 1)).coerceIn(0, 63)
            return midiChannels.mapIndexed { idx, ch ->
                if (idx == slot) ch.copy(instrument = clampedProgram) else ch
            }
        }
        val mutable = midiChannels.toMutableList()
        while (mutable.size < tracks.size) {
            mutable.add(defaultMidiChannel())
        }
        if (trackIndex in mutable.indices) {
            mutable[trackIndex] = mutable[trackIndex].copy(instrument = clampedProgram)
        }
        return mutable
    }

    private fun defaultMidiChannel(): MidiChannel = MidiChannel(
        instrument = 25,
        volume = 100,
        balance = 64,
        chorus = 0,
        reverb = 0,
        phaser = 0,
        tremolo = 0,
    )

    private fun sanitizeBeatForTrack(beat: Beat, track: Track): Beat {
        val maxString = max(1, track.strings.size)
        val maxFret = max(0, track.fretCount)
        val sanitizedNotes = beat.notes
            .filter { it.string in 1..maxString }
            .map { it.copy(fret = it.fret.coerceIn(0, maxFret)) }
            .sortedBy { it.string }
        val becameRest = beat.isRest || (!beat.isEmpty && sanitizedNotes.isEmpty() && beat.notes.isNotEmpty())
        return beat.copy(
            notes = sanitizedNotes,
            isRest = becameRest,
        )
    }

    private fun transposeTrackData(track: Track, semitones: Int): Track {
        val maxFret = max(0, track.fretCount)
        val updatedBars = track.bars.map { bar ->
            bar.copy(
                voices = bar.voices.map { voice ->
                    voice.copy(
                        beats = voice.beats.map { beat ->
                            if (beat.notes.isEmpty()) {
                                beat
                            } else {
                                beat.copy(notes = transposeBeatNotes(beat.notes, track.strings, maxFret, semitones))
                            }
                        },
                    )
                },
            )
        }
        return track.copy(bars = updatedBars)
    }

    private fun transposeBeatNotes(
        notes: List<Note>,
        strings: List<Int>,
        maxFret: Int,
        semitones: Int,
    ): List<Note> {
        val result = arrayOfNulls<Note>(notes.size)
        val usedStrings = HashSet<Int>(notes.size)

        // Pass 1: keep notes on the same string whenever valid.
        for ((idx, note) in notes.withIndex()) {
            if (note.string !in 1..strings.size) {
                result[idx] = note
                continue
            }
            val sameStringFret = note.fret + semitones
            if (sameStringFret in 0..maxFret) {
                result[idx] = note.copy(fret = sameStringFret)
                usedStrings.add(note.string)
            }
        }

        // Pass 2: find nearest valid string for notes that went out of range on their original string.
        for ((idx, note) in notes.withIndex()) {
            if (result[idx] != null) continue
            val openMidi = strings[note.string - 1]
            val targetPitch = openMidi + note.fret + semitones
            val candidates = strings.indices.mapNotNull { sIdx ->
                val candidateFret = targetPitch - strings[sIdx]
                if (candidateFret in 0..maxFret) (sIdx + 1) to candidateFret else null
            }.sortedWith(compareBy({ abs(it.first - note.string) }, { it.second }, { it.first }))

            val chosen = candidates.firstOrNull { it.first !in usedStrings } ?: candidates.firstOrNull()
            if (chosen != null) {
                result[idx] = note.copy(string = chosen.first, fret = chosen.second)
                usedStrings.add(chosen.first)
            } else {
                val clampedFret = (note.fret + semitones).coerceIn(0, maxFret)
                result[idx] = note.copy(fret = clampedFret)
                usedStrings.add(note.string)
            }
        }

        return result.filterNotNull().sortedBy { it.string }
    }

    private fun clampCursor(targetScore: Score, raw: ScoreCursor): ScoreCursor {
        if (targetScore.tracks.isEmpty()) return ScoreCursor()
        val ti = raw.trackIndex.coerceIn(0, targetScore.tracks.lastIndex)
        val track = targetScore.tracks[ti]
        val maxString = max(1, track.strings.size)
        val str = raw.string.coerceIn(1, maxString)
        if (track.bars.isEmpty()) return ScoreCursor(ti, 0, 0, 0, str)

        val bi = raw.barIndex.coerceIn(0, track.bars.lastIndex)
        val bar = track.bars[bi]
        if (bar.voices.isEmpty()) return ScoreCursor(ti, bi, 0, 0, str)

        val vi = raw.voiceIndex.coerceIn(0, bar.voices.lastIndex)
        val voice = bar.voices[vi]
        val beatIdx = if (voice.beats.isEmpty()) 0 else raw.beatIndex.coerceIn(0, voice.beats.lastIndex)
        return ScoreCursor(ti, bi, vi, beatIdx, str)
    }

    companion object {
        private val TRIPLET_TUPLET = Tuplet(3, 2)
        private val DEFAULT_BEND_POINTS = listOf(
            BendPoint(0, 0),
            BendPoint(50, 100),
            BendPoint(100, 100),
        )
        private val STANDARD_GUITAR_TUNING = listOf(64, 59, 55, 50, 45, 40)
        private const val DEFAULT_MARKER_COLOR = 0x4FC3F7

        fun createBlankScore(
            title: String = "Nova Tablatura",
            tempo: Int = 120,
            barCount: Int = 4,
        ): Score {
            val count = max(1, barCount)
            val masterBars = List(count) { idx ->
                MasterBar(index = idx, timeSignature = TimeSignature(4, 4))
            }
            val bars = List(count) { idx ->
                Bar(
                    masterBarIndex = idx,
                    voices = listOf(Voice(beats = listOf(Beat(duration = Duration.QUARTER, isRest = true)))),
                )
            }
            val track = Track(
                index = 0,
                name = "Guitar",
                isPercussion = false,
                strings = STANDARD_GUITAR_TUNING,
                bars = bars,
            )
            return Score(
                title = title,
                tempo = tempo,
                masterBars = masterBars,
                tracks = listOf(track),
            )
        }
    }
}
