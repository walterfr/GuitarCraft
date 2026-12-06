package com.guitarcraft.io.gp5

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Gp5ReaderTest {
    private val fixtureNames = listOf(
        "In_My_Life_Harpsichord_Solo.gp5",
        "Around_the_world.gp5",
        "zero_agora_eu_sei.gp5",
        "lobao_me_chama.gp5",
        "barao_vermelho_bete_balanco.gp5",
    )

    private fun resolveFixture(name: String): File {
        val candidates = listOf(
            File("../fixtures/$name"),
            File("fixtures/$name"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Fixture not found: $name (cwd=${File(".").absolutePath})")
    }

    @Test
    fun parsesAllFiveGp5FixturesToExactEof() {
        val reader = Gp5Reader()
        val errors = mutableListOf<String>()
        for (name in fixtureNames) {
            val file = resolveFixture(name)
            val bytes = file.readBytes()
            try {
                val result = reader.readWithDiagnostics(bytes)
                val score = result.score
                val noteCount = score.tracks.sumOf { tr ->
                    tr.bars.sumOf { bar ->
                        bar.voices.sumOf { v -> v.beats.sumOf { b -> b.notes.size } }
                    }
                }
                println(
                    "OK Fixture=$name ver=${result.version} title='${score.title}' artist='${score.artist}' " +
                        "tempo=${score.tempo} tracks=${score.tracks.size} bars=${score.masterBars.size} " +
                        "notes=$noteCount remaining=${result.remainingBytes}",
                )
                assertEquals(0, result.remainingBytes, "Expected 0 remaining bytes for $name")
                assertTrue(score.tracks.isNotEmpty(), "Expected tracks for $name")
                assertTrue(score.masterBars.isNotEmpty(), "Expected masterBars for $name")
                assertTrue(score.tempo in 20..400, "Unexpected tempo ${score.tempo} for $name")
                assertTrue(noteCount > 0, "Expected notes > 0 for $name")
            } catch (t: Throwable) {
                println("FAIL Fixture=$name: ${t.message}")
                errors.add("$name: ${t.message}")
            }
        }
        assertTrue(errors.isEmpty(), "Failures:\n${errors.joinToString("\n")}")
    }
}
