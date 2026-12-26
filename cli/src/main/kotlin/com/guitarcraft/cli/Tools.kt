package com.guitarcraft.cli

import com.guitarcraft.audio.MidiWriter
import com.guitarcraft.audio.WavAudioRenderer
import com.guitarcraft.edit.ScoreEditor
import com.guitarcraft.export.ScoreAsciiWriter
import com.guitarcraft.export.ScorePdfWriter
import com.guitarcraft.export.ScoreSvgWriter
import com.guitarcraft.io.LoadedScore
import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.io.gp7.Gp7Writer
import com.guitarcraft.io.json.JsonObject
import com.guitarcraft.io.musicxml.MusicXmlWriter
import com.guitarcraft.model.Score
import java.nio.file.Files
import java.nio.file.Path

internal fun readWarning(count: Int): String? =
    "Warning: $count note(s) of the file were left out: GuitarCraft cannot hold them.".takeIf { count > 0 }

/** The three automation tools; every path goes through [policy]. */
class Tools(private val policy: PathPolicy) {
    val definitions: List<Map<String, Any>> = listOf(
        def("score_info", "Read a score file (.gp3 .gp4 .gp5 .gpx .gp .musicxml .mxl .json) and return title, artist, tempo and tracks.",
            mapOf("path" to "string")),
        def("convert", "Convert a score. Output format from extension: .gp .musicxml .mid .txt .svg .pdf .wav.",
            mapOf("input" to "string", "output" to "string")),
        def("transpose", "Transpose all pitched tracks by semitones; output must be .gp or .musicxml.",
            mapOf("input" to "string", "output" to "string", "semitones" to "integer")),
    )

    /** Returns the text result; throws IllegalArgumentException for bad input or policy violations. */
    fun call(name: String, args: JsonObject): String = when (name) {
        "score_info" -> encodeJson(info(load(args.str("path"))))
        "convert" -> {
            val loaded = load(args.str("input"))
            written(loaded, loaded.score, args.str("output"))
        }
        "transpose" -> {
            val semis = args["semitones"]?.asInt() ?: throw IllegalArgumentException("Missing integer 'semitones'")
            val outRaw = args.str("output")
            require(ext(outRaw) in setOf("gp", "musicxml")) { "transpose output must be .gp or .musicxml" }
            val loaded = load(args.str("input"))
            val editor = ScoreEditor(loaded.score)
            editor.transposeScore(semis)
            written(loaded, editor.score, outRaw)
        }
        else -> throw IllegalArgumentException("Unknown tool: $name")
    }

    /** Writes [score], read as [loaded], and tells what neither the reader nor the writer kept. */
    private fun written(loaded: LoadedScore, score: Score, raw: String): String {
        val path = write(score, raw)
        val drums = if (ext(raw) == "musicxml") MusicXmlWriter().notesLeftOut(score) else 0
        return listOfNotNull(
            "Wrote $path",
            readWarning(loaded.notesLeftOut),
            "Warning: $drums grace note(s) of drum tracks were left out of the MusicXML file.".takeIf { drums > 0 },
        ).joinToString("\n")
    }

    private fun load(raw: String): LoadedScore {
        val path = policy.readable(raw)
        require(Files.isRegularFile(path)) { "Not a file: $raw" }
        return ScoreLoader().readCounted(Files.readAllBytes(path))
    }

    private fun write(score: Score, raw: String): Path {
        val ext = ext(raw)
        val bytes = when (ext) {
            "gp" -> Gp7Writer().write(score)
            "musicxml" -> MusicXmlWriter().write(score)
            "mid" -> MidiWriter().write(score)
            "txt" -> ScoreAsciiWriter().write(score)
            "svg" -> ScoreSvgWriter().write(score)
            "pdf" -> ScorePdfWriter().write(score)
            "wav" -> WavAudioRenderer().render(score)
            else -> throw IllegalArgumentException("Unsupported output extension '.$ext' (use .gp .musicxml .mid .txt .svg .pdf .wav)")
        }
        val path = policy.writable(raw)
        Files.write(path, bytes)
        return path
    }

    private fun info(loaded: LoadedScore): Map<String, Any?> = loaded.score.let { s -> mapOf<String, Any?>(
        "title" to s.title, "artist" to s.artist, "tempo" to s.tempo,
        "tracks" to s.tracks.map { t ->
            mapOf(
                "name" to t.name,
                "isPercussion" to t.isPercussion,
                "strings" to t.strings.size,
                "tuning" to t.strings, // MIDI pitches, high to low
                "bars" to t.bars.size,
                "notes" to t.bars.sumOf { b -> b.voices.sumOf { v -> v.beats.sumOf { it.notes.size } } },
            )
        },
    ) } + if (loaded.notesLeftOut > 0) mapOf("notesLeftOut" to loaded.notesLeftOut) else emptyMap()

    private fun ext(path: String) = path.substringAfterLast('.', "").lowercase()

    private fun JsonObject.str(key: String): String =
        this[key]?.asString() ?: throw IllegalArgumentException("Missing string '$key'")

    private fun def(name: String, desc: String, props: Map<String, String>) = mapOf(
        "name" to name,
        "description" to desc,
        "inputSchema" to mapOf(
            "type" to "object",
            "properties" to props.mapValues { mapOf("type" to it.value) },
            "required" to props.keys.toList(),
        ),
    )
}
