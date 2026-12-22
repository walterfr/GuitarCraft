package com.guitarcraft.io.gp7

import com.guitarcraft.fixtures.GeneratedFixtures
import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.io.gpif.GpifReader
import com.guitarcraft.model.*
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Gp7WriterTest {
    @Test
    fun roundTripsRichSyntheticScore() {
        val original = buildRichSyntheticScore()
        val bytes = Gp7Writer().write(original)

        assertTrue(bytes.size >= 4)
        assertEquals(0x50.toByte(), bytes[0])
        assertEquals(0x4B.toByte(), bytes[1])
        assertEquals(0x03.toByte(), bytes[2])
        assertEquals(0x04.toByte(), bytes[3])
        assertEquals("7.0", readZipEntry(bytes, "VERSION")?.decodeToString())
        assertEquals("{}", readZipEntry(bytes, "meta.json")?.decodeToString())
        assertEquals("{}", readZipEntry(bytes, "Content/Preferences.json")?.decodeToString())
        assertNotNull(readZipEntry(bytes, "Content/score.gpif"))

        val reloaded = ScoreLoader().read(bytes)

        assertEquals(original.title, reloaded.title)
        assertEquals(original.subtitle, reloaded.subtitle)
        assertEquals(original.artist, reloaded.artist)
        assertEquals(original.album, reloaded.album)
        assertEquals(original.words, reloaded.words)
        assertEquals(original.music, reloaded.music)
        assertEquals(original.copyright, reloaded.copyright)
        assertEquals(original.tabAuthor, reloaded.tabAuthor)
        assertEquals(original.instructions, reloaded.instructions)
        assertEquals(original.notices, reloaded.notices)
        assertEquals(original.tempo, reloaded.tempo)
        assertEquals(original.masterBars, reloaded.masterBars)
        assertEquals(original.midiChannels, reloaded.midiChannels)
        assertEquals(original.tracks.size, reloaded.tracks.size)
        for (i in original.tracks.indices) {
            assertEquals(original.tracks[i], reloaded.tracks[i], "Track $i mismatch")
        }
        assertEquals(original, reloaded)
    }

    @Test
    fun roundTripsTrackLyrics() {
        val base = buildRichSyntheticScore()
        val lyrics = listOf(LyricLine(0, "Hel-lo <wor>ld & two"), LyricLine(2, "Verse two"))
        val original = base.copy(tracks = base.tracks.mapIndexed { i, t -> if (i == 0) t.copy(lyrics = lyrics) else t })
        val reloaded = ScoreLoader().read(Gp7Writer().write(original))
        assertEquals(lyrics, reloaded.tracks[0].lyrics)
        assertTrue(reloaded.tracks.drop(1).all { it.lyrics.isEmpty() })
    }

    @Test
    fun roundTripsManualBarWidths() {
        val base = buildRichSyntheticScore()
        val scaled = base.copy(masterBars = base.masterBars.mapIndexed { i, mb -> if (i == 1) mb.copy(widthScale = 1.5f) else mb })
        val reloaded = ScoreLoader().read(Gp7Writer().write(scaled))
        assertEquals(1.5f, reloaded.masterBars[1].widthScale)
        assertTrue(reloaded.masterBars.filterIndexed { i, _ -> i != 1 }.all { it.widthScale == 1f })
    }

    @Test
    fun roundTripsTrackFx() {
        val base = buildRichSyntheticScore()
        val fx = TrackFx(lowDb = -3.5f, midDb = 2f, highDb = 12f, drive = 0.4f, reverb = 0.25f)
        val original = base.copy(tracks = base.tracks.mapIndexed { i, t -> if (i == 0) t.copy(fx = fx) else t })
        val reloaded = ScoreLoader().read(Gp7Writer().write(original))
        assertEquals(fx, reloaded.tracks[0].fx)
        assertTrue(reloaded.tracks.drop(1).all { it.fx.isBypass })
    }

    @Test
    fun aStylesheetShowsDynamicsWhereOurScoreDoes() {
        fun stylesheet(vararg dynamics: Int): ByteArray? {
            val beats = dynamics.map { Beat(dynamic = it, notes = listOf(Note(1, 0, dynamic = it))) } + Beat(isRest = true, dynamic = 31)
            val track = Track(0, "G", isPercussion = false, strings = listOf(64), bars = listOf(Bar(0, listOf(Voice(beats)))))
            return readZipEntry(Gp7Writer().write(Score(masterBars = listOf(MasterBar(0)), tracks = listOf(track))), "Content/BinaryStylesheet")
        }
        assertEquals(null, stylesheet(95, 95))
        fun flag(name: String, on: Byte) = byteArrayOf(name.length.toByte()) + name.encodeToByteArray() + byteArrayOf(0, on)
        val flags = flag("Global/Font/Artist/bold", 1) + flag("Global/Font/Tempo/bold", 1) + flag("StandardNotation/hideDynamics", 0)
        assertContentEquals(byteArrayOf(0, 0, 0, 3) + flags, stylesheet(95, 47))
    }

    @Test
    fun roundTripsGrandStaffFlag() {
        val base = buildRichSyntheticScore()
        val original = base.copy(tracks = base.tracks.mapIndexed { i, t -> if (i == 0) t.copy(grandStaff = true) else t })
        val reloaded = ScoreLoader().read(Gp7Writer().write(original))
        assertTrue(reloaded.tracks[0].grandStaff)
        assertTrue(reloaded.tracks.drop(1).none { it.grandStaff })
    }

    @Test
    fun roundTripsReEntrantFourStringTunings() {
        val base = buildRichSyntheticScore()
        val guitar = base.tracks.first()
        for (preset in listOf("Ukulele (G C E A)", "Cavaquinho (D G B D)")) {
            val strings = com.guitarcraft.theory.MusicTheory.TUNING_PRESETS.toMap().getValue(preset)
            val score = base.copy(
                tracks = listOf(
                    guitar.copy(
                        strings = strings,
                        capo = 0,
                        bars = guitar.bars.map { Bar(masterBarIndex = it.masterBarIndex, voices = emptyList()) },
                    ),
                ),
                midiChannels = base.midiChannels.take(1),
            )
            val fromGp = ScoreLoader().read(Gp7Writer().write(score))
            assertEquals(strings, fromGp.tracks.single().strings, "$preset .gp order")
            val fromXml = ScoreLoader().read(com.guitarcraft.io.musicxml.MusicXmlWriter().write(score))
            assertEquals(strings, fromXml.tracks.single().strings, "$preset MusicXML order")
        }
    }

    @Test
    fun roundTripsWave3AndWave4Features() {
        val guitarStrings = listOf(64, 59, 55, 50, 45, 40)
        val masterBars = listOf(
            MasterBar(
                index = 0,
                timeSignature = TimeSignature(4, 4),
                directions = setOf(BarDirection.SEGNO, BarDirection.TO_CODA),
            ),
            MasterBar(
                index = 1,
                timeSignature = TimeSignature(5, 4),
                directions = setOf(BarDirection.CODA, BarDirection.FINE),
            ),
            MasterBar(
                index = 2,
                timeSignature = TimeSignature(7, 4),
                directions = setOf(BarDirection.DC, BarDirection.DC_AL_FINE),
            ),
            MasterBar(
                index = 3,
                timeSignature = TimeSignature(4, 4),
                directions = setOf(BarDirection.DS, BarDirection.DS_AL_CODA, BarDirection.DS_AL_FINE),
            ),
        )

        val whammyPoints = listOf(
            BendPoint(position = 0, value = 0),
            BendPoint(position = 25, value = -200, vibrato = true),
            BendPoint(position = 65, value = -100),
            BendPoint(position = 100, value = 50),
        )

        val track0Bars = listOf(
            Bar(
                masterBarIndex = 0,
                voices = listOf(
                    Voice(
                        beats = listOf(
                            Beat(
                                duration = Duration.QUARTER,
                                tuplet = Tuplet(5, 4),
                                automation = BeatAutomation(tempoBpm = 128, volume = 105, balance = 70),
                                effects = BeatEffects(
                                    tapping = true,
                                    vibrato = true,
                                    tremoloBar = whammyPoints,
                                ),
                                notes = listOf(
                                    Note(
                                        string = 1,
                                        fret = 12,
                                        effects = NoteEffects(
                                            graceNote = GraceNote(
                                                fret = 10,
                                                duration = Duration.THIRTY_SECOND,
                                                onBeat = true,
                                                isSlide = true,
                                                isHopo = false,
                                            ),
                                            leftFinger = LeftHandFinger.THUMB,
                                            rightFinger = RightHandFinger.P,
                                            tremoloPicking = Duration.EIGHTH,
                                        ),
                                    ),
                                    Note(
                                        string = 2,
                                        fret = 13,
                                        effects = NoteEffects(
                                            graceNote = GraceNote(
                                                fret = 11,
                                                duration = Duration.SIXTEENTH,
                                                onBeat = false,
                                                isSlide = false,
                                                isHopo = true,
                                            ),
                                            leftFinger = LeftHandFinger.INDEX,
                                            rightFinger = RightHandFinger.I,
                                            tremoloPicking = Duration.SIXTEENTH,
                                        ),
                                    ),
                                ),
                            ),
                            Beat(
                                duration = Duration.EIGHTH,
                                tuplet = Tuplet(7, 4),
                                notes = listOf(
                                    Note(
                                        string = 3,
                                        fret = 9,
                                        effects = NoteEffects(
                                            leftFinger = LeftHandFinger.MIDDLE,
                                            rightFinger = RightHandFinger.M,
                                            tremoloPicking = Duration.THIRTY_SECOND,
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
            Bar(
                masterBarIndex = 1,
                voices = listOf(
                    Voice(
                        beats = listOf(
                            Beat(
                                duration = Duration.QUARTER,
                                isRest = true,
                                automation = BeatAutomation(tempoBpm = 160, volume = 85),
                            ),
                            Beat(
                                duration = Duration.QUARTER,
                                notes = listOf(
                                    Note(
                                        string = 4,
                                        fret = 7,
                                        effects = NoteEffects(
                                            leftFinger = LeftHandFinger.RING,
                                            rightFinger = RightHandFinger.A,
                                        ),
                                    ),
                                    Note(
                                        string = 5,
                                        fret = 5,
                                        effects = NoteEffects(
                                            leftFinger = LeftHandFinger.PINKY,
                                            rightFinger = RightHandFinger.C,
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
            Bar(masterBarIndex = 2, voices = listOf(Voice(beats = listOf(Beat(duration = Duration.WHOLE, isRest = true))))),
            Bar(masterBarIndex = 3, voices = listOf(Voice(beats = listOf(Beat(duration = Duration.WHOLE, isRest = true))))),
        )

        val track1Bars = listOf(
            Bar(
                masterBarIndex = 0,
                voices = listOf(
                    Voice(
                        beats = listOf(
                            Beat(duration = Duration.QUARTER, isRest = true),
                            Beat(
                                duration = Duration.QUARTER,
                                notes = listOf(Note(string = 1, fret = 2)),
                                automation = BeatAutomation(tempoBpm = 144, balance = 32),
                            ),
                        ),
                    ),
                ),
            ),
            Bar(masterBarIndex = 1, voices = emptyList()),
            Bar(masterBarIndex = 2, voices = emptyList()),
            Bar(masterBarIndex = 3, voices = emptyList()),
        )

        val original = Score(
            title = "Wave 3 & 4 RoundTrip",
            tempo = 128,
            masterBars = masterBars,
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Lead",
                    isPercussion = false,
                    strings = guitarStrings,
                    channel = 1,
                    bars = track0Bars,
                ),
                Track(
                    index = 1,
                    name = "Rhythm",
                    isPercussion = false,
                    strings = guitarStrings,
                    channel = 2,
                    bars = track1Bars,
                ),
            ),
            midiChannels = listOf(
                MidiChannel(29, 100, 64, 0, 0, 0, 0),
                MidiChannel(25, 100, 64, 0, 0, 0, 0),
            ),
        )

        val gpBytes = Gp7Writer().write(original)
        val reloaded = ScoreLoader().read(gpBytes)
        assertEquals(original, reloaded)
    }

    @Test
    fun readsExternalGpifFallbacksForWave3AndWave4() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <GPIF>
              <GPRevision>10700</GPRevision>
              <Score><Title>External Fallback</Title></Score>
              <MasterTrack>
                <Tracks>0</Tracks>
                <Automations>
                  <Automation><Type>Tempo</Type><Bar>0</Bar><Position>0</Position><Value>120 2</Value></Automation>
                  <Automation><Type>Tempo</Type><Bar>0</Bar><Position>1</Position><Value>150 2</Value></Automation>
                  <Automation><Type>Volume</Type><Bar>0</Bar><Position>1</Position><Value>80</Value></Automation>
                  <Automation><Type>Pan</Type><Bar>0</Bar><Position>1</Position><Value>40</Value></Automation>
                </Automations>
              </MasterTrack>
              <Tracks>
                <Track id="0">
                  <Name>Guitar</Name>
                  <GeneralMidi><PrimaryChannel>0</PrimaryChannel><Program>25</Program></GeneralMidi>
                  <Staves><Staff><Properties>
                    <Property name="Tuning"><Pitches>40 45 50 55 59 64</Pitches></Property>
                  </Properties></Staff></Staves>
                </Track>
              </Tracks>
              <MasterBars>
                <MasterBar>
                  <Time>4/4</Time>
                  <Directions><Target>Segno</Target><Jump>DaDoppiaCoda</Jump></Directions>
                  <Bars>0</Bars>
                </MasterBar>
                <MasterBar>
                  <Time>4/4</Time>
                  <Directions><Jump>ToCoda</Jump></Directions>
                  <Bars>1</Bars>
                </MasterBar>
              </MasterBars>
              <Bars>
                <Bar id="0"><Voices>0 -1 -1 -1</Voices></Bar>
                <Bar id="1"><Voices>1 -1 -1 -1</Voices></Bar>
              </Bars>
              <Voices>
                <Voice id="0"><Beats>0 1</Beats></Voice>
                <Voice id="1"><Beats>2</Beats></Voice>
              </Voices>
              <Beats>
                <Beat id="0">
                  <Dynamic>F</Dynamic>
                  <Vibrato>Slight</Vibrato>
                  <Tremolo>1/32</Tremolo>
                  <Whammy originValue="0" middleValue="-150" destinationValue="0" originOffset="0" middleOffset1="40" middleOffset2="60" destinationOffset="100" />
                  <Properties><Property name="Tapped"><Enable /></Property></Properties>
                  <Rhythm ref="0" />
                  <Notes>0 1</Notes>
                </Beat>
                <Beat id="1">
                  <Dynamic>F</Dynamic>
                  <Properties>
                    <Property name="WhammyBar"><Enable /></Property>
                    <Property name="WhammyBarOriginOffset"><Float>0.0</Float></Property>
                    <Property name="WhammyBarOriginValue"><Float>0.0</Float></Property>
                    <Property name="WhammyBarDestinationOffset"><Float>100.0</Float></Property>
                    <Property name="WhammyBarDestinationValue"><Float>-100.0</Float></Property>
                  </Properties>
                  <Rhythm ref="0" />
                  <Notes>2</Notes>
                </Beat>
                <Beat id="2"><Dynamic>F</Dynamic><Rhythm ref="0" /><Notes>3</Notes></Beat>
              </Beats>
              <Notes>
                <Note id="0">
                  <Properties>
                    <Property name="String"><String>5</String></Property>
                    <Property name="Fret"><Fret>0</Fret></Property>
                  </Properties>
                  <LeftFingering>Open</LeftFingering>
                  <RightFingering>i</RightFingering>
                </Note>
                <Note id="1">
                  <Properties>
                    <Property name="String"><String>4</String></Property>
                    <Property name="Fret"><Fret>5</Fret></Property>
                  </Properties>
                  <LeftFingering>Thumb</LeftFingering>
                </Note>
                <Note id="2">
                  <Properties>
                    <Property name="String"><String>3</String></Property>
                    <Property name="Fret"><Fret>7</Fret></Property>
                  </Properties>
                  <LeftFingering>Pinky</LeftFingering>
                </Note>
                <Note id="3">
                  <Properties>
                    <Property name="String"><String>2</String></Property>
                    <Property name="Fret"><Fret>9</Fret></Property>
                  </Properties>
                </Note>
              </Notes>
              <Rhythms>
                <Rhythm id="0"><NoteValue>Quarter</NoteValue></Rhythm>
              </Rhythms>
            </GPIF>
        """.trimIndent().encodeToByteArray()

        val score = GpifReader().read(xml)
        assertEquals(setOf(BarDirection.SEGNO, BarDirection.TO_CODA), score.masterBars[0].directions)
        assertEquals(setOf(BarDirection.TO_CODA), score.masterBars[1].directions)

        val b0 = score.tracks[0].bars[0].voices[0].beats[0]
        assertEquals(null, b0.automation)
        assertTrue(b0.effects.vibrato)
        assertTrue(b0.effects.tapping)
        assertEquals(
            listOf(BendPoint(0, 0), BendPoint(40, -150), BendPoint(60, -150), BendPoint(100, 0)),
            b0.effects.tremoloBar,
        )
        assertEquals(Duration.THIRTY_SECOND, b0.notes[0].effects.tremoloPicking)
        assertEquals(null, b0.notes[0].effects.leftFinger)
        assertEquals(RightHandFinger.I, b0.notes[0].effects.rightFinger)
        assertEquals(LeftHandFinger.THUMB, b0.notes[1].effects.leftFinger)

        val b1 = score.tracks[0].bars[0].voices[0].beats[1]
        assertEquals(BeatAutomation(tempoBpm = 150, volume = 80, balance = 40), b1.automation)
        assertEquals(listOf(BendPoint(0, 0), BendPoint(100, -100)), b1.effects.tremoloBar)
        assertEquals(LeftHandFinger.PINKY, b1.notes[0].effects.leftFinger)
    }

    @Test
    fun melodicTrackOnChannelNineStaysMelodic() {
        val original = ScoreLoader().read(GeneratedFixtures.bytes(GeneratedFixtures.BAND_GP4))
        assertTrue(original.tracks.any { it.channel == 9 && !it.isPercussion })
        val reloaded = ScoreLoader().read(Gp7Writer().write(original))
        assertEquals(original.tracks.map { it.isPercussion }, reloaded.tracks.map { it.isPercussion })
    }

    @Test
    fun roundTripsGeneratedFixturesAcrossGp4Gp5AndGpx() {
        val loader = ScoreLoader()
        val writer = Gp7Writer()
        val fixtureNames = listOf(
            GeneratedFixtures.SOLO_GP5,
            GeneratedFixtures.BAND_GPX,
            GeneratedFixtures.BAND_GP4,
        )

        for (name in fixtureNames) {
            val original = loader.read(GeneratedFixtures.bytes(name))
            val gpBytes = writer.write(original)

            assertTrue(gpBytes.size >= 4, "$name: output too small")
            assertEquals(0x50.toByte(), gpBytes[0], "$name: expected ZIP magic 'P'")
            assertEquals(0x4B.toByte(), gpBytes[1], "$name: expected ZIP magic 'K'")
            assertEquals(0x03.toByte(), gpBytes[2], "$name: expected ZIP magic 0x03")
            assertEquals(0x04.toByte(), gpBytes[3], "$name: expected ZIP magic 0x04")

            val reloaded = loader.read(gpBytes)

            assertEquals(original.tracks.size, reloaded.tracks.size, "$name: track count")
            assertEquals(original.masterBars.size, reloaded.masterBars.size, "$name: masterBar count")
            assertEquals(original.tempo, reloaded.tempo, "$name: tempo")

            for (tIdx in original.tracks.indices) {
                val origTrack = original.tracks[tIdx]
                val newTrack = reloaded.tracks[tIdx]
                assertEquals(origTrack.strings, newTrack.strings, "$name track $tIdx: tuning strings")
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
    fun strictXmlValidationOfCustomGcExtensionsAndRoundTrip() {
        val fx = TrackFx(lowDb = -1.5f, midDb = 2f, highDb = 4.5f, drive = 0.35f, reverb = 0.25f)
        val lyrics = listOf(LyricLine(0, "La-la <test> & more"), LyricLine(1, "Bar two"))
        val score = Score(
            title = "Strict XML & Extensions",
            tempo = 120,
            masterBars = listOf(
                MasterBar(
                    index = 0,
                    timeSignature = TimeSignature(4, 4),
                    barline = BarlineStyle.DASHED,
                    widthScale = 1.6f,
                ),
                MasterBar(
                    index = 1,
                    timeSignature = TimeSignature(4, 4),
                    barline = BarlineStyle.FINAL,
                ),
            ),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Grand Guitar",
                    isPercussion = false,
                    strings = listOf(64, 59, 55, 50, 45, 40),
                    channel = 1,
                    lyrics = lyrics,
                    fx = fx,
                    grandStaff = true,
                    bars = listOf(
                        Bar(
                            masterBarIndex = 0,
                            voices = listOf(
                                Voice(
                                    beats = listOf(
                                        Beat(
                                            duration = Duration.QUARTER,
                                            notes = listOf(
                                                Note(string = 1, fret = 6, forcedAccidental = ForcedAccidental.SHARP),
                                                Note(string = 2, fret = 6, forcedAccidental = ForcedAccidental.FLAT),
                                            ),
                                        ),
                                        Beat(
                                            duration = Duration.QUARTER,
                                            notes = listOf(
                                                Note(string = 3, fret = 4, forcedAccidental = ForcedAccidental.NATURAL),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                        Bar(
                            masterBarIndex = 1,
                            voices = listOf(
                                Voice(
                                    beats = listOf(
                                        Beat(
                                            duration = Duration.WHOLE,
                                            notes = listOf(Note(string = 1, fret = 5)),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
            midiChannels = listOf(
                MidiChannel(instrument = 25, volume = 100, balance = 64, chorus = 0, reverb = 0, phaser = 0, tremolo = 0),
            ),
        )

        val gpBytes = Gp7Writer().write(score)
        var gpifBytes: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(gpBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == "Content/score.gpif") {
                    gpifBytes = zis.readBytes()
                    break
                }
                entry = zis.nextEntry
            }
        }
        val xmlBytes = assertNotNull(gpifBytes, "Expected Content/score.gpif entry in .gp archive")

        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
        }
        val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
        doc.documentElement.normalize()
        assertEquals("GPIF", doc.documentElement.tagName)

        val barlines = doc.getElementsByTagName("GcBarline")
        assertEquals(2, barlines.length)
        assertEquals(listOf("DASHED", "FINAL"), (0 until barlines.length).map { barlines.item(it).textContent.trim() })

        val barWidths = doc.getElementsByTagName("GcBarWidth")
        assertEquals(1, barWidths.length)
        assertEquals("1.6", barWidths.item(0).textContent.trim())

        val grandStaffNodes = doc.getElementsByTagName("GcGrandStaff")
        assertEquals(1, grandStaffNodes.length)

        val trackFxNodes = doc.getElementsByTagName("GcTrackFx")
        assertEquals(1, trackFxNodes.length)
        val fxEl = trackFxNodes.item(0) as Element
        assertEquals("-1.5", fxEl.getAttribute("low"))
        assertEquals("2.0", fxEl.getAttribute("mid"))
        assertEquals("4.5", fxEl.getAttribute("high"))
        assertEquals("0.35", fxEl.getAttribute("drive"))
        assertEquals("0.25", fxEl.getAttribute("reverb"))

        val accidentalNodes = doc.getElementsByTagName("Accidental")
        assertEquals(3, accidentalNodes.length)
        assertEquals(
            listOf("Sharp", "Flat", "Natural"),
            (0 until accidentalNodes.length).map { accidentalNodes.item(it).textContent.trim() },
        )

        val lyricsNodes = doc.getElementsByTagName("Lyrics").let { all -> (0 until all.length).map { all.item(it) as Element } }
        val lyricsEl = lyricsNodes.single { it.parentNode.nodeName == "Track" }
        assertTrue(lyricsNodes.any { it.parentNode.nodeName == "Beat" })
        assertEquals("true", lyricsEl.getAttribute("dispatched"))
        val lineNodes = lyricsEl.getElementsByTagName("Line")
        assertEquals(5, lineNodes.length)
        assertEquals(
            "La-la <test> & more",
            (lineNodes.item(0) as Element).getElementsByTagName("Text").item(0).textContent,
        )
        assertEquals(
            "0",
            (lineNodes.item(0) as Element).getElementsByTagName("Offset").item(0).textContent,
        )
        assertEquals(
            "Bar two",
            (lineNodes.item(1) as Element).getElementsByTagName("Text").item(0).textContent,
        )
        assertEquals(
            "1",
            (lineNodes.item(1) as Element).getElementsByTagName("Offset").item(0).textContent,
        )

        val reloaded = Gp7Reader().read(gpBytes)
        assertEquals(score, reloaded)
        assertEquals(BarlineStyle.DASHED, reloaded.masterBars[0].barline)
        assertEquals(1.6f, reloaded.masterBars[0].widthScale)
        assertEquals(BarlineStyle.FINAL, reloaded.masterBars[1].barline)
        assertTrue(reloaded.tracks[0].grandStaff)
        assertEquals(fx, reloaded.tracks[0].fx)
        assertEquals(lyrics, reloaded.tracks[0].lyrics)
        assertEquals(ForcedAccidental.SHARP, reloaded.tracks[0].bars[0].voices[0].beats[0].notes[0].forcedAccidental)
        assertEquals(ForcedAccidental.FLAT, reloaded.tracks[0].bars[0].voices[0].beats[0].notes[1].forcedAccidental)
        assertEquals(ForcedAccidental.NATURAL, reloaded.tracks[0].bars[0].voices[0].beats[1].notes[0].forcedAccidental)
    }

    @Test
    fun icnsArchiveBinaryStructureIsValid() {
        val icnsFile = listOf(
            File("assets/app-icon/guitarcraft.icns"),
            File("../assets/app-icon/guitarcraft.icns"),
        ).firstOrNull { it.isFile }
        assertNotNull(icnsFile, "Expected assets/app-icon/guitarcraft.icns to exist")

        val bytes = icnsFile.readBytes()
        assertTrue(bytes.size >= 16, "ICNS archive too small: ${bytes.size}")
        assertEquals("icns", bytes.copyOfRange(0, 4).decodeToString(), "Expected 'icns' header magic")
        val declaredTotalLength = readBeInt(bytes, 4)
        assertEquals(bytes.size, declaredTotalLength, "ICNS declared length must match file size")

        val pngSignature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val pngChunkTypes = setOf("icp4", "icp5", "icp6", "ic07", "ic08", "ic09", "ic10", "ic11", "ic12", "ic13", "ic14")

        var offset = 8
        var chunkCount = 0
        var pngChunkCount = 0
        while (offset < bytes.size) {
            assertTrue(offset + 8 <= bytes.size, "Truncated ICNS chunk header at offset $offset")
            val chunkType = bytes.copyOfRange(offset, offset + 4).decodeToString()
            val chunkSize = readBeInt(bytes, offset + 4)
            assertTrue(chunkSize >= 8, "Invalid ICNS chunk size $chunkSize for '$chunkType' at offset $offset")
            assertTrue(offset + chunkSize <= bytes.size, "ICNS chunk '$chunkType' exceeds EOF at offset $offset")

            if (chunkType in pngChunkTypes) {
                assertTrue(chunkSize >= 16, "PNG icon chunk '$chunkType' too small: $chunkSize")
                assertContentEquals(
                    pngSignature,
                    bytes.copyOfRange(offset + 8, offset + 16),
                    "Chunk '$chunkType' must start with PNG signature",
                )
                pngChunkCount++
            }
            chunkCount++
            offset += chunkSize
        }

        assertEquals(bytes.size, offset, "ICNS chunk walk must end at exact EOF")
        assertTrue(chunkCount > 0, "Expected at least one ICNS chunk")
        assertTrue(pngChunkCount > 0, "Expected at least one embedded PNG icon chunk")
    }

    private fun readBeInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun buildRichSyntheticScore(): Score {
        val guitarStrings = listOf(64, 59, 55, 50, 45, 40)

        val masterBars = listOf(
            MasterBar(
                index = 0,
                timeSignature = TimeSignature(4, 4),
                keySignature = 1,
                isRepeatStart = true,
                repeatCount = 0,
                alternateEndingMask = 0,
                isDoubleBar = false,
                marker = Marker("Intro & Verse", 0x60A5FA),
                tripletFeel = TripletFeel.EIGHTH,
            ),
            MasterBar(
                index = 1,
                timeSignature = TimeSignature(7, 8),
                keySignature = -2,
                isRepeatStart = false,
                repeatCount = 2,
                alternateEndingMask = 0b01,
                isDoubleBar = true,
                marker = Marker("Bridge <1>", 0x60A5FA),
                tripletFeel = TripletFeel.SIXTEENTH,
            ),
            MasterBar(
                index = 2,
                timeSignature = TimeSignature(4, 4),
                keySignature = 0,
                isRepeatStart = false,
                repeatCount = 0,
                alternateEndingMask = 0b10,
                isDoubleBar = false,
                marker = null,
                tripletFeel = TripletFeel.NONE,
            ),
        )

        val guitarBar0 = Bar(
            masterBarIndex = 0,
            voices = listOf(
                Voice(
                    beats = listOf(
                        Beat(
                            duration = Duration.QUARTER,
                            isDotted = true,
                            chordName = "Am7 & \"9\"",
                            text = "Let ring <intro>",
                            dynamic = 95,
                            effects = BeatEffects(
                                fadeIn = true,
                                brushDirection = BrushDirection.DOWN,
                                pickStroke = PickStroke.DOWN,
                            ),
                            notes = listOf(
                                Note(
                                    string = 1,
                                    fret = 7,
                                    dynamic = 95,
                                    effects = NoteEffects(
                                        bendPoints = listOf(
                                            BendPoint(0, 0),
                                            BendPoint(50, 100),
                                            BendPoint(100, 100),
                                        ),
                                        vibrato = true,
                                        letRing = true,
                                        accent = true,
                                    ),
                                ),
                                Note(
                                    string = 2,
                                    fret = 5,
                                    dynamic = 95,
                                    effects = NoteEffects(
                                        palmMute = true,
                                        hammerOnPullOff = true,
                                        staccato = true,
                                    ),
                                ),
                            ),
                        ),
                        Beat(
                            duration = Duration.EIGHTH,
                            tuplet = Tuplet(3, 2),
                            dynamic = 111,
                            effects = BeatEffects(
                                arpeggio = true,
                                hasRasgueado = true,
                                pickStroke = PickStroke.UP,
                            ),
                            notes = listOf(
                                Note(
                                    string = 3,
                                    fret = 9,
                                    isTied = true,
                                    dynamic = 111,
                                    effects = NoteEffects(
                                        slideTypes = setOf(SlideType.SHIFT, SlideType.LEGATO),
                                        harmonic = HarmonicType.NATURAL,
                                        heavyAccent = true,
                                    ),
                                ),
                            ),
                        ),
                        Beat(
                            duration = Duration.SIXTEENTH,
                            isRest = true,
                            dynamic = 63,
                            notes = emptyList(),
                        ),
                    ),
                ),
                Voice(
                    beats = listOf(
                        Beat(
                            duration = Duration.HALF,
                            dynamic = 47,
                            notes = listOf(
                                Note(
                                    string = 6,
                                    fret = 0,
                                    isDead = true,
                                    isGhost = true,
                                    dynamic = 47,
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val guitarBar1 = Bar(
            masterBarIndex = 1,
            voices = listOf(
                Voice(
                    beats = listOf(
                        Beat(
                            duration = Duration.QUARTER,
                            chordName = "C/G",
                            dynamic = 127,
                            effects = BeatEffects(
                                brushDirection = BrushDirection.UP,
                                slap = true,
                                pop = true,
                            ),
                            notes = listOf(
                                Note(
                                    string = 2,
                                    fret = 10,
                                    dynamic = 127,
                                    effects = NoteEffects(
                                        bendPoints = listOf(
                                            BendPoint(0, 0),
                                            BendPoint(25, 100),
                                            BendPoint(75, 100),
                                            BendPoint(100, 0),
                                        ),
                                        slideTypes = setOf(
                                            SlideType.OUT_DOWN,
                                            SlideType.OUT_UP,
                                            SlideType.IN_BELOW,
                                            SlideType.IN_ABOVE,
                                        ),
                                        harmonic = HarmonicType.PINCH,
                                        trillFret = 12,
                                    ),
                                ),
                            ),
                        ),
                        Beat(
                            duration = Duration.THIRTY_SECOND,
                            dynamic = 79,
                            notes = listOf(
                                Note(
                                    string = 4,
                                    fret = 12,
                                    dynamic = 79,
                                    effects = NoteEffects(harmonic = HarmonicType.ARTIFICIAL),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val guitarBar2 = Bar(
            masterBarIndex = 2,
            voices = listOf(
                Voice(
                    beats = listOf(
                        Beat(
                            duration = Duration.WHOLE,
                            dynamic = 31,
                            notes = listOf(
                                Note(
                                    string = 5,
                                    fret = 5,
                                    dynamic = 31,
                                    effects = NoteEffects(harmonic = HarmonicType.TAPPED),
                                ),
                                Note(
                                    string = 1,
                                    fret = 12,
                                    dynamic = 31,
                                    effects = NoteEffects(harmonic = HarmonicType.SEMI),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val drumBar0 = Bar(
            masterBarIndex = 0,
            voices = listOf(
                Voice(
                    beats = listOf(
                        Beat(
                            duration = Duration.QUARTER,
                            dynamic = 95,
                            notes = listOf(
                                Note(string = 1, fret = 36, dynamic = 95),
                                Note(string = 2, fret = 42, dynamic = 95),
                            ),
                        ),
                        Beat(
                            duration = Duration.QUARTER,
                            dynamic = 15,
                            notes = listOf(
                                Note(string = 1, fret = 38, isGhost = true, dynamic = 15),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val drumBar1 = Bar(masterBarIndex = 1, voices = emptyList())
        val drumBar2 = Bar(masterBarIndex = 2, voices = emptyList())

        return Score(
            title = "Test & <Title> \"1\" 'A'",
            subtitle = "Sub & Title",
            artist = "GuitarCraft <Artist>",
            album = "Album '2026'",
            words = "Lyricist & Co",
            music = "Composer <1>",
            copyright = "© 2026 GuitarCraft",
            tabAuthor = "Tabber",
            instructions = "Play with capo on fret 2",
            notices = listOf("Line 1 & more", "Line 2 <end>"),
            tempo = 132,
            masterBars = masterBars,
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Lead & Rhythm",
                    isPercussion = false,
                    strings = guitarStrings,
                    capo = 2,
                    fretCount = 22,
                    channel = 1,
                    colorRgb = 0x336699,
                    bars = listOf(guitarBar0, guitarBar1, guitarBar2),
                ),
                Track(
                    index = 1,
                    name = "Drums",
                    isPercussion = true,
                    strings = emptyList(),
                    capo = 0,
                    fretCount = 24,
                    channel = 10,
                    colorRgb = 0xCC4422,
                    bars = listOf(drumBar0, drumBar1, drumBar2),
                ),
            ),
            midiChannels = listOf(
                MidiChannel(
                    instrument = 29,
                    volume = 100,
                    balance = 64,
                    chorus = 0,
                    reverb = 0,
                    phaser = 0,
                    tremolo = 0,
                ),
                MidiChannel(
                    instrument = 0,
                    volume = 100,
                    balance = 64,
                    chorus = 0,
                    reverb = 0,
                    phaser = 0,
                    tremolo = 0,
                ),
            ),
        )
    }
}
