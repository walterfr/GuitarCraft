package com.guitarcraft.io.musicxml

import com.guitarcraft.fixtures.GeneratedFixtures
import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.io.gp7.writeZipEntries
import com.guitarcraft.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MusicXmlReaderWriterTest {

    @Test
    fun parsesSyntheticScorePartwiseWithTabTechnicalsAndPitchFallback() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 4.0 Partwise//EN" "http://www.musicxml.org/dtds/partwise.dtd">
            <score-partwise version="4.0">
              <work>
                <work-title>MusicXML Feature Showcase</work-title>
              </work>
              <movement-title>Etude No. 1</movement-title>
              <identification>
                <creator type="composer">Jane Composer</creator>
                <creator type="lyricist">John Lyricist</creator>
                <creator type="arranger">Tab Arranger</creator>
                <creator type="artist">The Riffers</creator>
                <rights>CC-BY-4.0</rights>
              </identification>
              <part-list>
                <score-part id="P1">
                  <part-name>Drop D Guitar</part-name>
                  <midi-instrument id="P1-I1">
                    <midi-channel>1</midi-channel>
                    <midi-program>30</midi-program>
                    <volume>85</volume>
                    <pan>-30</pan>
                  </midi-instrument>
                </score-part>
                <score-part id="P2">
                  <part-name>Standard Pitch Guitar</part-name>
                  <midi-instrument id="P2-I1">
                    <midi-channel>2</midi-channel>
                    <midi-program>26</midi-program>
                    <volume>100</volume>
                    <pan>0</pan>
                  </midi-instrument>
                </score-part>
              </part-list>
              <part id="P1">
                <measure number="1">
                  <barline location="left">
                    <bar-style>heavy-light</bar-style>
                    <repeat direction="forward" />
                  </barline>
                  <attributes>
                    <divisions>960</divisions>
                    <key><fifths>1</fifths></key>
                    <time><beats>4</beats><beat-type>4</beat-type></time>
                    <clef><sign>TAB</sign><line>5</line></clef>
                    <staff-details>
                      <staff-lines>6</staff-lines>
                      <staff-tuning line="1"><tuning-step>D</tuning-step><tuning-octave>2</tuning-octave></staff-tuning>
                      <staff-tuning line="2"><tuning-step>A</tuning-step><tuning-octave>2</tuning-octave></staff-tuning>
                      <staff-tuning line="3"><tuning-step>D</tuning-step><tuning-octave>3</tuning-octave></staff-tuning>
                      <staff-tuning line="4"><tuning-step>G</tuning-step><tuning-octave>3</tuning-octave></staff-tuning>
                      <staff-tuning line="5"><tuning-step>B</tuning-step><tuning-octave>3</tuning-octave></staff-tuning>
                      <staff-tuning line="6"><tuning-step>E</tuning-step><tuning-octave>4</tuning-octave></staff-tuning>
                    </staff-details>
                  </attributes>
                  <direction placement="above">
                    <direction-type>
                      <metronome><beat-unit>quarter</beat-unit><per-minute>132</per-minute></metronome>
                    </direction-type>
                    <sound tempo="132" />
                  </direction>
                  <direction placement="above">
                    <direction-type><rehearsal>Verse A</rehearsal></direction-type>
                  </direction>
                  <note>
                    <pitch><step>G</step><octave>3</octave></pitch>
                    <duration>1440</duration>
                    <tie type="start" />
                    <voice>1</voice>
                    <type>quarter</type>
                    <dot />
                    <notations>
                      <tied type="start" />
                      <slide type="start" />
                      <articulations><accent /></articulations>
                      <technical>
                        <string>3</string>
                        <fret>0</fret>
                        <bend><bend-alter>2</bend-alter></bend>
                        <hammer-on type="start">H</hammer-on>
                        <palm-mute />
                      </technical>
                      <dynamics><ff /></dynamics>
                    </notations>
                  </note>
                  <note>
                    <chord />
                    <pitch><step>B</step><octave>3</octave></pitch>
                    <duration>1440</duration>
                    <voice>1</voice>
                    <type>quarter</type>
                    <dot />
                    <notations>
                      <technical>
                        <string>2</string>
                        <fret>0</fret>
                      </technical>
                    </notations>
                  </note>
                  <note>
                    <pitch><step>G</step><octave>3</octave></pitch>
                    <duration>480</duration>
                    <tie type="stop" />
                    <voice>1</voice>
                    <type>eighth</type>
                    <notations>
                      <tied type="stop" />
                      <technical>
                        <string>3</string>
                        <fret>0</fret>
                      </technical>
                    </notations>
                  </note>
                  <note>
                    <pitch><step>E</step><octave>5</octave></pitch>
                    <duration>320</duration>
                    <voice>1</voice>
                    <type>eighth</type>
                    <time-modification><actual-notes>3</actual-notes><normal-notes>2</normal-notes></time-modification>
                    <notations>
                      <technical>
                        <string>1</string>
                        <fret>12</fret>
                        <harmonic><natural /></harmonic>
                      </technical>
                    </notations>
                  </note>
                  <note>
                    <rest />
                    <duration>640</duration>
                    <voice>1</voice>
                    <type>quarter</type>
                    <time-modification><actual-notes>3</actual-notes><normal-notes>2</normal-notes></time-modification>
                  </note>
                  <note>
                    <pitch><step>D</step><octave>2</octave></pitch>
                    <duration>960</duration>
                    <voice>1</voice>
                    <type>quarter</type>
                    <notehead>x</notehead>
                    <notations>
                      <articulations><staccato /></articulations>
                      <technical>
                        <string>6</string>
                        <fret>0</fret>
                      </technical>
                    </notations>
                  </note>
                  <backup><duration>3840</duration></backup>
                  <forward><duration>960</duration></forward>
                  <note>
                    <pitch><step>D</step><octave>3</octave></pitch>
                    <duration>960</duration>
                    <voice>2</voice>
                    <type>quarter</type>
                    <notations>
                      <technical>
                        <string>4</string>
                        <fret>0</fret>
                      </technical>
                    </notations>
                  </note>
                </measure>
                <measure number="2">
                  <barline location="left">
                    <ending number="1" type="start" />
                  </barline>
                  <note>
                    <rest measure="yes" />
                    <duration>3840</duration>
                    <voice>1</voice>
                  </note>
                  <barline location="right">
                    <bar-style>light-heavy</bar-style>
                    <ending number="1" type="stop" />
                    <repeat direction="backward" times="3" />
                  </barline>
                </measure>
              </part>
              <part id="P2">
                <measure number="1">
                  <attributes>
                    <divisions>960</divisions>
                    <key><fifths>1</fifths></key>
                    <time><beats>4</beats><beat-type>4</beat-type></time>
                  </attributes>
                  <note>
                    <pitch><step>E</step><octave>2</octave></pitch>
                    <duration>960</duration>
                    <voice>1</voice>
                    <type>quarter</type>
                  </note>
                  <note>
                    <pitch><step>A</step><octave>2</octave></pitch>
                    <duration>960</duration>
                    <voice>1</voice>
                    <type>quarter</type>
                  </note>
                  <note>
                    <pitch><step>G</step><octave>4</octave></pitch>
                    <duration>960</duration>
                    <voice>1</voice>
                    <type>quarter</type>
                  </note>
                  <note>
                    <chord />
                    <pitch><step>B</step><octave>3</octave></pitch>
                    <duration>960</duration>
                    <voice>1</voice>
                    <type>quarter</type>
                  </note>
                  <note>
                    <rest />
                    <duration>960</duration>
                    <voice>1</voice>
                    <type>quarter</type>
                  </note>
                </measure>
                <measure number="2">
                  <note>
                    <rest measure="yes" />
                    <duration>3840</duration>
                    <voice>1</voice>
                  </note>
                </measure>
              </part>
            </score-partwise>
        """.trimIndent()

        // Prefix UTF-8 BOM to verify BOM handling.
        val bomBytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + xml.encodeToByteArray()
        val score = MusicXmlReader().read(bomBytes)

        assertEquals("MusicXML Feature Showcase", score.title)
        assertEquals("Etude No. 1", score.subtitle)
        assertEquals("Jane Composer", score.music)
        assertEquals("John Lyricist", score.words)
        assertEquals("Tab Arranger", score.tabAuthor)
        assertEquals("The Riffers", score.artist)
        assertEquals("CC-BY-4.0", score.copyright)
        assertEquals(132, score.tempo)
        assertEquals(2, score.tracks.size)
        assertEquals(2, score.masterBars.size)
        assertEquals(29, score.midiChannels[0].instrument)

        // MasterBar checks: repeat start, marker, ending mask, repeat backward count=3.
        val mb0 = score.masterBars[0]
        assertEquals(1, mb0.keySignature)
        assertEquals(TimeSignature(4, 4), mb0.timeSignature)
        assertTrue(mb0.isRepeatStart)
        assertEquals("Verse A", mb0.marker?.title)
        val mb1 = score.masterBars[1]
        assertEquals(0b01, mb1.alternateEndingMask)
        assertEquals(3, mb1.repeatCount)

        // Track 0: Drop-D tuning high->low [64, 59, 55, 50, 45, 38]
        val t0 = score.tracks[0]
        assertEquals("Drop D Guitar", t0.name)
        assertEquals(listOf(64, 59, 55, 50, 45, 38), t0.strings)
        assertEquals(2, t0.bars[0].voices.size)

        val v1Beats = t0.bars[0].voices[0].beats
        assertEquals(5, v1Beats.size)

        // Beat 0: dotted quarter chord with bend, slide, HOPO, palm-mute, accent, ff dynamic
        val b0 = v1Beats[0]
        assertTrue(b0.isDotted)
        assertEquals(Duration.QUARTER, b0.duration)
        assertEquals(2, b0.notes.size)
        assertEquals(111, b0.dynamic)
        val n0 = b0.notes[0]
        assertEquals(3, n0.string)
        assertEquals(0, n0.fret)
        assertFalse(n0.isTied)
        assertTrue(SlideType.SHIFT in n0.effects.slideTypes)
        assertTrue(n0.effects.hammerOnPullOff)
        assertTrue(n0.effects.palmMute)
        assertTrue(n0.effects.accent)
        assertEquals(listOf(BendPoint(0, 0), BendPoint(50, 100), BendPoint(100, 100)), n0.effects.bendPoints)

        // Beat 1: tied destination
        assertTrue(v1Beats[1].notes[0].isTied)

        // Beat 2: triplet natural harmonic
        val b2 = v1Beats[2]
        assertEquals(Tuplet(3, 2), b2.tuplet)
        assertEquals(HarmonicType.NATURAL, b2.notes[0].effects.harmonic)

        // Beat 3: triplet rest
        assertTrue(v1Beats[3].isRest)
        assertEquals(Tuplet(3, 2), v1Beats[3].tuplet)

        // Beat 4: dead note + staccato
        assertTrue(v1Beats[4].notes[0].isDead)
        assertTrue(v1Beats[4].notes[0].effects.staccato)

        // Voice 2: leading <forward> rest + quarter note on string 4
        val v2Beats = t0.bars[0].voices[1].beats
        assertEquals(2, v2Beats.size)
        assertTrue(v2Beats[0].isRest)
        assertEquals(Duration.QUARTER, v2Beats[0].duration)
        assertEquals(4, v2Beats[1].notes[0].string)
        assertEquals(0, v2Beats[1].notes[0].fret)

        // Track 1: Default standard tuning + pitch-to-(string, fret) fallback
        val t1 = score.tracks[1]
        assertEquals(listOf(64, 59, 55, 50, 45, 40), t1.strings)
        val t1Beats = t1.bars[0].voices[0].beats
        assertEquals(6 to 0, t1Beats[0].notes[0].let { it.string to it.fret }) // E2 -> string 6 fret 0
        assertEquals(5 to 0, t1Beats[1].notes[0].let { it.string to it.fret }) // A2 -> string 5 fret 0
        // Chord G4 (1,3) + B3 (2,0) on distinct strings
        val chordNotes = t1Beats[2].notes
        assertEquals(2, chordNotes.size)
        assertEquals(1 to 3, chordNotes[0].let { it.string to it.fret })
        assertEquals(2 to 0, chordNotes[1].let { it.string to it.fret })
    }

    @Test
    fun readsCompressedMxlArchiveViaContainerXml() {
        val original = Score(
            title = "MXL Container Test",
            artist = "Test Band",
            tempo = 110,
            masterBars = listOf(MasterBar(index = 0, timeSignature = TimeSignature(4, 4))),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Guitar",
                    isPercussion = false,
                    strings = listOf(64, 59, 55, 50, 45, 40),
                    bars = listOf(
                        Bar(
                            masterBarIndex = 0,
                            voices = listOf(
                                Voice(
                                    beats = listOf(
                                        Beat(
                                            duration = Duration.QUARTER,
                                            notes = listOf(Note(string = 1, fret = 5)),
                                        ),
                                        Beat(duration = Duration.HALF, isRest = true),
                                        Beat(duration = Duration.QUARTER, isRest = true),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
            midiChannels = listOf(MidiChannel(25, 100, 64, 0, 0, 0, 0)),
        )

        val xmlBytes = MusicXmlWriter().write(original)
        val containerXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <container>
              <rootfiles>
                <rootfile full-path="music/custom_score.musicxml" media-type="application/vnd.recordare.musicxml+xml" />
              </rootfiles>
            </container>
        """.trimIndent().encodeToByteArray()

        val mxlBytes = writeZipEntries(
            mapOf(
                "META-INF/container.xml" to containerXml,
                "music/custom_score.musicxml" to xmlBytes,
            ),
        )

        val loaded = ScoreLoader().read(mxlBytes)
        assertEquals(original.title, loaded.title)
        assertEquals(original.artist, loaded.artist)
        assertEquals(original.tempo, loaded.tempo)
        assertEquals(1, loaded.tracks.size)
        assertEquals(1 to 5, loaded.tracks[0].bars[0].voices[0].beats[0].notes[0].let { it.string to it.fret })

        // Verify ScoreLoader auto-detects uncompressed MusicXML too.
        val loadedXml = ScoreLoader().read(xmlBytes)
        assertEquals(original.title, loadedXml.title)
        assertEquals(1 to 5, loadedXml.tracks[0].bars[0].voices[0].beats[0].notes[0].let { it.string to it.fret })

        // Also test fallback when META-INF/container.xml is omitted and score.xml is present.
        val fallbackMxl = writeZipEntries(mapOf("score.xml" to xmlBytes))
        val fallbackLoaded = MusicXmlReader().readMxl(fallbackMxl)
        assertEquals(original.title, fallbackLoaded.title)
        assertNotNull(fallbackLoaded.tracks.firstOrNull())
    }

    @Test
    fun roundTripsDirectionsGraceNotesAndFingerings() {
        val allDirs = BarDirection.entries
        fun beat(vararg notes: Note) = Beat(duration = Duration.WHOLE, notes = notes.toList())
        val graceA = GraceNote(fret = 5, duration = Duration.THIRTY_SECOND, onBeat = false, isSlide = true)
        val graceB = GraceNote(fret = 2, duration = Duration.SIXTEENTH, onBeat = true, isHopo = true)
        val bars = listOf(
            Bar(0, listOf(Voice(listOf(beat(Note(2, 7, effects = NoteEffects(
                graceNote = graceA, leftFinger = LeftHandFinger.RING, rightFinger = RightHandFinger.M,
            ))))))),
            Bar(1, listOf(Voice(listOf(beat(
                Note(1, 3, effects = NoteEffects(leftFinger = LeftHandFinger.THUMB, rightFinger = RightHandFinger.P)),
                Note(3, 4, effects = NoteEffects(graceNote = graceB, leftFinger = LeftHandFinger.PINKY)),
            ))))),
        ) + allDirs.indices.map { Bar(it + 2, listOf(Voice(listOf(beat(Note(1, 0)))))) }
        val score = Score(
            title = "rt",
            masterBars = listOf(MasterBar(0), MasterBar(1)) + allDirs.mapIndexed { i, d ->
                MasterBar(index = i + 2, directions = setOf(d))
            } + MasterBar(index = allDirs.size + 2, directions = setOf(BarDirection.SEGNO, BarDirection.FINE)),
            tracks = listOf(
                Track(0, "Gtr", false, listOf(64, 59, 55, 50, 45, 40),
                    bars = bars + Bar(allDirs.size + 2, listOf(Voice(listOf(beat(Note(1, 0))))))),
            ),
        )

        val loaded = MusicXmlReader().read(MusicXmlWriter().write(score))

        for (i in allDirs.indices) {
            assertEquals(setOf(allDirs[i]), loaded.masterBars[i + 2].directions, "direction ${allDirs[i]}")
        }
        assertEquals(setOf(BarDirection.SEGNO, BarDirection.FINE), loaded.masterBars[allDirs.size + 2].directions)
        assertTrue(loaded.masterBars[0].directions.isEmpty())

        val b0 = loaded.tracks[0].bars[0].voices[0].beats
        assertEquals(1, b0.size, "grace must not become a beat")
        assertEquals(graceA, b0[0].notes[0].effects.graceNote)
        assertEquals(LeftHandFinger.RING, b0[0].notes[0].effects.leftFinger)
        assertEquals(RightHandFinger.M, b0[0].notes[0].effects.rightFinger)

        val b1 = loaded.tracks[0].bars[1].voices[0].beats
        assertEquals(1, b1.size)
        assertEquals(2, b1[0].notes.size)
        val n1 = b1[0].notes.first { it.string == 1 }
        val n3 = b1[0].notes.first { it.string == 3 }
        assertEquals(null, n1.effects.graceNote)
        assertEquals(LeftHandFinger.THUMB, n1.effects.leftFinger)
        assertEquals(RightHandFinger.P, n1.effects.rightFinger)
        assertEquals(graceB, n3.effects.graceNote)
        assertEquals(LeftHandFinger.PINKY, n3.effects.leftFinger)
    }

    @Test
    fun roundTripsLyricsIncludingHyphenatedWords() {
        fun beat(fret: Int) = Beat(duration = Duration.QUARTER, notes = listOf(Note(1, fret)))
        val rest = Beat(duration = Duration.QUARTER, isRest = true)
        val bars = listOf(
            Bar(0, listOf(Voice(listOf(beat(0), rest, beat(2), beat(3))))),
            Bar(1, listOf(Voice(listOf(beat(0), beat(1), beat(2), beat(3))))),
        )
        val lyrics = listOf(LyricLine(0, "Hel-lo-o world"), LyricLine(1, "la la"), LyricLine(0, "  a-  b"))
        val score = Score(
            title = "ly",
            masterBars = listOf(MasterBar(0), MasterBar(1)),
            tracks = listOf(Track(0, "Gtr", false, listOf(64, 59, 55, 50, 45, 40), bars = bars, lyrics = lyrics)),
        )

        val loaded = MusicXmlReader().read(MusicXmlWriter().write(score))

        assertEquals(lyrics, loaded.tracks[0].lyrics)
    }

    @Test
    fun parsesHandWrittenDirectionsGraceAndFingeringSnippet() {
        val xml = """
            <score-partwise version="4.0">
              <part-list><score-part id="P1"><part-name>G</part-name></score-part></part-list>
              <part id="P1">
                <measure number="1">
                  <attributes><divisions>1</divisions><time><beats>4</beats><beat-type>4</beat-type></time></attributes>
                  <direction><direction-type><segno/></direction-type><sound segno="s1"/></direction>
                  <note><grace slash="yes"/><pitch><step>A</step><octave>3</octave></pitch><voice>1</voice><type>eighth</type>
                    <notations><technical><string>6</string><fret>5</fret></technical></notations></note>
                  <note><pitch><step>B</step><octave>3</octave></pitch><duration>4</duration><voice>1</voice><type>whole</type>
                    <notations><technical><string>5</string><fret>2</fret><fingering>2</fingering><pluck>i</pluck></technical></notations></note>
                </measure>
                <measure number="2">
                  <direction><direction-type><coda/></direction-type><sound coda="c1"/></direction>
                  <direction><direction-type><words>D.S. al Coda</words></direction-type><sound dalsegno="s1"/></direction>
                  <note><pitch><step>E</step><octave>2</octave></pitch><duration>4</duration><voice>1</voice><type>whole</type>
                    <notations><technical><fingering>x</fingering><pluck>z</pluck></technical></notations></note>
                </measure>
              </part>
            </score-partwise>
        """.trimIndent()
        val score = MusicXmlReader().read(xml.encodeToByteArray())

        assertEquals(setOf(BarDirection.SEGNO), score.masterBars[0].directions)
        assertEquals(setOf(BarDirection.CODA, BarDirection.DS_AL_CODA), score.masterBars[1].directions)

        val beats = score.tracks[0].bars[0].voices[0].beats
        assertEquals(1, beats.size)
        val n = beats[0].notes.single()
        assertEquals(5, n.string)
        assertEquals(LeftHandFinger.MIDDLE, n.effects.leftFinger)
        assertEquals(RightHandFinger.I, n.effects.rightFinger)
        // Grace is on string 6, principal on string 5: falls back to first note of the beat.
        assertEquals(GraceNote(fret = 5, duration = Duration.EIGHTH, onBeat = false), n.effects.graceNote)

        val unknown = score.tracks[0].bars[1].voices[0].beats.single().notes.single()
        assertEquals(null, unknown.effects.leftFinger)
        assertEquals(null, unknown.effects.rightFinger)
    }

    @Test
    fun roundTripsGeneratedFixturesAcrossGp4Gp5AndGpx() {
        val loader = ScoreLoader()
        val writer = MusicXmlWriter()
        val reader = MusicXmlReader()
        val fixtureNames = listOf(
            GeneratedFixtures.SOLO_GP5,
            GeneratedFixtures.BAND_GPX,
            GeneratedFixtures.BAND_GP4,
        )

        for (name in fixtureNames) {
            val original = loader.read(GeneratedFixtures.bytes(name))
            val xmlBytes = writer.write(original)
            assertTrue(xmlBytes.isNotEmpty(), "$name: empty MusicXML output")

            val reloaded = reader.read(xmlBytes)

            assertEquals(original.tracks.size, reloaded.tracks.size, "$name: track count")
            assertEquals(original.masterBars.size, reloaded.masterBars.size, "$name: masterBar count")
            assertEquals(original.tempo, reloaded.tempo, "$name: tempo")

            for (tIdx in original.tracks.indices) {
                val origTrack = original.tracks[tIdx]
                val newTrack = reloaded.tracks[tIdx]
                assertEquals(origTrack.isPercussion, newTrack.isPercussion, "$name track $tIdx: percussion")
                if (!origTrack.isPercussion && origTrack.strings.isNotEmpty()) {
                    assertEquals(origTrack.strings, newTrack.strings, "$name track $tIdx: tuning strings")
                }
                assertEquals(origTrack.bars.size, newTrack.bars.size, "$name track $tIdx: bar count")

                for (bIdx in origTrack.bars.indices) {
                    val origNotes = origTrack.bars[bIdx].voices.flatMap { it.beats }.flatMap { it.notes }
                        .map { it.string to it.fret }
                    val newNotes = newTrack.bars[bIdx].voices.flatMap { it.beats }.flatMap { it.notes }
                        .map { it.string to it.fret }
                    assertEquals(origNotes.size, newNotes.size, "$name track $tIdx bar $bIdx: note count")
                    assertEquals(origNotes, newNotes, "$name track $tIdx bar $bIdx: (string, fret) pairs")
                }
            }
        }
    }

    @Test
    fun roundTripsGrandStaffWithTrebleAndBassNotes() {
        fun midiOf(track: Track, note: Note): Int =
            track.strings[note.string - 1] + track.capo + note.fret

        val trebleVoice = Voice(
            beats = listOf(
                Beat(
                    duration = Duration.QUARTER,
                    notes = listOf(
                        Note(
                            string = 1,
                            fret = 0, // E4 = 64
                            effects = NoteEffects(graceNote = GraceNote(fret = 3, duration = Duration.EIGHTH, onBeat = false)),
                        ),
                    ),
                ),
                Beat(duration = Duration.QUARTER, isRest = true),
                Beat(duration = Duration.HALF, notes = listOf(Note(string = 2, fret = 1))), // C4 = 60 (boundary -> staff 1)
            ),
        )
        val bassVoice = Voice(
            beats = listOf(
                Beat(duration = Duration.QUARTER, notes = listOf(Note(string = 5, fret = 3))), // C3 = 48
                Beat(duration = Duration.QUARTER, notes = listOf(Note(string = 3, fret = 4))), // B3 = 59 (boundary -> staff 2)
                Beat(duration = Duration.HALF, isRest = true),
            ),
        )
        val originalTrack = Track(
            index = 0,
            name = "Grand Piano",
            isPercussion = false,
            strings = listOf(64, 59, 55, 50, 45, 40),
            bars = listOf(Bar(masterBarIndex = 0, voices = listOf(trebleVoice, bassVoice))),
            grandStaff = true,
        )
        val score = Score(
            title = "Grand Staff Round-Trip",
            masterBars = listOf(MasterBar(index = 0, timeSignature = TimeSignature(4, 4))),
            tracks = listOf(originalTrack),
            midiChannels = listOf(MidiChannel(0, 100, 64, 0, 0, 0, 0)),
        )

        val xmlBytes = MusicXmlWriter().write(score)
        val xmlText = xmlBytes.decodeToString()
        assertTrue("<staves>2</staves>" in xmlText)
        assertTrue("<clef number=\"1\"><sign>G</sign><line>2</line></clef>" in xmlText)
        assertTrue("<clef number=\"2\"><sign>F</sign><line>4</line></clef>" in xmlText)
        assertTrue("<staff>1</staff>" in xmlText)
        assertTrue("<staff>2</staff>" in xmlText)
        assertFalse("<sign>TAB</sign>" in xmlText)

        val loaded = MusicXmlReader().read(xmlBytes)
        assertEquals(1, loaded.tracks.size)
        val loadedTrack = loaded.tracks[0]
        assertTrue(loadedTrack.grandStaff)
        assertEquals(2, loadedTrack.bars[0].voices.size)

        val loadedV0Pitches = loadedTrack.bars[0].voices[0].beats.flatMap { b -> b.notes.map { midiOf(loadedTrack, it) } }
        val loadedV1Pitches = loadedTrack.bars[0].voices[1].beats.flatMap { b -> b.notes.map { midiOf(loadedTrack, it) } }
        assertEquals(listOf(64, 60), loadedV0Pitches)
        assertEquals(listOf(48, 59), loadedV1Pitches)
        assertNotNull(loadedTrack.bars[0].voices[0].beats[0].notes[0].effects.graceNote)
    }

    @Test
    fun aPartWithoutATuningKeepsItsPitches() {
        fun track(vararg octaves: Int): Track {
            val notes = octaves.joinToString("") { "<note><pitch><step>E</step><octave>$it</octave></pitch><duration>1</duration></note>" }
            val part = "<part id=\"P1\"><measure><attributes><divisions>1</divisions></attributes>$notes</measure></part>"
            val xml = "<score-partwise><part-list><score-part id=\"P1\"/></part-list>$part</score-partwise>"
            return MusicXmlReader().read(xml.encodeToByteArray()).tracks.single()
        }
        for ((octaves, strings) in listOf(intArrayOf(2, 4) to 6, intArrayOf(1, 2) to 4, intArrayOf(1, 5) to 10)) {
            val track = track(*octaves)
            val pitches = track.bars[0].voices[0].beats.flatMap { it.notes }.map { track.strings[it.string - 1] + it.fret }
            assertEquals(octaves.map { 12 * it + 16 }, pitches)
            assertEquals(strings, track.strings.size)
        }
    }

    @Test
    fun importsTwoStaffMusicXmlWithSharedVoiceNumbersSeparatedByBackup() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <score-partwise version="4.0">
              <part-list>
                <score-part id="P1"><part-name>Keyboard</part-name></score-part>
                <score-part id="P2"><part-name>Clef Only Keyboard</part-name></score-part>
              </part-list>
              <part id="P1">
                <measure number="1">
                  <attributes>
                    <divisions>960</divisions>
                    <key><fifths>0</fifths></key>
                    <time><beats>4</beats><beat-type>4</beat-type></time>
                    <staves>2</staves>
                    <clef number="1"><sign>G</sign><line>2</line></clef>
                    <clef number="2"><sign>F</sign><line>4</line></clef>
                  </attributes>
                  <note>
                    <pitch><step>E</step><octave>4</octave></pitch>
                    <duration>1920</duration>
                    <voice>1</voice>
                    <type>half</type>
                    <staff>1</staff>
                  </note>
                  <note>
                    <pitch><step>G</step><octave>4</octave></pitch>
                    <duration>1920</duration>
                    <voice>1</voice>
                    <type>half</type>
                    <staff>1</staff>
                  </note>
                  <backup><duration>3840</duration></backup>
                  <note>
                    <pitch><step>C</step><octave>3</octave></pitch>
                    <duration>1920</duration>
                    <voice>1</voice>
                    <type>half</type>
                    <staff>2</staff>
                  </note>
                  <note>
                    <pitch><step>E</step><octave>2</octave></pitch>
                    <duration>1920</duration>
                    <voice>1</voice>
                    <type>half</type>
                    <staff>2</staff>
                  </note>
                </measure>
              </part>
              <part id="P2">
                <measure number="1">
                  <attributes>
                    <divisions>960</divisions>
                    <time><beats>4</beats><beat-type>4</beat-type></time>
                    <clef number="1"><sign>G</sign><line>2</line></clef>
                    <clef number="2"><sign>F</sign><line>4</line></clef>
                  </attributes>
                  <note>
                    <pitch><step>C</step><octave>4</octave></pitch>
                    <duration>3840</duration>
                    <voice>1</voice>
                    <type>whole</type>
                    <staff>1</staff>
                  </note>
                  <backup><duration>3840</duration></backup>
                  <note>
                    <pitch><step>A</step><octave>2</octave></pitch>
                    <duration>3840</duration>
                    <voice>1</voice>
                    <type>whole</type>
                    <staff>2</staff>
                  </note>
                </measure>
              </part>
            </score-partwise>
        """.trimIndent()

        val score = MusicXmlReader().read(xml.encodeToByteArray())
        assertEquals(2, score.tracks.size)

        val p1 = score.tracks[0]
        assertTrue(p1.grandStaff)
        assertEquals(2, p1.bars[0].voices.size)
        val p1Staff1Pitches = p1.bars[0].voices[0].beats.flatMap { b -> b.notes.map { p1.strings[it.string - 1] + it.fret } }
        val p1Staff2Pitches = p1.bars[0].voices[1].beats.flatMap { b -> b.notes.map { p1.strings[it.string - 1] + it.fret } }
        assertEquals(listOf(64, 67), p1Staff1Pitches)
        assertEquals(listOf(48, 40), p1Staff2Pitches)

        val p2 = score.tracks[1]
        assertTrue(p2.grandStaff)
        assertEquals(2, p2.bars[0].voices.size)
        val p2Staff1Pitches = p2.bars[0].voices[0].beats.flatMap { b -> b.notes.map { p2.strings[it.string - 1] + it.fret } }
        val p2Staff2Pitches = p2.bars[0].voices[1].beats.flatMap { b -> b.notes.map { p2.strings[it.string - 1] + it.fret } }
        assertEquals(listOf(60), p2Staff1Pitches)
        assertEquals(listOf(45), p2Staff2Pitches)
    }
}
