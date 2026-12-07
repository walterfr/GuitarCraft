package com.guitarcraft.sample

import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.io.gp7.Gp7Writer
import com.guitarcraft.model.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * Builds the bundled sample: our own guitar arrangement of the traditional English tune "Greensleeves"
 * (16th century, public domain). Regenerate with `GUITARCRAFT_WRITE_SAMPLE=1` set when running `:core:jvmTest`.
 */
class SampleScoreTest {
    private val resourcePaths = listOf(
        "composeApp/src/desktopMain/resources/sample.gp",
        "androidApp/src/main/assets/sample.gp",
    )

    private fun root(): File = listOf(File("."), File("..")).first { File(it, "settings.gradle.kts").exists() }

    private fun n(string: Int, fret: Int, fx: NoteEffects = NoteEffects()) = Note(string, fret, effects = fx)

    private fun b(d: Duration, dotted: Boolean = false, vararg notes: Note) =
        Beat(duration = d, isDotted = dotted, notes = notes.toList())

    private fun bar(i: Int, vararg beats: Beat) = Bar(i, listOf(Voice(beats.toList())))

    private fun buildSample(): Score {
        val e = Duration.EIGHTH
        val q = Duration.QUARTER
        // 6/8: a quarter = 2 eighths, a dotted quarter = 3.
        val lead = listOf(
            bar(0, b(q, false, n(1, 3)), b(e, false, n(1, 5)), b(q, false, n(1, 7)), b(e, false, n(1, 8))),
            bar(1, b(q, false, n(1, 7)), b(e, false, n(1, 5)), b(q, false, n(1, 2)), b(e, false, n(2, 3))),
            bar(
                2,
                b(q, true, n(1, 0, NoteEffects(hammerOnPullOff = true))),
                b(e, false, n(1, 2)), b(e, false, n(1, 3)), b(e, false, n(1, 2)),
            ),
            bar(
                3,
                b(q, false, n(1, 3, NoteEffects(slideTypes = setOf(SlideType.SHIFT)))),
                b(q, false, n(1, 5)), b(q, false, n(1, 7)),
            ),
            bar(
                4,
                b(
                    q, true,
                    n(1, 7, NoteEffects(bendPoints = listOf(BendPoint(0, 0), BendPoint(30, 100), BendPoint(60, 100)))),
                ),
                b(e, false, n(1, 5)), b(q, false, n(1, 3)),
            ),
            bar(5, b(q, false, n(1, 2)), b(e, false, n(1, 3)), b(q, false, n(1, 2)), b(e, false, n(1, 0))),
            bar(6, b(q, true, n(2, 3)), b(q, true, n(1, 0))),
            bar(7, b(Duration.HALF, true, n(1, 0, NoteEffects(vibrato = true)))),
        )
        // Bass (G2 D2 A1 E1): chord roots, two dotted quarters per bar.
        val roots = listOf(2 to 2, 3 to 2, 2 to 2, 1 to 0, 3 to 3, 3 to 2, 3 to 2) // (string, fret): E2 B1 E2 G2 C2 B1 B1
        val bass = roots.mapIndexed { i, (s, f) -> bar(i, b(q, true, n(s, f)), b(q, true, n(s, f))) } +
            bar(7, b(Duration.HALF, true, n(2, 2)))
        val masterBars = (0 until 8).map { i ->
            MasterBar(
                index = i,
                timeSignature = TimeSignature(6, 8),
                keySignature = 1, // E minor
                marker = when (i) {
                    0 -> Marker("Theme", 0xE8A23A)
                    4 -> Marker("Answer", 0xE8A23A)
                    else -> null
                },
                barline = if (i == 7) BarlineStyle.FINAL else BarlineStyle.NORMAL,
            )
        }
        return Score(
            title = "Greensleeves",
            subtitle = "Sample arrangement for guitar and bass",
            artist = "Tradicional",
            music = "Traditional (16th century, public domain)",
            tabAuthor = "GuitarCRAFT",
            copyright = "Arrangement released with GuitarCRAFT; the tune is in the public domain.",
            tempo = 90,
            masterBars = masterBars,
            tracks = listOf(
                Track(0, "Lead Guitar", false, listOf(64, 59, 55, 50, 45, 40), channel = 0, effectChannel = 1, bars = lead),
                Track(1, "Bass", false, listOf(43, 38, 33, 28), fretCount = 24, channel = 2, effectChannel = 3, bars = bass),
            ),
            midiChannels = listOf(
                MidiChannel(25, 100, 64, 0, 0, 0, 0), // steel-string guitar
                MidiChannel(33, 100, 64, 0, 0, 0, 0), // fingered bass
            ),
        )
    }

    @Test
    fun bundledSampleMatchesGenerator() {
        val bytes = Gp7Writer().write(buildSample())
        val files = resourcePaths.map { File(root(), it) }
        if (System.getenv("GUITARCRAFT_WRITE_SAMPLE") == "1") files.forEach { it.writeBytes(bytes) }
        files.forEach { assertContentEquals(bytes, it.readBytes(), "${it.path} is stale; rerun with GUITARCRAFT_WRITE_SAMPLE=1") }

        val score = ScoreLoader().read(bytes)
        assertEquals("Greensleeves", score.title)
        assertEquals(listOf("Lead Guitar", "Bass"), score.tracks.map { it.name })
        assertEquals(8, score.masterBars.size)
        score.tracks.forEach { assertEquals(8, it.bars.size) }
        // every bar of both tracks fills a 6/8 measure (12 sixteenths... counted in eighths: 6)
        for (t in score.tracks) for (bar in t.bars) {
            val eighths = bar.voices.single().beats.sumOf { bt ->
                val base = if (bt.duration == Duration.HALF) 4 else if (bt.duration == Duration.QUARTER) 2 else 1
                if (bt.isDotted) base * 3 / 2 else base
            }
            assertEquals(6, eighths, "${t.name} bar ${bar.masterBarIndex}")
        }
    }
}
