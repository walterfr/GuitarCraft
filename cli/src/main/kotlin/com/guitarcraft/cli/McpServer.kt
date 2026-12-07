package com.guitarcraft.cli

import com.guitarcraft.io.json.*
import java.io.BufferedReader
import java.io.Writer

/** Minimal MCP server: JSON-RPC 2.0, one JSON message per line. */
class McpServer(private val tools: Tools) {
    private val supported = listOf("2025-06-18", "2025-03-26", "2024-11-05")

    fun serve(input: BufferedReader, out: Writer) {
        while (true) {
            val line = input.readLine() ?: return
            if (line.isBlank()) continue
            handle(line)?.let { out.write(it); out.write("\n"); out.flush() }
        }
    }

    /** Returns the response line, or null for notifications. */
    fun handle(line: String): String? {
        val msg = try {
            SimpleJsonParser.parse(line).asObject() ?: return error(null, -32600, "Invalid Request")
        } catch (e: Exception) {
            return error(null, -32700, "Parse error")
        }
        val id = msg["id"]
        val method = msg["method"]?.asString()
        if (id == null) return null // notification (e.g. notifications/initialized) or stray response
        if (method == null) return null
        val params = msg["params"]?.asObject()
        return try {
            when (method) {
                "initialize" -> {
                    val want = params?.get("protocolVersion")?.asString()
                    ok(id, mapOf(
                        "protocolVersion" to (if (want in supported) want else supported[0]),
                        "capabilities" to mapOf("tools" to emptyMap<String, Any>()),
                        "serverInfo" to mapOf("name" to "guitarcraft-cli", "version" to "1.0.0"),
                    ))
                }
                "ping" -> ok(id, emptyMap<String, Any>())
                "tools/list" -> ok(id, mapOf("tools" to tools.definitions))
                "tools/call" -> {
                    val name = params?.get("name")?.asString() ?: return error(id, -32602, "Missing tool name")
                    ok(id, callTool(name, params["arguments"]?.asObject() ?: JsonObject(emptyMap())))
                }
                else -> error(id, -32601, "Method not found: $method")
            }
        } catch (e: Exception) {
            error(id, -32603, "Internal error: ${e.message}")
        }
    }

    private fun callTool(name: String, args: JsonObject): Map<String, Any> {
        if (tools.definitions.none { it["name"] == name }) throw IllegalStateException("Unknown tool: $name")
        return try {
            result(tools.call(name, args), false)
        } catch (e: Exception) { // policy violations, bad input and unreadable files are tool errors, not protocol errors
            result(e.message ?: e.javaClass.simpleName, true)
        }
    }

    private fun result(text: String, isError: Boolean) = mapOf(
        "content" to listOf(mapOf("type" to "text", "text" to text)),
        "isError" to isError,
    )

    private fun ok(id: JsonValue, result: Any) = encodeJson(mapOf("jsonrpc" to "2.0", "id" to id, "result" to result))
    private fun error(id: JsonValue?, code: Int, message: String) =
        encodeJson(mapOf("jsonrpc" to "2.0", "id" to id, "error" to mapOf("code" to code, "message" to message)))
}
