package com.guitarcraft.cli

import java.io.InputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.system.exitProcess

private const val USAGE = """Usage: guitarcraft-cli mcp --automation-read-root <dir> --automation-write-root <dir>

Starts an MCP server on stdio. Both roots are required; no file outside them is ever read or written."""

fun main(args: Array<String>) {
    exitProcess(run(args, System.`in`, System.out, System.err))
}

/** Testable entry point; returns the process exit code. stdout carries protocol messages only. */
fun run(args: Array<String>, stdin: InputStream, stdout: OutputStream, stderr: OutputStream): Int {
    val err = PrintStream(stderr, true, "UTF-8")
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
