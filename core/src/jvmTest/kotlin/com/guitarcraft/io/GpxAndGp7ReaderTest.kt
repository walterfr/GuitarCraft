package com.guitarcraft.io

import com.guitarcraft.fixtures.GeneratedFixtures
import com.guitarcraft.fixtures.GpxContainerWriter
import com.guitarcraft.io.gp7.Gp7Reader
import com.guitarcraft.io.gpx.GpxReader
import com.guitarcraft.model.BendPoint
import com.guitarcraft.model.Score
import com.guitarcraft.model.SlideType
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GpxAndGp7ReaderTest {
    /** What a GPIF round trip keeps: GPIF has no MIDI port/channel table, track colours or per-note velocity. */
    private fun Score.gpifView() = copy(
        midiChannels = emptyList(),
        tracks = tracks.map { it.copy(port = 0, channel = 0, effectChannel = 0, colorRgb = 0) },
    )

    private fun zipSingleEntry(entryName: String, content: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry(entryName))
            zos.write(content)
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    private val expectedFiles = setOf("score.gpif", "misc.xml", "BinaryStylesheet", "PartConfiguration", "LayoutConfiguration")

    @Test
    fun parsesEveryGeneratedGpxIncludingUncompressedBcfs() {
        val gpx = GeneratedFixtures.withExtension("gpx")
        assertEquals(3, gpx.size)
        assertTrue(gpx.any { it.bytes.decodeToString(0, 4) == "BCFS" } && gpx.any { it.bytes.decodeToString(0, 4) == "BCFZ" })
        for (f in gpx) {
            val res = GpxReader().readWithDiagnostics(f.bytes)
            assertEquals(expectedFiles, res.files, f.name)
            assertEquals("6000", res.gpRevision, f.name)
            assertEquals(f.generated.gpifView(), res.score.gpifView(), "score read back from ${f.name}")
        }
    }

    @Test
    fun generatedBandGpxExercisesTheFeaturesTheOldRealFilesCovered() {
        val f = GeneratedFixtures.fixture(GeneratedFixtures.BAND_GPX)
        val score = GpxReader().read(f.bytes)
        assertEquals(97, score.tempo)
        assertEquals(4, score.tracks.size)
        assertEquals(15, score.masterBars.size)
        assertTrue(score.tracks.any { it.isPercussion && it.name == "Drums" }, "Expected Drums percussion track")
        assertEquals(4, score.tracks.first { it.name == "Bass" }.strings.size)
        assertEquals(listOf(64, 59, 55, 50, 45, 40), score.tracks[0].strings)
        val beats = score.tracks.flatMap { it.bars }.flatMap { it.voices }.flatMap { it.beats }
        val notes = beats.flatMap { it.notes }
        assertTrue(notes.any { it.effects.bendPoints.isNotEmpty() }, "Expected bend")
        assertTrue(notes.any { it.effects.slideTypes.isNotEmpty() }, "Expected slide")
        assertTrue(notes.any { it.isTied }, "Expected tie")
        assertTrue(notes.any { it.isDead }, "Expected dead note")
        assertTrue(notes.all { it.string in 1..7 })
        assertTrue(beats.any { it.tuplet != null } && beats.any { it.isDotted } && beats.any { it.isRest })
        assertTrue(beats.any { it.automation?.tempoBpm == 140 }, "Expected tempo automation")
        assertTrue(score.masterBars.any { it.marker != null } && score.masterBars.any { it.isRepeatStart })
        assertTrue(score.tracks[0].lyrics.isNotEmpty())
    }

    @Test
    fun bcfzCompressionRoundTripsAndActuallyUsesBackReferences() {
        val files = linkedMapOf("score.gpif" to GpxContainerWriter.gp6Gpif(GeneratedFixtures.fixture(GeneratedFixtures.BAND_GPX).generated)) +
            GpxContainerWriter.companionFiles()
        val bcfs = GpxContainerWriter.bcfs(files)
        val bcfz = GpxContainerWriter.bcfz(bcfs)
        assertTrue(bcfz.size < bcfs.size / 2, "repetitive XML must compress (${bcfz.size} vs ${bcfs.size})")
        assertTrue(GpxReader.decompressBcfz(bcfz).contentEquals(bcfs))
        val back = GpxReader.readBcfsFiles(bcfs)
        assertEquals(files.keys, back.keys)
        for ((k, v) in files) assertTrue(v.contentEquals(back.getValue(k)), k)
        // A back-reference that points before the start of the output is rejected.
        assertFailsWith<IllegalStateException> {
            GpxReader.decompressBcfz("BCFZ".encodeToByteArray() + byteArrayOf(16, 0, 0, 0) + byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()))
        }
    }

    @Test
    fun readsHandWrittenGp6StyleGpif() {
        // Independent of GpifWriter: track properties directly under <Track>, tie/bend/slide/mute as GP6 spells them.
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <GPIF>
              <GPRevision>6000</GPRevision>
              <Score><Title>Hand written</Title><Artist>Nobody</Artist></Score>
              <MasterTrack><Tracks>0</Tracks>
                <Automations><Automation><Type>Tempo</Type><Bar>0</Bar><Position>0</Position><Value>90 2</Value></Automation></Automations>
              </MasterTrack>
              <Tracks>
                <Track id="0"><Name>Gtr</Name>
                  <GeneralMidi><Program>29</Program><PrimaryChannel>0</PrimaryChannel></GeneralMidi>
                  <Properties>
                    <Property name="Tuning"><Pitches>40 45 50 55 59 64</Pitches></Property>
                    <Property name="CapoFret"><Fret>1</Fret></Property>
                  </Properties>
                </Track>
              </Tracks>
              <MasterBars><MasterBar><Time>4/4</Time><Bars>0</Bars></MasterBar></MasterBars>
              <Bars><Bar id="0"><Voices>0</Voices></Bar></Bars>
              <Voices><Voice id="0"><Beats>0 1 2 3</Beats></Voice></Voices>
              <Beats>
                <Beat id="0"><Dynamic>F</Dynamic><Rhythm ref="0"/><Notes>0</Notes></Beat>
                <Beat id="1"><Dynamic>F</Dynamic><Rhythm ref="0"/><Notes>1</Notes></Beat>
                <Beat id="2"><Dynamic>F</Dynamic><Rhythm ref="0"/><Notes>2</Notes></Beat>
                <Beat id="3"><Dynamic>F</Dynamic><Rhythm ref="0"/><Notes>3</Notes></Beat>
              </Beats>
              <Notes>
                <Note id="0"><Properties>
                  <Property name="String"><String>5</String></Property><Property name="Fret"><Fret>7</Fret></Property>
                  <Property name="Bended"><Enable/></Property>
                  <Property name="BendOriginValue"><Float>0</Float></Property>
                  <Property name="BendDestinationValue"><Float>4</Float></Property>
                </Properties></Note>
                <Note id="1"><Tie origin="false" destination="true"/><Properties>
                  <Property name="String"><String>5</String></Property><Property name="Fret"><Fret>7</Fret></Property>
                </Properties></Note>
                <Note id="2"><Properties>
                  <Property name="String"><String>4</String></Property><Property name="Fret"><Fret>5</Fret></Property>
                  <Property name="Slide"><Flags>2</Flags></Property>
                </Properties></Note>
                <Note id="3"><Properties>
                  <Property name="String"><String>0</String></Property><Property name="Fret"><Fret>0</Fret></Property>
                  <Property name="Muted"><Enable/></Property>
                </Properties></Note>
              </Notes>
              <Rhythms><Rhythm id="0"><NoteValue>Quarter</NoteValue></Rhythm></Rhythms>
            </GPIF>
        """.trimIndent().encodeToByteArray()
        val files = linkedMapOf("score.gpif" to xml) + GpxContainerWriter.companionFiles()
        val score = GpxReader().read(GpxContainerWriter.bcfz(GpxContainerWriter.bcfs(files)))
        assertEquals("Hand written", score.title)
        assertEquals(90, score.tempo)
        val t = score.tracks.single()
        assertEquals(listOf(64, 59, 55, 50, 45, 40), t.strings)
        assertEquals(1, t.capo)
        val notes = t.bars.single().voices.single().beats.map { it.notes.single() }
        assertEquals(listOf(1, 1, 2, 6), notes.map { it.string })
        assertEquals(listOf(BendPoint(0, 0), BendPoint(100, 4)), notes[0].effects.bendPoints)
        assertTrue(notes[1].isTied)
        assertEquals(setOf(SlideType.LEGATO), notes[2].effects.slideTypes)
        assertTrue(notes[3].isDead)
    }

    @Test
    fun parsesGp7ZipContainerAndGp7StavesSchema() {
        val gpxBytes = GeneratedFixtures.bytes(GeneratedFixtures.BAND_GPX)
        val bcfsBytes = GpxReader.decompressBcfz(gpxBytes)
        val gpifBytes = GpxReader.readBcfsFiles(bcfsBytes)["score.gpif"]
            ?: error("Missing score.gpif")
        val gpZip = zipSingleEntry("Content/score.gpif", gpifBytes)

        val fromGpx = GpxReader().read(gpxBytes)
        val fromGp7 = Gp7Reader().read(gpZip)
        val fromLoader = ScoreLoader().read(gpZip)
        assertEquals(fromGpx, fromGp7)
        assertEquals(fromGpx, fromLoader)

        val gp7Xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <GPIF>
              <GPRevision>10700</GPRevision>
              <Score>
                <Title>GP7 Staves Test</Title>
                <Artist>Test Artist</Artist>
              </Score>
              <MasterTrack>
                <Tracks>0 1</Tracks>
                <Automations>
                  <Automation><Type>Tempo</Type><Bar>0</Bar><Position>0</Position><Value>140 2</Value></Automation>
                </Automations>
              </MasterTrack>
              <Tracks>
                <Track id="0">
                  <Name>Lead Guitar</Name>
                  <Color>255 0 0</Color>
                  <InstrumentSet><Type>electricGuitar</Type></InstrumentSet>
                  <MidiConnection><PrimaryChannel>0</PrimaryChannel></MidiConnection>
                  <Staves>
                    <Staff>
                      <Properties>
                        <Property name="Tuning"><Pitches>40 45 50 55 59 64</Pitches></Property>
                        <Property name="CapoFret"><Fret>2</Fret></Property>
                        <Property name="FretCount"><Number>22</Number></Property>
                      </Properties>
                    </Staff>
                  </Staves>
                </Track>
                <Track id="1">
                  <Name>Drums</Name>
                  <InstrumentSet><Type>drumKit</Type></InstrumentSet>
                  <MidiConnection><PrimaryChannel>9</PrimaryChannel></MidiConnection>
                  <Staves><Staff><Properties /></Staff></Staves>
                </Track>
              </Tracks>
              <MasterBars>
                <MasterBar>
                  <Time>3/4</Time>
                  <Bars>0 1</Bars>
                </MasterBar>
              </MasterBars>
              <Bars>
                <Bar id="0"><Voices>0 -1 -1 -1</Voices></Bar>
                <Bar id="1"><Voices>-1 -1 -1 -1</Voices></Bar>
              </Bars>
              <Voices>
                <Voice id="0"><Beats>0</Beats></Voice>
              </Voices>
              <Beats>
                <Beat id="0"><Dynamic>F</Dynamic><Rhythm ref="0" /><Notes>0</Notes></Beat>
              </Beats>
              <Notes>
                <Note id="0">
                  <Properties>
                    <Property name="String"><String>0</String></Property>
                    <Property name="Fret"><Fret>12</Fret></Property>
                  </Properties>
                </Note>
              </Notes>
              <Rhythms>
                <Rhythm id="0"><NoteValue>Eighth</NoteValue></Rhythm>
              </Rhythms>
            </GPIF>
        """.trimIndent().encodeToByteArray()

        val gp7Score = ScoreLoader().read(zipSingleEntry("Content/score.gpif", gp7Xml))
        assertEquals("GP7 Staves Test", gp7Score.title)
        assertEquals(140, gp7Score.tempo)
        assertEquals(2, gp7Score.tracks.size)
        val lead = gp7Score.tracks[0]
        assertEquals(listOf(64, 59, 55, 50, 45, 40), lead.strings)
        assertEquals(2, lead.capo)
        assertEquals(22, lead.fretCount)
        assertEquals(false, lead.isPercussion)
        val note = lead.bars[0].voices[0].beats[0].notes[0]
        assertEquals(6, note.string) // GPIF 0 (lowest string) -> 1-based string 6 (high-to-low)
        assertEquals(12, note.fret)
        assertEquals(true, gp7Score.tracks[1].isPercussion)
    }

    @Test
    fun mergesTwoStaffPianoTrackIntoGrandStaffWithoutShiftingFollowingTracks() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <GPIF>
              <GPRevision>10700</GPRevision>
              <Score><Title>Piano</Title></Score>
              <MasterTrack><Tracks>0 1</Tracks></MasterTrack>
              <Tracks>
                <Track id="0">
                  <Name>Piano</Name>
                  <InstrumentSet><Type>keyboard</Type></InstrumentSet>
                  <Staves>
                    <Staff><Properties><Property name="Tuning"><Pitches>0</Pitches></Property></Properties></Staff>
                    <Staff><Properties><Property name="Tuning"><Pitches>0</Pitches></Property></Properties></Staff>
                  </Staves>
                </Track>
                <Track id="1">
                  <Name>Guitar</Name>
                  <InstrumentSet><Type>electricGuitar</Type></InstrumentSet>
                  <Staves><Staff><Properties>
                    <Property name="Tuning"><Pitches>40 45 50 55 59 64</Pitches></Property>
                  </Properties></Staff></Staves>
                </Track>
              </Tracks>
              <MasterBars><MasterBar><Time>4/4</Time><Bars>0 1 2</Bars></MasterBar></MasterBars>
              <Bars>
                <Bar id="0"><Voices>0 -1 -1 -1</Voices></Bar>
                <Bar id="1"><Voices>1 -1 -1 -1</Voices></Bar>
                <Bar id="2"><Voices>2 -1 -1 -1</Voices></Bar>
              </Bars>
              <Voices>
                <Voice id="0"><Beats>0</Beats></Voice>
                <Voice id="1"><Beats>1</Beats></Voice>
                <Voice id="2"><Beats>2</Beats></Voice>
              </Voices>
              <Beats>
                <Beat id="0"><Rhythm ref="0" /><Notes>0</Notes></Beat>
                <Beat id="1"><Rhythm ref="0" /><Notes>1</Notes></Beat>
                <Beat id="2"><Rhythm ref="0" /><Notes>2</Notes></Beat>
              </Beats>
              <Notes>
                <Note id="0"><Properties><Property name="String"><String>0</String></Property><Property name="Fret"><Fret>72</Fret></Property></Properties></Note>
                <Note id="1"><Properties><Property name="String"><String>0</String></Property><Property name="Fret"><Fret>48</Fret></Property></Properties></Note>
                <Note id="2"><Properties><Property name="String"><String>0</String></Property><Property name="Fret"><Fret>5</Fret></Property></Properties></Note>
              </Notes>
              <Rhythms><Rhythm id="0"><NoteValue>Quarter</NoteValue></Rhythm></Rhythms>
            </GPIF>
        """.trimIndent().encodeToByteArray()

        val score = ScoreLoader().read(zipSingleEntry("Content/score.gpif", xml))
        val piano = score.tracks[0]
        assertTrue(piano.grandStaff)
        assertEquals(listOf(72, 48), piano.bars[0].voices.flatMap { v -> v.beats.flatMap { b -> b.notes.map { it.fret } } })
        val guitar = score.tracks[1]
        assertEquals(false, guitar.grandStaff)
        assertEquals(listOf(5), guitar.bars[0].voices.flatMap { v -> v.beats.flatMap { b -> b.notes.map { it.fret } } })
    }

    @Test
    fun scoreLoaderAutoDetectsGp5GpxAndGp() {
        val loader = ScoreLoader()
        val solo = GeneratedFixtures.fixture(GeneratedFixtures.SOLO_GP5)
        val gp5Score = loader.read(solo.bytes)
        assertEquals(solo.generated, gp5Score)
        assertEquals(110, gp5Score.tempo)

        val gpx = GeneratedFixtures.fixture("gpx_solo.gpx")
        val gpxBytes = gpx.bytes
        val gpxScore = loader.read(gpxBytes)
        assertEquals(gpx.generated.title, gpxScore.title)

        val gpifBytes = GpxReader.readBcfsFiles(GpxReader.decompressBcfz(gpxBytes))["score.gpif"]!!
        val gpScore = loader.read(zipSingleEntry("Content/score.gpif", gpifBytes))
        assertEquals(gpxScore, gpScore)
    }
}
