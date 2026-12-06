package com.guitarcraft.io

import com.guitarcraft.io.gp7.Gp7Reader
import com.guitarcraft.io.gpx.GpxReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GpxAndGp7ReaderTest {
    private fun resolveFixture(name: String): File {
        val candidates = listOf(File("../fixtures/$name"), File("fixtures/$name"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Fixture not found: $name (cwd=${File(".").absolutePath})")
    }

    private fun zipSingleEntry(entryName: String, content: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry(entryName))
            zos.write(content)
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    @Test
    fun parsesBothRealGpxFixtures() {
        val reader = GpxReader()
        val expectedFiles = setOf(
            "score.gpif",
            "misc.xml",
            "BinaryStylesheet",
            "PartConfiguration",
            "LayoutConfiguration",
        )

        val agoraRes = reader.readWithDiagnostics(resolveFixture("agora_so_falta_voce.gpx").readBytes())
        assertEquals(expectedFiles, agoraRes.files)
        val agora = agoraRes.score
        assertEquals("Agora só falta você", agora.title)
        assertEquals("Rita Lee & Tutti Frutti", agora.artist)
        assertEquals(120, agora.tempo)
        assertEquals(1, agora.tracks.size)
        assertEquals(26, agora.masterBars.size)
        assertEquals(listOf(64, 59, 55, 50, 45, 40), agora.tracks[0].strings)
        val agoraNotes = agora.tracks.flatMap { it.bars }.flatMap { it.voices }.flatMap { it.beats }.flatMap { it.notes }
        assertTrue(agoraNotes.isNotEmpty(), "Expected notes in agora_so_falta_voce.gpx")
        assertTrue(agoraNotes.all { it.string in 1..6 }, "String out of 1..6 bounds")

        val califRes = reader.readWithDiagnostics(resolveFixture("californication.gpx").readBytes())
        assertEquals(expectedFiles, califRes.files)
        val calif = califRes.score
        assertEquals("Californication", calif.title)
        assertEquals("Red Hot Chili Peppers", calif.artist)
        assertEquals(97, calif.tempo)
        assertEquals(7, calif.tracks.size)
        assertEquals(132, calif.masterBars.size)
        assertTrue(calif.tracks.any { it.isPercussion && it.name == "Drums" }, "Expected Drums percussion track")
        val bassTrack = calif.tracks.firstOrNull { it.name == "Bass" }
        assertTrue(bassTrack != null && bassTrack.strings.size == 4, "Expected 4-string Bass track")

        val califBeats = calif.tracks.flatMap { it.bars }.flatMap { it.voices }.flatMap { it.beats }
        val califNotes = califBeats.flatMap { it.notes }
        assertTrue(califNotes.isNotEmpty(), "Expected notes in californication.gpx")
        assertTrue(califNotes.any { it.effects.bendPoints.isNotEmpty() }, "Expected bend note in californication.gpx")
        assertTrue(califNotes.any { it.effects.slideTypes.isNotEmpty() }, "Expected slide note in californication.gpx")
        assertTrue(califNotes.any { it.isTied }, "Expected tied note in californication.gpx")
        assertTrue(calif.masterBars.any { it.marker != null }, "Expected section marker in californication.gpx")
    }

    @Test
    fun parsesGp7ZipContainerAndGp7StavesSchema() {
        val gpxBytes = resolveFixture("californication.gpx").readBytes()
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
    fun scoreLoaderAutoDetectsGp5GpxAndGp() {
        val loader = ScoreLoader()
        val gp5Score = loader.read(resolveFixture("In_My_Life_Harpsichord_Solo.gp5").readBytes())
        assertEquals(110, gp5Score.tempo)

        val gpxBytes = resolveFixture("agora_so_falta_voce.gpx").readBytes()
        val gpxScore = loader.read(gpxBytes)
        assertEquals("Agora só falta você", gpxScore.title)

        val gpifBytes = GpxReader.readBcfsFiles(GpxReader.decompressBcfz(gpxBytes))["score.gpif"]!!
        val gpScore = loader.read(zipSingleEntry("Content/score.gpif", gpifBytes))
        assertEquals(gpxScore, gpScore)
    }
}
