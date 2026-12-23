package com.guitarcraft.io.gpif

import com.guitarcraft.fixtures.GeneratedFixtures
import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.io.xml.SimpleXmlParser
import com.guitarcraft.io.xml.XmlElement
import com.guitarcraft.model.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The track form Guitar Pro 8 opens, and what a score keeps when it goes through it. */
class GpifTrackFormTest {
    private val samples = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").isFile }.resolve("fixtures/formats").listFiles()!!.sortedBy { it.name }

    private fun saved(score: Score) = GpifReader().read(GpifWriter().write(score))
    private fun xml(score: Score) = SimpleXmlParser.parse(GpifWriter().write(score).decodeToString())
    private fun XmlElement.properties() = child("Properties")?.children("Property").orEmpty().associateBy { it.attr("name") }
    private fun Score.noteList() = tracks.flatMap { it.bars }.flatMap { it.voices }.flatMap { it.beats }.flatMap { it.notes }

    /** GPIF stores one of eight dynamics per beat, and of the MIDI channels we write only the instrument. */
    private fun Score.storable(): Score {
        fun level(v: Int) = listOf(15, 31, 47, 63, 79, 95, 111, 127).first { dynamicName(it) == dynamicName(v) }
        fun beat(b: Beat) = level(b.dynamic).let { v -> b.copy(dynamic = v, notes = b.notes.map { it.copy(dynamic = v) }) }
        return copy(
            midiChannels = midiChannels.map { MidiChannel(it.instrument, 100, 64, 0, 0, 0, 0) },
            tracks = tracks.map { t -> t.copy(bars = t.bars.map { b -> b.copy(voices = b.voices.map { v -> Voice(v.beats.map(::beat)) }) }) },
        )
    }

    @Test
    fun everySampleAndGpxFixtureComesBackTheSame() {
        val files = GeneratedFixtures.withExtension("gpx").map { it.name to it.bytes } + samples.map { it.name to it.readBytes() }
        for ((name, bytes) in files) {
            val score = ScoreLoader().read(bytes)
            assertTrue(saved(score) == score.storable(), "$name changes when saved")
        }
    }

    @Test
    fun binaryFixturesKeepTracksAndNotes() {
        for (f in GeneratedFixtures.withExtension("gp3", "gp4", "gp5")) {
            val back = saved(f.generated)
            fun tracks(s: Score) = s.tracks.map { it.copy(bars = emptyList(), port = 1) }
            assertEquals(tracks(f.generated), tracks(back), f.name)
            fun programs(s: Score) = s.tracks.mapIndexed { i, t -> s.midiChannelOf(t, i)?.instrument }
            assertEquals(programs(f.generated), programs(back), f.name)
            // Velocities are per beat in GPIF, and a bend has fewer points.
            fun notes(s: Score) = s.noteList().map { it.copy(dynamic = 0, effects = it.effects.copy(bendPoints = emptyList())) }
            assertEquals(notes(f.generated), notes(back), f.name)
            assertTrue(saved(back) == back, "${f.name} changes when saved again")
        }
    }

    @Test
    fun everyDrumKeyAndStringComesBack() {
        val notes = (0..127).map { Note(string = it % 6 + 1, fret = it) }
        for (strings in listOf(emptyList(), listOf(64, 59, 55, 50, 45, 40))) {
            val bar = Bar(0, listOf(Voice(notes.map { Beat(duration = Duration.QUARTER, notes = listOf(it)) })))
            val drums = Track(0, "Kit ]]> & co", isPercussion = true, strings = strings, capo = 1, fretCount = 12, channel = 10, effectChannel = 10, bars = listOf(bar))
            val score = Score(masterBars = listOf(MasterBar(0)), tracks = listOf(drums), midiChannels = listOf(MidiChannel(0, 100, 64, 0, 0, 0, 0)))
            assertEquals(score, saved(score))
        }
    }

    /** As in a .gpx of Guitar Pro 6: the text in the track, before its properties, and each syllable in its beat. */
    @Test
    fun lyricsAreInTheTrackAndInTheBeats() {
        fun beat(vararg frets: Int) = Beat(isRest = frets.isEmpty(), notes = frets.map { Note(string = 1, fret = it) })
        val bars = listOf(
            Bar(0, listOf(Voice(listOf(beat(1), beat(), beat(2))), Voice(listOf(beat(3))))),
            Bar(1, listOf(Voice(listOf(beat(4))))),
        )
        val lyrics = listOf(LyricLine(0, "o-ver <now>"), LyricLine(1, "two"))
        val track = Track(0, "Voice", isPercussion = false, strings = listOf(64, 59, 55, 50, 45, 40), lyrics = lyrics, bars = bars)
        val score = Score(masterBars = listOf(MasterBar(0), MasterBar(1)), tracks = listOf(track))
        val root = xml(score)
        val syllables = root.child("Beats")!!.children("Beat").map { beat -> beat.child("Lyrics")?.children("Line")?.map { it.text } }
        assertEquals(
            listOf(listOf("o-", "", "", "", ""), null, listOf("ver", "", "", "", ""), null, listOf("<now>", "two", "", "", "")),
            syllables,
        )
        val order = root.child("Tracks")!!.child("Track")!!.children.map { it.name }
        assertTrue(order.indexOf("Lyrics") < order.indexOf("Properties"), "$order")
        assertEquals(lyrics, saved(score).tracks[0].lyrics)
        val skipping = track.copy(lyrics = listOf(LyricLine(0, " o  ver"), LyricLine(0, "a-  b")))
        assertEquals(skipping.lyrics, saved(score.copy(tracks = listOf(skipping))).tracks[0].lyrics)
    }

    /** A bar of a track without strings: each beat its pitches, `~` for a tie. */
    private fun readPitches(vararg beats: String): Score {
        var id = 0
        val notes = StringBuilder()
        val beatList = beats.withIndex().joinToString("") { (i, beat) ->
            val ids = beat.split(' ').map { token ->
                val pitch = token.removeSuffix("~").toInt()
                notes.append("<Note id='$id'><Tie origin='false' destination='${token.endsWith("~")}'/><Properties><Property name='Tone'><Step>${pitch % 12}</Step></Property>")
                    .append("<Property name='Octave'><Number>${pitch / 12}</Number></Property></Properties></Note>")
                id++
            }
            "<Beat id='$i'><Notes>${ids.joinToString(" ")}</Notes></Beat>"
        }
        val gpif = """
            <GPIF><Tracks><Track id='0'><Name>Solo</Name><Instrument ref='flt-c'/></Track></Tracks>
            <MasterBars><MasterBar><Time>4/4</Time><Bars>0</Bars></MasterBar></MasterBars><Bars><Bar id='0'><Voices>0</Voices></Bar></Bars>
            <Voices><Voice id='0'><Beats>${beats.indices.joinToString(" ")}</Beats></Voice></Voices><Beats>$beatList</Beats><Notes>$notes</Notes></GPIF>
        """
        return GpifReader().read(gpif.encodeToByteArray())
    }

    @Test
    fun notesWithoutAStringKeepTheirPitch() {
        fun Score.beats() = tracks[0].bars[0].voices[0].beats
        fun sounding(score: Score) = score.tracks[0].let { t -> score.beats().map { b -> b.notes.map { t.strings[it.string - 1] + t.capo + it.fret } } }
        val flute = readPitches("64", "79 67 72", "62", "64 62~")
        assertEquals(listOf(64, 59, 55, 50, 45, 40), flute.tracks[0].strings)
        assertEquals(listOf(listOf(64), listOf(79, 67, 72), listOf(62), listOf(64, 62)), sounding(flute))
        // Eight notes from the lowest key of a piano up need more strings.
        val piano = readPitches("21 28 36 48 60 64 67 108", "60 60")
        assertEquals(listOf(listOf(21, 28, 36, 48, 60, 64, 67, 108), listOf(60, 60)), sounding(piano))
        for (score in listOf(flute, piano)) {
            for (beat in score.beats()) assertEquals(beat.notes.size, beat.notes.map { it.string }.toSet().size, "one note a string")
            assertTrue(score.noteList().all { it.fret in 0..24 })
            assertEquals(score, saved(score))
        }
        // A tie goes on only on its string, though another has a lower fret.
        assertEquals(2, readPitches("67 65", "65~").beats()[1].notes[0].string)
        // No key of the widest tuning: left out, not another pitch.
        val low = readPitches("5 60", "5")
        assertEquals(listOf(listOf(60), emptyList()), sounding(low))
        assertTrue(low.beats()[1].isRest)
    }

    private fun bent(points: List<BendPoint>): Score {
        val note = Note(1, 5, effects = NoteEffects(bendPoints = points))
        val track = Track(0, "Guitar", isPercussion = false, strings = listOf(64), bars = listOf(Bar(0, listOf(Voice(listOf(Beat(notes = listOf(note))))))))
        return Score(masterBars = listOf(MasterBar(0)), tracks = listOf(track))
    }

    private fun Score.bend() = noteList().single().effects.bendPoints

    private fun points(vararg points: Pair<Int, Int>) = points.map { (position, value) -> BendPoint(position, value) }

    /** Offsets of the format go to 100. Ours go to 60 unless one is larger, and come back from GcBendPoints as they were. */
    @Test
    fun bendsAreWrittenOnTheScaleOfTheFormat() {
        fun written(points: List<BendPoint>): Map<String, String?> {
            assertEquals(points, saved(bent(points)).bend())
            val bend = xml(bent(points)).child("Notes")!!.children.single().properties()
            return bend.entries.associate { (name, el) -> name!!.removePrefix("Bend") to el.childText("Float")?.removeSuffix(".0") }
        }
        // Up to a full tone and held, as GP5 files have it.
        val held = written(points(0 to 0, 30 to 100, 60 to 100))
        assertEquals(listOf("0", "0", "50", "100"), listOf("OriginOffset", "OriginValue", "DestinationOffset", "DestinationValue").map { held[it] })
        assertTrue("MiddleValue" !in held)
        val release = written(points(0 to 0, 15 to 100, 30 to 100, 45 to 0, 60 to 0))
        assertEquals(listOf("25", "50", "100", "75", "0"), listOf("MiddleOffset1", "MiddleOffset2", "MiddleValue", "DestinationOffset", "DestinationValue").map { release[it] })
        assertEquals("40", written(points(0 to 0, 40 to 100, 100 to 0))["MiddleOffset1"])
        written(points(0 to 50, 5 to 0, 10 to 100, 15 to 0, 20 to 100, 90 to 25))
    }

    @Test
    fun bendsOfOtherProgramsAndOfOlderGuitarCraftFiles() {
        val gpif = GpifWriter().write(bent(points(0 to 0, 100 to 0))).decodeToString()
        fun read(vararg numbers: Pair<String, String>): List<BendPoint> {
            val bend = numbers.joinToString("") { (name, value) -> "<Property name=\"Bend$name\"><Float>$value</Float></Property>" }
            val text = gpif.replace(Regex("<Property name=\"(Bend[A-Z]|GcBend).*"), "").replace("</Properties>\n    </Note>", "$bend</Properties></Note>")
            return GpifReader().read(text.encodeToByteArray()).bend()
        }
        val up = arrayOf("OriginValue" to "0", "MiddleOffset1" to "12", "MiddleOffset2" to "12", "DestinationValue" to "100")
        // Held to the end of the note, which also tells that the offsets go to 100.
        assertEquals(points(0 to 0, 25 to 100, 100 to 100), read(*up, "DestinationOffset" to "25"))
        assertEquals(points(0 to 0, 12 to 50, 25 to 100, 100 to 100), read(*up, "MiddleValue" to "50", "DestinationOffset" to "25"))
        // The middle of a short bend lies past its end: not a point of the curve.
        assertEquals(points(0 to 0, 8 to 100, 100 to 100), read(*up, "MiddleValue" to "50", "DestinationOffset" to "8"))
        assertEquals(points(0 to 100, 99 to 0), read("OriginValue" to "100", "DestinationValue" to "0", "DestinationOffset" to "99"))
        assertEquals(emptyList(), read())
        // Written by GuitarCraft before GcBendPoints: the points of a GP5 file, 0 to 60.
        val old = arrayOf("OriginOffset" to "0.0", "OriginValue" to "0.0", "DestinationOffset" to "60.0", "DestinationValue" to "100.0")
        assertEquals(points(0 to 0, 60 to 100), read(*old))
    }

    @Test
    fun syllablesOfTheBeatsWinOverTheTextOfTheTrack() {
        val bars = List(3) { Bar(it, listOf(Voice(List(2) { Beat(notes = listOf(Note(1, 0))) }))) }
        val track = Track(0, "Voice", isPercussion = false, strings = listOf(64), lyrics = listOf(LyricLine(1, "one  two")), bars = bars)
        val gpif = GpifWriter().write(Score(masterBars = List(3) { MasterBar(it) }, tracks = listOf(track))).decodeToString()
        val withoutText = gpif.replace(Regex("<Lyrics dispatched.*?</Lyrics>", RegexOption.DOT_MATCHES_ALL), "")
        for (text in listOf(gpif.replace("one  two", "one two"), withoutText)) {
            assertEquals(track.lyrics, GpifReader().read(text.encodeToByteArray()).tracks[0].lyrics)
        }
    }

    @Test
    fun harmonicsHaveATypeAndAFret() {
        val beats = HarmonicType.entries.map { Beat(notes = listOf(Note(1, 7, effects = NoteEffects(harmonic = it)))) }
        val track = Track(0, "Guitar", isPercussion = false, strings = listOf(64), bars = listOf(Bar(0, listOf(Voice(beats)))))
        val gpif = GpifWriter().write(Score(masterBars = listOf(MasterBar(0)), tracks = listOf(track))).decodeToString()
        val notes = SimpleXmlParser.parse(gpif).child("Notes")!!.children.map { it.properties() }
        assertTrue(notes.all { "Harmonic" in it && "HarmonicType" in it })
        assertEquals(listOf("7", "12", "12", "12", "12"), notes.map { it["HarmonicFret"]?.childText("HFret") })
        // Older GuitarCraft files have only the type.
        for (text in listOf(gpif, gpif.replace(Regex("<Property name=\"Harmonic(Fret)?\">.*"), ""))) {
            assertEquals(beats, GpifReader().read(text.encodeToByteArray()).tracks[0].bars[0].voices[0].beats)
        }
    }

    @Test
    fun aGrandStaffHasABarForEachStaffAndComesBackAsOneTrack() {
        fun beat(vararg notes: Note) = Beat(isRest = notes.isEmpty(), notes = notes.toList())
        // Open strings with the capo: 78, 66, 54, 42.
        val hammer = Note(3, 5, effects = NoteEffects(hammerOnPullOff = true, graceNote = GraceNote(fret = 4)))
        val both = beat(Note(4, 0), Note(1, 1), Note(3, 2)).copy(text = "both", chordName = "Em", automation = BeatAutomation(tempoBpm = 90))
        val crossing = Voice(listOf(both, beat(hammer), beat(Note(3, 7), Note(1, 0, isTied = true)), beat()))
        val low = Voice(listOf(beat(Note(4, 3)), beat(Note(4, 3, isTied = true)).copy(text = "low")))
        val high = Voice(listOf(beat(Note(2, 0))))
        val piano = Track(
            1, "Piano", isPercussion = false, strings = listOf(76, 64, 52, 40), capo = 2, grandStaff = true, lyrics = listOf(LyricLine(0, "one two three four")),
            bars = listOf(Bar(0, listOf(crossing, low, high)), Bar(1, listOf(low)), Bar(2, listOf(Voice(listOf(beat())))), Bar(3)),
        )
        fun single(index: Int, vararg strings: Int) =
            Track(index, "T$index", isPercussion = false, strings = strings.toList(), bars = List(4) { Bar(it, listOf(high)) })
        val tracks = listOf(single(0, 64, 59, 55, 50, 45, 40), piano, single(2, 43, 38, 33, 28))
        val score = Score(masterBars = List(4) { MasterBar(it) }, tracks = tracks, midiChannels = List(3) { MidiChannel(0, 100, 64, 0, 0, 0, 0) })
        assertEquals(score, saved(score))

        val root = xml(score)
        val bars = root.child("Bars")!!.children.associateBy { it.attr("id") }
        for (master in root.child("MasterBars")!!.children) {
            assertEquals(listOf("G2", "G2", "F4", "F4"), master.childText("Bars")!!.split(' ').map { bars.getValue(it).childText("Clef") })
        }
        // Every note is on one staff: the grace note and the one after it, and the notes of the others.
        val shown = root.child("Beats")!!.children.flatMap { it.childText("Notes")?.split(' ').orEmpty() }
        assertEquals(root.child("Notes")!!.children.map { it.attr("id")!! }.toSet(), shown.toSet())
        assertEquals(shown.size, shown.toSet().size)
        assertEquals(1, root.child("Beats")!!.children.count { it.childText("FreeText") == "both" })
        // What Guitar Pro saves has none of our elements: the voices of both staves.
        val foreign = Regex("<Gc.*|<Property name=\"GraceNote\".*").replace(GpifWriter().write(score).decodeToString().replace(Regex("<GcVoices>.*?</GcVoices>"), ""), "")
        val read = GpifReader().read(foreign.encodeToByteArray()).tracks
        assertEquals(listOf(false, true, false), read.map { it.grandStaff })
        fun sounding(t: Track, bar: Int) = t.bars[bar].voices.flatMap { it.beats }.flatMap { it.notes }.map { t.strings[it.string - 1] + t.capo + it.fret }.sorted()
        assertEquals(sounding(piano, 0), sounding(read[1], 0))
        assertEquals(tracks[2].bars, read[2].bars)
    }

    /** The bars of a file saved before its grand staff had two of them. */
    @Test
    fun aGrandStaffOfAnOlderFileHasOneBar() {
        val note = "<Note id='0'><Properties><Property name='String'><String>0</String></Property><Property name='Fret'><Fret>3</Fret></Property></Properties></Note>"
        val tuning = "<Properties><Property name='Tuning'><Pitches>40 64</Pitches></Property></Properties>"
        val gpif = """
            <GPIF><Tracks><Track id='0'><Instrument ref='e-gtr6'/>$tuning<GcGrandStaff/></Track><Track id='1'><Instrument ref='s-gtr6'/>$tuning</Track></Tracks>
            <MasterBars><MasterBar><Time>4/4</Time><Bars>0 1</Bars></MasterBar></MasterBars>
            <Bars><Bar id='0'><Voices>0</Voices></Bar><Bar id='1'><Voices>-1</Voices></Bar></Bars>
            <Voices><Voice id='0'><Beats>0</Beats></Voice></Voices><Beats><Beat id='0'><Notes>0</Notes></Beat></Beats><Notes>$note</Notes></GPIF>
        """
        val (piano, guitar) = GpifReader().read(gpif.encodeToByteArray()).tracks
        assertTrue(piano.grandStaff && !guitar.grandStaff)
        assertEquals(listOf(Note(2, 3)), piano.bars[0].voices.single().beats.single().notes)
        assertEquals(emptyList(), guitar.bars[0].voices)
    }

    @Test
    fun chordsHaveADiagram() {
        fun beat(name: String, vararg frets: Int?) =
            Beat(chordName = name, notes = frets.withIndex().mapNotNull { (i, fret) -> fret?.let { Note(6 - i, it) } })
        // A shape of our library, one played high up, and a name over a single note.
        val beats = listOf(beat("Am", null, 0), beat("X", null, null, 0, 9, 8, 7), beat("Y", 3))
        val track = Track(0, "Guitar", isPercussion = false, strings = listOf(64, 59, 55, 50, 45, 40), bars = listOf(Bar(0, listOf(Voice(beats)))))
        val score = Score(masterBars = listOf(MasterBar(0)), tracks = listOf(track))
        val set = xml(score).child("Tracks")!!.children.single().properties().getValue("DiagramCollection")
        val diagrams = set.child("Items")!!.children.map { item ->
            item.child("Diagram")?.let { d -> d.attr("baseFret") to d.children.map { "${it.attr("string")}:${it.attr("fret")}" } }
        }
        assertEquals(listOf("0" to listOf("1:0", "2:2", "3:2", "4:1", "5:0"), "6" to listOf("2:0", "3:3", "4:2", "5:1"), "0" to emptyList()), diagrams)
        // Guitar Pro 8 shows no chord for a plain number.
        assertTrue("<Chord><![CDATA[0]]></Chord>" in GpifWriter().write(score).decodeToString())
        assertEquals(beats, saved(score).tracks[0].bars[0].voices[0].beats)
        // A piano has names without a shape for the guitar.
        val piano = GpifWriter().write(score.copy(tracks = listOf(track.copy(grandStaff = true)))).decodeToString()
        assertTrue("name=\"Am\"><Diagram" in piano && "<Fret string" !in piano)
    }

    @Test
    fun readsBothJumpSpellingsAndChordWorkingSets() {
        val chord = Beat(chordName = "Em", notes = listOf(Note(string = 1, fret = 0)))
        val track = Track(0, "Guitar", isPercussion = false, strings = listOf(64, 59, 55, 50, 45, 40), bars = listOf(Bar(0, listOf(Voice(listOf(chord))))))
        val jumps = setOf(BarDirection.DC_AL_CODA, BarDirection.DS, BarDirection.DS_AL_CODA, BarDirection.DS_AL_FINE)
        val written = GpifWriter().write(Score(masterBars = listOf(MasterBar(0, directions = jumps)), tracks = listOf(track))).decodeToString()
        // Guitar Pro 8 prints nothing for "DalSegno", which older GuitarCraft files have.
        assertTrue("DalSegno" !in written)
        for (set in listOf("DiagramWorkingSet", "ChordCollection", "ChordWorkingSet", "DiagramCollection")) {
            for (jump in listOf("DalSegno", "DaSegno")) {
                val score = GpifReader().read(written.replace("DiagramCollection", set).replace("DaSegno", jump).encodeToByteArray())
                assertEquals(jumps, score.masterBars[0].directions)
                assertEquals("Em", score.tracks[0].bars[0].voices[0].beats[0].chordName, set)
            }
        }
    }

    @Test
    fun tracksHaveTheFormGuitarProOpens() {
        val root = xml(ScoreLoader().read(GeneratedFixtures.bytes(GeneratedFixtures.BAND_GP5_V510)))
        val tracks = root.child("Tracks")!!.children
        val byName = tracks.associateBy { it.childText("Name") }
        val drums = byName.getValue("Drums")
        for (track in tracks) {
            assertTrue(listOf("InstrumentSet", "MidiConnection", "Staves").all { track.child(it) == null })
            assertEquals(if (track === drums) "0" else "-12", track.child("PartSounding")?.childText("TranspositionPitch"))
            assertEquals(track !== drums, "Tuning" in track.properties())
        }
        assertEquals("drmkt", drums.child("Instrument")?.attr("ref"))
        assertEquals("Percussion", drums.child("GeneralMidi")?.attr("table"))
        assertEquals("9", drums.child("GeneralMidi")?.childText("PrimaryChannel"))
        assertEquals("e-bass4", byName.getValue("Bass").child("Instrument")?.attr("ref"))
        val guitar = byName.getValue("Lead Guitar")
        assertEquals("Instrument", guitar.child("GeneralMidi")?.attr("table"))
        assertEquals("0", guitar.child("GeneralMidi")?.childText("PrimaryChannel"))

        val bars = root.child("Bars")!!.children.associateBy { it.attr("id") }
        val masterBars = root.child("MasterBars")!!.children
        for (master in masterBars) {
            assertEquals("Major", master.child("Key")?.childText("Mode"))
            val clefs = master.childText("Bars")!!.split(' ').map { bars.getValue(it).childText("Clef") }
            assertEquals(listOf("G2", "F4", "Neutral", "G2", "G2"), clefs)
        }
        // Drum notes are the ones without a string.
        val (pitched, hits) = root.child("Notes")!!.children.map { it.properties() }.partition { "String" in it }
        assertTrue(pitched.isNotEmpty() && pitched.all { "Fret" in it && "Element" !in it })
        assertTrue(hits.isNotEmpty() && hits.all { "Element" in it && "Variation" in it && "Fret" !in it })
    }

    @Test
    fun tiesAndHammerOnsNameBothNotes() {
        fun beat(note: Note) = Beat(duration = Duration.QUARTER, notes = listOf(note))
        val hammer = NoteEffects(hammerOnPullOff = true)
        val bars = listOf(
            Bar(0, listOf(Voice(listOf(beat(Note(1, 5, effects = hammer)), beat(Note(2, 3)))))),
            Bar(1, listOf(Voice(listOf(beat(Note(1, 7)), beat(Note(1, 7, isTied = true)))))),
        )
        val score = Score(
            masterBars = listOf(MasterBar(0), MasterBar(1)),
            tracks = listOf(Track(0, "G", isPercussion = false, strings = listOf(64, 59), bars = bars)),
            midiChannels = listOf(MidiChannel(25, 100, 64, 0, 0, 0, 0)),
        )
        val notes = xml(score).child("Notes")!!.children
        assertEquals(listOf(true, false, false, false), notes.map { "HopoOrigin" in it.properties() })
        assertEquals(listOf(false, false, true, false), notes.map { "HopoDestination" in it.properties() })
        assertEquals(listOf(null, null, "true" to "false", "false" to "true"), notes.map { n -> n.child("Tie")?.let { it.attr("origin") to it.attr("destination") } })
        assertEquals(score, saved(score))
    }

    @Test
    fun graceNotesAreAlsoABeatBeforeTheirOwn() {
        val grace = GraceNote(fret = 3, duration = Duration.THIRTY_SECOND, onBeat = true, isSlide = true)
        val graced = Note(2, 5, effects = NoteEffects(graceNote = grace, leftFinger = LeftHandFinger.PINKY))
        val beats = listOf(Beat(duration = Duration.HALF, notes = listOf(graced)), Beat(duration = Duration.HALF, isRest = true, automation = BeatAutomation(tempoBpm = 90)))
        val score = Score(
            masterBars = listOf(MasterBar(0)),
            tracks = listOf(Track(0, "G", isPercussion = false, strings = listOf(64, 59), bars = listOf(Bar(0, listOf(Voice(beats)))))),
            midiChannels = listOf(MidiChannel(25, 100, 64, 0, 0, 0, 0)),
        )
        val root = xml(score)
        assertEquals(listOf("OnBeat", null, null), root.child("Beats")!!.children.map { it.childText("GraceNotes") })
        val (first, second) = root.child("Notes")!!.children
        assertEquals("0" to "3", first.properties().let { it["String"]?.childText("String") to it["Fret"]?.childText("Fret") })
        assertEquals("C", second.childText("LeftFingering"))
        assertEquals(score, saved(score))
    }

    private fun gpif(tracks: String, notes: String) = """<?xml version="1.0" encoding="utf-8"?>
        <GPIF><Tracks>$tracks</Tracks>
        <MasterBars><MasterBar><Time>4/4</Time><Bars>0 1</Bars></MasterBar></MasterBars>
        <Bars><Bar id="0"><Voices>0 -1 -1 -1</Voices></Bar><Bar id="1"><Voices>1 -1 -1 -1</Voices></Bar></Bars>
        <Voices><Voice id="0"><Beats>0</Beats></Voice><Voice id="1"><Beats>1</Beats></Voice></Voices>
        <Beats><Beat id="0"><Rhythm ref="0" /><Notes>0</Notes></Beat><Beat id="1"><Rhythm ref="0" /><Notes>1 2 3</Notes></Beat></Beats>
        <Notes>$notes</Notes>
        <Rhythms><Rhythm id="0"><NoteValue>Quarter</NoteValue></Rhythm></Rhythms></GPIF>
    """.trimIndent().encodeToByteArray()

    /** Other programs' files have only the grace beats. */
    @Test
    fun graceBeatsOfOtherFilesAreReadAsGraceNotes() {
        fun beat(id: Int, notes: String, grace: String = "") = """<Beat id="$id">$grace<Rhythm ref="0"/><Notes>$notes</Notes></Beat>"""
        fun note(id: Int, string: Int, fret: Int, more: String = "") = """<Note id="$id"><Properties><Property name="String"><String>$string</String></Property>
            <Property name="Fret"><Fret>$fret</Fret></Property>$more</Properties></Note>"""
        val before = "<GraceNotes>BeforeBeat</GraceNotes>"
        val xml = """<GPIF><MasterTrack><Automations><Automation><Type>Tempo</Type><Bar>0</Bar><Position>1</Position><Value>99 2</Value></Automation></Automations></MasterTrack>
            <Tracks><Track id="0"><Properties><Property name="Tuning"><Pitches>59 64</Pitches></Property></Properties></Track></Tracks>
            <MasterBars><MasterBar><Time>4/4</Time><Bars>0</Bars></MasterBar></MasterBars>
            <Bars><Bar id="0"><Voices>0</Voices></Bar></Bars><Voices><Voice id="0"><Beats>0 1 2 3 4 5</Beats></Voice></Voices>
            <Beats>${beat(0, "0", before)}${beat(1, "1", before)}${beat(2, "2 3")}${beat(3, "0", "<GraceNotes>OnBeat</GraceNotes>")}${beat(4, "2")}${beat(5, "1", before)}</Beats>
            <Notes>${note(0, 0, 1)}${note(1, 0, 2)}${note(2, 1, 7, "<Property name=\"HopoDestination\"><Enable/></Property>")}${note(3, 0, 8)}</Notes>
            <Rhythms><Rhythm id="0"><NoteValue>16th</NoteValue></Rhythm></Rhythms></GPIF>"""
        val beats = GpifReader().read(xml.encodeToByteArray()).tracks[0].bars[0].voices[0].beats
        val graces = beats.map { b -> b.notes.map { it.effects.graceNote } }
        // The last one before the beat, on the note of its string; else on the first note. One at the end is dropped.
        assertEquals(listOf(listOf(null, GraceNote(2)), listOf(GraceNote(1, onBeat = true))), graces)
        assertEquals(listOf(null, 99), beats.map { it.automation?.tempoBpm })
        assertTrue(beats.flatMap { it.notes }.none { it.effects.hammerOnPullOff }, "a destination is not a hammer-on")
    }

    /** As GuitarCraft wrote `.gp` files up to 2.4.0-alpha.2. */
    @Test
    fun filesFromOlderVersionsStillOpen() {
        fun track(id: Int, type: String, channel: Int, program: Int) = """
            <Track id="$id"><Name>T$id</Name><Color>1 2 3</Color>
              <InstrumentSet><Type>$type</Type></InstrumentSet>
              <GeneralMidi><PrimaryChannel>$channel</PrimaryChannel><Program>$program</Program></GeneralMidi>
              <MidiConnection><PrimaryChannel>$channel</PrimaryChannel></MidiConnection>
              <Staves><Staff><Properties>
                <Property name="Tuning"><Pitches>40 45 50 55 59 64</Pitches></Property>
                <Property name="CapoFret"><Fret>0</Fret></Property>
                <Property name="FretCount"><Number>24</Number></Property>
              </Properties></Staff></Staves>
            </Track>"""
        fun note(id: Int, string: Int, fret: Int, more: String = "") = """
            <Note id="$id"><Properties>
              <Property name="String"><String>$string</String></Property>
              <Property name="Fret"><Fret>$fret</Fret></Property>
            </Properties>$more</Note>"""
        val notes = note(0, 5, 7, "<Tie destination=\"true\" />") + note(1, 0, 36) + note(2, 3, 38) + note(3, 5, 49)
        val score = GpifReader().read(gpif(track(0, "electricGuitar", 1, 29) + track(1, "drumKit", 10, 0), notes))
        val strings = listOf(64, 59, 55, 50, 45, 40)
        assertEquals(listOf(1, 10), score.tracks.map { it.channel })
        assertEquals(listOf(2, 2), score.tracks.map { it.effectChannel })
        assertEquals(listOf(false, true), score.tracks.map { it.isPercussion })
        assertEquals(listOf(strings, strings), score.tracks.map { it.strings })
        assertEquals(listOf(29, 0), score.midiChannels.map { it.instrument })
        assertEquals(listOf(1 to 7, 6 to 36, 3 to 38, 1 to 49), score.noteList().map { it.string to it.fret })
        assertTrue(score.noteList().first().isTied)
        assertTrue(saved(score) == score)
    }

    @Test
    fun drumElementsAndChannelsOfOtherFilesAreRead() {
        val tracks = """
            <Track id="0"><Name>G</Name><Instrument ref="e-gtr6"/><GeneralMidi><Program>29</Program><PrimaryChannel>0</PrimaryChannel><SecondaryChannel>1</SecondaryChannel></GeneralMidi>
              <Properties><Property name="Tuning"><Pitches>40 45 50 55 59 64</Pitches></Property></Properties></Track>
            <Track id="1"><Name>D</Name><InstrumentSet><Type>drumKit</Type><LineCount>5</LineCount></InstrumentSet>
              <MidiConnection><PrimaryChannel>9</PrimaryChannel></MidiConnection></Track>"""
        fun hit(id: Int, element: Int, variation: Int) = """
            <Note id="$id"><Properties><Property name="Element"><Element>$element</Element></Property>
              <Property name="Variation"><Variation>$variation</Variation></Property></Properties></Note>"""
        val score = GpifReader().read(gpif(tracks, "<Note id=\"0\" />" + hit(1, 0, 0) + hit(2, 10, 2) + hit(3, 5, 7)))
        assertEquals(listOf(1 to 2, 10 to 2), score.tracks.map { it.channel to it.effectChannel })
        assertEquals(listOf(36, 46, 43), score.tracks[1].bars[0].voices[0].beats[0].notes.map { it.fret })
    }
}
