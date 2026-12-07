package com.guitarcraft.fixtures

import com.guitarcraft.model.Score
import com.guitarcraft.model.TripletFeel

/**
 * Score files generated in code (no third-party media): every fixture is built from a [Score] made by
 * [ScoreGenerator] and encoded by the test-only writers, so tests can compare what a reader returns with
 * what was put in.
 */
internal object GeneratedFixtures {
    internal class Fixture(
        val name: String,
        val bytes: ByteArray,
        /** What the file was generated from (reader output must match it, see the per-format tests). */
        val generated: Score,
        /** Header version string for the binary formats, e.g. "5.10"; null for .gpx. */
        val version: String?,
    )

    private val band = listOf(Kind.LEAD, Kind.BASS, Kind.DRUMS, Kind.SEVEN, Kind.UKE)

    private fun binary(name: String, v: GpVersion, d: Dialect, kinds: List<Kind>, bars: Int, tempo: Int, omitLineBreak: Boolean = false, feel: TripletFeel = TripletFeel.NONE): Fixture {
        val score = ScoreGenerator.generate(d, "Estudo em Mi – $name", kinds, bars, tempo, tripletFeelAll = feel)
        return Fixture(name, GpBinaryWriter(v, omitFinalLineBreak = omitLineBreak).write(score), score, v.header.substringAfter(" v"))
    }

    private fun gpx(name: String, compressed: Boolean, kinds: List<Kind>, bars: Int, tempo: Int): Fixture {
        val score = ScoreGenerator.generate(Dialect.GPX, "Estudo em Mi – $name", kinds, bars, tempo, tempoChange = true)
        val files = linkedMapOf("score.gpif" to GpxContainerWriter.gp6Gpif(score)) + GpxContainerWriter.companionFiles()
        val bcfs = GpxContainerWriter.bcfs(files)
        return Fixture(name, if (compressed) GpxContainerWriter.bcfz(bcfs) else bcfs, score, null)
    }

    /** Single-track, 9 bars: the small "solo" fixture most feature tests (render, export, edit) use. */
    const val SOLO_GP5 = "gp5_v510_solo.gp5"
    const val BAND_GP5_V500 = "gp5_v500_band.gp5"
    const val BAND_GP5_V510 = "gp5_v510_band.gp5"
    const val BAND_GP4 = "gp4_band.gp4"
    const val BAND_GPX = "gpx_band.gpx"

    val all: List<Fixture> by lazy {
        listOf(
            binary("gp3_band.gp3", GpVersion.V3_00, Dialect.GP3, band.take(4), 15, 96),
            binary("gp3_solo.gp3", GpVersion.V3_00, Dialect.GP3, listOf(Kind.LEAD, Kind.DRUMS), 9, 104, feel = TripletFeel.EIGHTH),
            binary("gp4_solo.gp4", GpVersion.V4_00, Dialect.GP4, listOf(Kind.LEAD), 12, 88),
            binary(BAND_GP4, GpVersion.V4_06, Dialect.GP4, band, 15, 120, feel = TripletFeel.EIGHTH),
            binary("gp5_v500_solo.gp5", GpVersion.V5_00, Dialect.GP5, listOf(Kind.LEAD), 9, 100),
            binary(BAND_GP5_V500, GpVersion.V5_00, Dialect.GP5, band, 15, 112),
            binary(SOLO_GP5, GpVersion.V5_10, Dialect.GP5, listOf(Kind.LEAD), 9, 110),
            binary("gp5_v510_solo_no_final_linebreak.gp5", GpVersion.V5_10, Dialect.GP5, listOf(Kind.LEAD, Kind.BASS), 9, 90, omitLineBreak = true),
            binary(BAND_GP5_V510, GpVersion.V5_10, Dialect.GP5, band, 15, 126),
            gpx("gpx_solo.gpx", compressed = true, kinds = listOf(Kind.LEAD), bars = 12, tempo = 120),
            gpx(BAND_GPX, compressed = true, kinds = band.take(4), bars = 15, tempo = 97),
            gpx("gpx_band_uncompressed.gpx", compressed = false, kinds = band.take(3), bars = 12, tempo = 100),
        )
    }

    fun fixture(name: String): Fixture = all.firstOrNull { it.name == name } ?: error("No generated fixture named $name")

    fun bytes(name: String): ByteArray = fixture(name).bytes

    fun withExtension(vararg ext: String): List<Fixture> = all.filter { f -> ext.any { f.name.endsWith(".$it") } }
}
