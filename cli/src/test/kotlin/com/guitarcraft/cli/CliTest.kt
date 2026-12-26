package com.guitarcraft.cli

import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.io.gp7.Gp7Writer
import com.guitarcraft.io.json.SimpleJsonParser
import com.guitarcraft.io.json.dumpScore
import com.guitarcraft.model.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CliTest {
    private val tmp: Path = Files.createTempDirectory("gc-cli-test")
    private val readRoot = Files.createDirectory(tmp.resolve("in"))
    private val writeRoot = Files.createDirectory(tmp.resolve("out"))
    private val secret = Files.write(tmp.resolve("secret.gp"), score().let { Gp7Writer().write(it) })
    private val policy = PathPolicy(readRoot, writeRoot)

    private fun score() = Score(
        title = "T", artist = "A",
        masterBars = listOf(MasterBar(index = 0)),
        tracks = listOf(
            Track(
                index = 0, name = "Gtr", isPercussion = false, strings = listOf(64, 59, 55, 50, 45, 40),
                bars = listOf(Bar(0, listOf(Voice(listOf(Beat(notes = listOf(Note(string = 1, fret = 3)))))))),
            ),
        ),
    )

    private fun startExit(vararg args: String): Pair<Int, String> {
        val err = ByteArrayOutputStream()
        val code = run(arrayOf(*args), ByteArrayInputStream(ByteArray(0)), ByteArrayOutputStream(), err)
        return code to err.toString()
    }

    @Test
    fun refusesToStartWithoutBothRoots() {
        assertTrue(startExit("mcp").first != 0)
        assertTrue(startExit("mcp", "--automation-read-root", readRoot.toString()).first != 0)
        assertTrue(startExit("mcp", "--automation-write-root", writeRoot.toString()).first != 0)
        val (code, err) = startExit("mcp", "--automation-read-root", readRoot.toString(), "--automation-write-root", tmp.resolve("missing").toString())
        assertTrue(code != 0 && "Usage" in err)
    }

    @Test
    fun aFileWithNotesLeftOutIsToldOnStderrAndInTheInfo() {
        for ((voices, told) in listOf(4 to false, 5 to true)) {
            val voice = """[{"notes": [{"string": 1, "fret": 2}]}]"""
            val json = """{"measures": [{"voices": [${List(voices) { voice }.joinToString(",")}]}]}"""
            val file = Files.write(readRoot.resolve("$voices.json"), json.toByteArray())
            val (code, err) = startExit("dump-score", file.toString())
            assertEquals(0, code)
            assertEquals(told, "Warning: 1 note(s)" in err, err)
            val info = Tools(policy).call("score_info", SimpleJsonParser.parse("""{"path": "$voices.json"}""").asObject()!!)
            assertEquals(told, "\"notesLeftOut\":1" in info, info)
        }
    }

    @Test
    fun dumpScorePrintsTheParsedScoreOrFailsWithoutOutput() {
        val out = ByteArrayOutputStream()
        val noInput = ByteArrayInputStream(ByteArray(0))
        assertEquals(0, run(arrayOf("dump-score", secret.toString()), noInput, out, ByteArrayOutputStream()))
        assertEquals(dumpScore(ScoreLoader().read(Files.readAllBytes(secret))), out.toString("UTF-8"))

        out.reset()
        val bad = Files.write(tmp.resolve("bad.gp5"), ByteArray(40))
        for (path in listOf(bad, tmp.resolve("missing.gp5"))) {
            val err = ByteArrayOutputStream()
            assertEquals(1, run(arrayOf("dump-score", path.toString()), noInput, out, err))
            assertTrue(path.toString() in err.toString())
        }
        assertEquals(0, out.size())
        assertEquals(2, startExit("dump-score").first)
    }

    @Test
    fun readsOutsideReadRootRejected() {
        Files.write(readRoot.resolve("ok.gp"), Gp7Writer().write(score()))
        policy.readable("ok.gp")
        assertFailsWith<IllegalArgumentException> { policy.readable("../secret.gp") }
        assertFailsWith<IllegalArgumentException> { policy.readable("sub/../../secret.gp") }
        assertFailsWith<IllegalArgumentException> { policy.readable(secret.toString()) }
        // the write root is not readable either
        Files.write(writeRoot.resolve("w.gp"), byteArrayOf(1))
        assertFailsWith<IllegalArgumentException> { policy.readable(writeRoot.resolve("w.gp").toString()) }
    }

    @Test
    fun writesOutsideWriteRootRejected() {
        policy.writable("new/dir/a.gp")
        assertTrue(Files.isDirectory(writeRoot.resolve("new/dir")))
        assertFailsWith<IllegalArgumentException> { policy.writable("../evil.gp") }
        assertFailsWith<IllegalArgumentException> { policy.writable("a/../../evil.gp") }
        assertFailsWith<IllegalArgumentException> { policy.writable(tmp.resolve("evil.gp").toString()) }
        assertFailsWith<IllegalArgumentException> { policy.writable(readRoot.resolve("evil.gp").toString()) }
        assertFailsWith<IllegalArgumentException> { policy.writable(writeRoot.toString()) }
    }

    @Test
    fun symlinkPointingOutIsRejected() {
        val outside = Files.createDirectory(tmp.resolve("outside"))
        try {
            Files.createSymbolicLink(readRoot.resolve("link.gp"), secret)
            Files.createSymbolicLink(writeRoot.resolve("linkdir"), outside)
        } catch (e: Exception) {
            println("symlink creation not permitted here; skipping symlink case")
            return
        }
        assertFailsWith<IllegalArgumentException> { policy.readable("link.gp") }
        assertFailsWith<IllegalArgumentException> { policy.writable("linkdir/x.gp") }
        assertTrue(Files.list(outside).use { it.count() } == 0L)
    }

    @Test
    fun fullStdioSessionConvertsAndTransposes() {
        Files.write(readRoot.resolve("song.gp"), Gp7Writer().write(score()))
        val requests = listOf(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"t","version":"0"}}}""",
            """{"jsonrpc":"2.0","method":"notifications/initialized"}""",
            """{"jsonrpc":"2.0","id":2,"method":"tools/list"}""",
            """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"convert","arguments":{"input":"song.gp","output":"song.musicxml"}}}""",
            """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"convert","arguments":{"input":"../secret.gp","output":"x.gp"}}}""",
            """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"transpose","arguments":{"input":"song.gp","output":"up.gp","semitones":2}}}""",
            """{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"score_info","arguments":{"path":"song.gp"}}}""",
            """{"jsonrpc":"2.0","id":7,"method":"nope"}""",
            "not json",
        )
        val out = ByteArrayOutputStream()
        val code = run(
            arrayOf("mcp", "--automation-read-root", readRoot.toString(), "--automation-write-root", writeRoot.toString()),
            ByteArrayInputStream(requests.joinToString("\n").toByteArray()), out, ByteArrayOutputStream(),
        )
        assertEquals(0, code)
        val replies = out.toString("UTF-8").lines().filter { it.isNotBlank() }
        assertEquals(8, replies.size) // notification gets no reply
        assertTrue("convert" in replies[1] && "transpose" in replies[1] && "score_info" in replies[1])
        assertTrue(Files.size(writeRoot.resolve("song.musicxml")) > 0)
        assertTrue("\"isError\":false" in replies[2])
        assertTrue("\"isError\":true" in replies[3] && !Files.exists(writeRoot.resolve("x.gp")))
        val up = ScoreLoader().read(Files.readAllBytes(writeRoot.resolve("up.gp")))
        assertEquals(5, up.tracks[0].bars[0].voices[0].beats[0].notes[0].fret) // 3 + 2 on same string
        assertTrue("notes\\\":1" in replies[5] && "title\\\":\\\"T" in replies[5]) // JSON nested in the text content
        assertTrue("-32601" in replies[6])
        assertTrue("-32700" in replies[7])
    }
}
