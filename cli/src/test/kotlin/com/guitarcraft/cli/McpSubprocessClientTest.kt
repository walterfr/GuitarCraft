package com.guitarcraft.cli

import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.io.gp7.Gp7Writer
import com.guitarcraft.io.json.SimpleJsonParser
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.MidiChannel
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpSubprocessClientTest {
    private fun sampleScore(): Score = Score(
        title = "Subproc Test",
        artist = "GuitarCRAFT",
        tempo = 120,
        masterBars = listOf(MasterBar(index = 0)),
        tracks = listOf(
            Track(
                index = 0,
                name = "Lead",
                isPercussion = false,
                strings = listOf(64, 59, 55, 50, 45, 40),
                channel = 0,
                bars = listOf(
                    Bar(
                        masterBarIndex = 0,
                        voices = listOf(
                            Voice(
                                beats = listOf(
                                    Beat(notes = listOf(Note(string = 1, fret = 3))),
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

    @Test
    fun realJvmSubprocessHandlesMcpProtocolAndToolCalls() {
        val tmp: Path = Files.createTempDirectory("gc-mcp-subproc")
        val readRoot = Files.createDirectory(tmp.resolve("read"))
        val writeRoot = Files.createDirectory(tmp.resolve("write"))
        val scoreBytes = Gp7Writer().write(sampleScore())
        Files.write(tmp.resolve("secret.gp"), scoreBytes)
        Files.write(readRoot.resolve("song.gp"), scoreBytes)

        val javaBin = Paths.get(
            System.getProperty("java.home"),
            "bin",
            if (System.getProperty("os.name").lowercase().contains("win")) "java.exe" else "java",
        ).toString()

        val process = ProcessBuilder(
            javaBin,
            "-cp",
            System.getProperty("java.class.path"),
            "com.guitarcraft.cli.MainKt",
            "mcp",
            "--automation-read-root",
            readRoot.toString(),
            "--automation-write-root",
            writeRoot.toString(),
        ).start()

        val stderrBuf = StringBuilder()
        val stderrThread = Thread {
            process.errorStream.bufferedReader(StandardCharsets.UTF_8).use { errReader ->
                errReader.lineSequence().forEach { line ->
                    stderrBuf.appendLine(line)
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        try {
            val stdin = BufferedWriter(OutputStreamWriter(process.outputStream, StandardCharsets.UTF_8))
            val stdout = BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8))

            fun sendLine(json: String) {
                stdin.write(json)
                stdin.newLine()
                stdin.flush()
            }

            fun readReply(): String {
                val line = stdout.readLine()
                assertNotNull(line, "Expected JSON-RPC reply line on stdout, got EOF (stderr=$stderrBuf)")
                return line
            }

            // 1. initialize
            sendLine("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"subproc-client","version":"1.0"}}}""")
            val initReply = SimpleJsonParser.parse(readReply()).asObject()!!
            assertEquals(1, initReply["id"]?.asInt())
            assertEquals("2025-06-18", initReply["result"]?.asObject()?.get("protocolVersion")?.asString())
            assertEquals(
                "guitarcraft-cli",
                initReply["result"]?.asObject()?.get("serverInfo")?.asObject()?.get("name")?.asString(),
            )

            // 2. notifications/initialized (must emit no response) + tools/list
            sendLine("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
            sendLine("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
            val listReply = SimpleJsonParser.parse(readReply()).asObject()!!
            assertEquals(2, listReply["id"]?.asInt(), "notifications/initialized must not emit a response")
            val toolNames = listReply["result"]?.asObject()?.get("tools")?.asArray()?.items
                ?.mapNotNull { it.asObject()?.get("name")?.asString() }
                .orEmpty()
            assertTrue("score_info" in toolNames)
            assertTrue("convert" in toolNames)
            assertTrue("transpose" in toolNames)

            // 3. tools/call score_info
            sendLine("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"score_info","arguments":{"path":"song.gp"}}}""")
            val infoReply = SimpleJsonParser.parse(readReply()).asObject()!!
            assertEquals(3, infoReply["id"]?.asInt())
            val infoResult = infoReply["result"]?.asObject()!!
            assertEquals(false, infoResult["isError"]?.asBool())
            val infoText = infoResult["content"]?.asArray()?.get(0)?.asObject()?.get("text")?.asString()!!
            val infoJson = SimpleJsonParser.parse(infoText).asObject()!!
            assertEquals("Subproc Test", infoJson["title"]?.asString())
            assertEquals(120, infoJson["tempo"]?.asInt())

            // 4. tools/call convert for .musicxml, .txt, .svg, .pdf, .wav
            val exportExts = listOf("musicxml", "txt", "svg", "pdf", "wav")
            var nextId = 4
            for (ext in exportExts) {
                val id = nextId++
                val outName = "converted.$ext"
                sendLine("""{"jsonrpc":"2.0","id":$id,"method":"tools/call","params":{"name":"convert","arguments":{"input":"song.gp","output":"$outName"}}}""")
                val convReply = SimpleJsonParser.parse(readReply()).asObject()!!
                assertEquals(id, convReply["id"]?.asInt())
                assertEquals(false, convReply["result"]?.asObject()?.get("isError")?.asBool())
                val outPath = writeRoot.resolve(outName)
                assertTrue(Files.isRegularFile(outPath), "Expected output file $outPath")
                assertTrue(Files.size(outPath) > 0, "Expected non-empty output file $outPath")
            }

            // 5. tools/call transpose (semitones: 2 -> up.gp)
            val transposeId = nextId++
            sendLine("""{"jsonrpc":"2.0","id":$transposeId,"method":"tools/call","params":{"name":"transpose","arguments":{"input":"song.gp","output":"up.gp","semitones":2}}}""")
            val transposeReply = SimpleJsonParser.parse(readReply()).asObject()!!
            assertEquals(transposeId, transposeReply["id"]?.asInt())
            assertEquals(false, transposeReply["result"]?.asObject()?.get("isError")?.asBool())
            val upPath = writeRoot.resolve("up.gp")
            assertTrue(Files.isRegularFile(upPath))
            val transposed = ScoreLoader().read(Files.readAllBytes(upPath))
            assertEquals(5, transposed.tracks[0].bars[0].voices[0].beats[0].notes[0].fret)

            // 6. tools/call convert path traversal (../secret.gp)
            val traversalId = nextId
            sendLine("""{"jsonrpc":"2.0","id":$traversalId,"method":"tools/call","params":{"name":"convert","arguments":{"input":"../secret.gp","output":"leaked.gp"}}}""")
            val traversalRaw = readReply()
            assertTrue("\"isError\":true" in traversalRaw, "Expected \"isError\":true in $traversalRaw")
            val traversalReply = SimpleJsonParser.parse(traversalRaw).asObject()!!
            assertEquals(traversalId, traversalReply["id"]?.asInt())
            assertEquals(true, traversalReply["result"]?.asObject()?.get("isError")?.asBool())
            assertFalse(Files.exists(writeRoot.resolve("leaked.gp")))

            // Close stdin cleanly and verify EOF + exit code 0 + clean stderr
            stdin.close()
            assertEquals(null, stdout.readLine(), "Expected EOF on stdout after closing stdin")
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Subprocess did not exit within 30s")
            assertEquals(0, process.exitValue(), "Expected exit code 0, stderr=$stderrBuf")
            stderrThread.join(2000)
            val stderr = stderrBuf.toString()
            assertTrue(stderr.isBlank(), "Expected clean stderr, got: $stderr")
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
            }
            tmp.toFile().deleteRecursively()
        }
    }
}
