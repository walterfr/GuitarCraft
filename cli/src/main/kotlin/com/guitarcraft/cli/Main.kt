package com.guitarcraft.cli

import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.io.json.dumpScore
import java.io.InputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.system.exitProcess

private const val USAGE = """Usage: guitarcraft-cli mcp --automation-read-root <dir> --automation-write-root <dir>
       guitarcraft-cli dump-score <file>

mcp: starts an MCP server on stdio. Both roots are required; no file outside them is ever read or written.
dump-score: prints the parsed score as canonical JSON (see fixtures/dumps/README.md)."""

fun main(args: Array<String>) {
    exitProcess(run(args, System.`in`, System.out, System.err))
}

/** Testable entry point; returns the process exit code. stdout carries only protocol messages or the dump. */
fun run(args: Array<String>, stdin: InputStream, stdout: OutputStream, stderr: OutputStream): Int {
    val err = PrintStream(stderr, true, "UTF-8")
    if (args.firstOrNull() == "dump-score" && args.size == 2) {
        val json = try {
            val loaded = ScoreLoader().readCounted(Files.readAllBytes(Paths.get(args[1])))
            readWarning(loaded.notesLeftOut)?.let { err.println(it) }
            dumpScore(loaded.score)
        } catch (e: Exception) {
            err.println("Cannot read ${args[1]}: $e")
            return 1
        }
        stdout.write(json.toByteArray(Charsets.UTF_8))
        stdout.flush()
        return 0
    }
    if (args.firstOrNull() != "mcp") {
        err.println(USAGE)
        return 2
    }
    val opts = mutableMapOf<String, String>()
    var i = 1
    while (i < args.size) {
        val key = args[i]
        val value = args.getOrNull(i + 1)
        if (key !in setOf("--automation-read-root", "--automation-write-root") || value == null) {
            err.println("Unknown or incomplete option: $key\n$USAGE")
            return 2
        }
        opts[key] = value
        i += 2
    }
    val roots = listOf("--automation-read-root", "--automation-write-root").map { name ->
        val dir = opts[name]?.let { Paths.get(it) }
        if (dir == null || !Files.isDirectory(dir)) {
            err.println("$name is required and must be an existing directory\n$USAGE")
            return 2
        }
        dir
    }
    val server = McpServer(Tools(PathPolicy(roots[0], roots[1])))
    server.serve(stdin.bufferedReader(Charsets.UTF_8), stdout.writer(Charsets.UTF_8))
    return 0
}
