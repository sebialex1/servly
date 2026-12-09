package com.sebialex.servly.server

import org.json.JSONArray
import org.json.JSONObject
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

interface McpTools {
    fun runCommand(command: String, timeoutMs: Long): Pair<String, Int>
    fun startProcess(command: String): String
    fun stopProcess(id: String): Boolean
    fun listProcesses(): List<ProcInfo>
    fun readFile(path: String): String
    fun writeFile(path: String, content: String): Boolean
    fun listDir(path: String): List<String>
    fun gpuInfo(): String
    fun systemInfo(): JSONObject
    fun localChat(messages: JSONArray, maxTokens: Int, temperature: Double): String
    fun stackControl(action: String, includeTunnel: Boolean): String
}

private const val MODEL_ID = "local/minicpm5-2b"

/**
 * Minimal server over HTTP: MCP JSON-RPC on POST /mcp plus an OpenAI-compatible /v1 API
 * (/health is open, everything else needs the bearer key).
 */
class McpHttpServer(
    private val port: Int,
    private val tools: McpTools,
    private val key: String,
    private val log: (String) -> Unit,
) {
    @Volatile
    private var running = true
    private var socket: ServerSocket? = null

    fun start() {
        socket = ServerSocket(port)
        thread(isDaemon = true) {
            log("listening on :$port")
            while (running) {
                val client = try {
                    socket?.accept() ?: break
                } catch (e: Exception) {
                    break
                }
                thread(isDaemon = true) { handle(client) }
            }
        }
    }

    fun stop() {
        running = false
        try {
            socket?.close()
        } catch (_: Exception) {
        }
    }

    private fun handle(client: Socket) {
        client.use { s ->
            val reader = s.getInputStream().bufferedReader()
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0) ?: return
            val path = parts.getOrNull(1)?.substringBefore("?") ?: "/"
            var contentLength = 0
            var auth = ""
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx <= 0) continue
                when (line.substring(0, idx).trim().lowercase()) {
                    "content-length" -> contentLength = line.substring(idx + 1).trim().toIntOrNull() ?: 0
                    "authorization" -> auth = line.substring(idx + 1).trim()
                    "x-api-key" -> auth = "Bearer ${line.substring(idx + 1).trim()}"
                }
            }
            val buffer = CharArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val n = reader.read(buffer, read, contentLength - read)
                if (n < 0) break
                read += n
            }
            val body = String(buffer, 0, read)
            val out = s.getOutputStream()
            fun respond(code: Int, text: String) {
                val bytes = text.toByteArray()
                out.write(("HTTP/1.1 $code\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
                out.write(bytes)
                out.flush()
            }

            val token = if (auth.startsWith("Bearer ")) auth.substring(7) else ""
            val authorized = auth.startsWith("Bearer ") && constantTimeEquals(token, key)

            when {
                method == "GET" && path == "/health" -> respond(200, "{\"status\":\"ok\"}")

                path == "/v1" || path.startsWith("/v1/") -> {
                    if (!authorized) {
                        respond(401, errorJson("invalid api key"))
                        return
                    }
                    when {
                        method == "GET" && path == "/v1/models" -> respond(200, modelsJson())
                        method == "POST" && path == "/v1/chat/completions" -> {
                            val request = try {
                                JSONObject(body)
                            } catch (e: Exception) {
                                respond(400, errorJson("bad json"))
                                return
                            }
                            try {
                                val text = tools.localChat(
                                    request.optJSONArray("messages") ?: JSONArray(),
                                    request.optInt("max_tokens", 512),
                                    request.optDouble("temperature", 0.7),
                                )
                                respond(200, completionJson(text))
                            } catch (e: Exception) {
                                respond(503, errorJson(e.message ?: "local model unavailable"))
                            }
                        }
                        else -> respond(404, errorJson("not found"))
                    }
                }

                method == "POST" && path == "/mcp" -> {
                    if (!authorized) {
                        respond(401, "{\"error\":\"unauthorized\"}")
                        return
                    }
                    val request = try {
                        JSONObject(body)
                    } catch (e: Exception) {
                        respond(400, "{\"error\":\"bad json\"}")
                        return
                    }
                    // Notifications have no id and get 202; requests get an answer even
                    // when a lenient client forgets the id.
                    if (request.optString("method").startsWith("notifications/")) {
                        respond(202, "")
                        return
                    }
                    val response = JSONObject().put("jsonrpc", "2.0").put("id", request.opt("id"))
                    try {
                        when (request.optString("method")) {
                            "initialize" -> response.put(
                                "result",
                                JSONObject()
                                    .put("protocolVersion", "2025-06-18")
                                    .put("capabilities", JSONObject().put("tools", JSONObject()))
                                    .put("serverInfo", JSONObject().put("name", "servly").put("version", "0.1.0")),
                            )
                            "ping" -> response.put("result", JSONObject())
                            "tools/list" -> response.put("result", JSONObject().put("tools", toolList()))
                            "tools/call" -> response.put("result", callTool(request.optJSONObject("params") ?: JSONObject()))
                            else -> response.put("error", JSONObject().put("code", -32601).put("message", "unknown method"))
                        }
                    } catch (e: Exception) {
                        response.put("error", JSONObject().put("code", -32603).put("message", e.message ?: "internal error"))
                    }
                    respond(200, response.toString())
                }

                else -> respond(404, "{\"error\":\"not found\"}")
            }
        }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        val x = a.toByteArray()
        val y = b.toByteArray()
        if (x.size != y.size) return false
        var diff = 0
        for (i in x.indices) diff = diff or (x[i].toInt() xor y[i].toInt())
        return diff == 0
    }

    private fun errorJson(message: String): String =
        JSONObject().put("error", JSONObject().put("message", message).put("type", "servly_error")).toString()

    private fun modelsJson(): String = JSONObject()
        .put("object", "list")
        .put(
            "data",
            JSONArray().put(JSONObject().put("id", MODEL_ID).put("object", "model").put("owned_by", "servly")),
        )
        .toString()

    private fun completionJson(text: String): String = JSONObject()
        .put("id", "chatcmpl-servly")
        .put("object", "chat.completion")
        .put("created", System.currentTimeMillis() / 1000)
        .put("model", MODEL_ID)
        .put(
            "choices",
            JSONArray().put(
                JSONObject()
                    .put("index", 0)
                    .put("message", JSONObject().put("role", "assistant").put("content", text))
                    .put("finish_reason", "stop"),
            ),
        )
        .toString()

    private fun tool(name: String, description: String, properties: JSONObject, required: List<String>): JSONObject =
        JSONObject().put("name", name).put("description", description).put(
            "inputSchema",
            JSONObject()
                .put("type", "object")
                .put("properties", properties)
                .put("required", JSONArray(required)),
        )

    private fun toolList(): JSONArray {
        val string = JSONObject().put("type", "string")
        return JSONArray()
            .put(tool("run_command", "Run a shell command, wait for it and return its output.",
                JSONObject().put("command", string).put("timeout_ms", JSONObject().put("type", "number")),
                listOf("command")))
            .put(tool("start_process", "Start a long-running command in the background, returns its id.",
                JSONObject().put("command", string), listOf("command")))
            .put(tool("stop_process", "Stop a background process by id.",
                JSONObject().put("id", string), listOf("id")))
            .put(tool("list_processes", "List background processes started through Servly.", JSONObject(), emptyList()))
            .put(tool("read_file", "Read a text file.",
                JSONObject().put("path", string), listOf("path")))
            .put(tool("write_file", "Write a text file (parents are created).",
                JSONObject().put("path", string).put("content", string), listOf("path", "content")))
            .put(tool("list_dir", "List a directory.",
                JSONObject().put("path", string), listOf("path")))
            .put(tool("gpu_info", "GPU renderer, vendor and driver version from the system driver.", JSONObject(), emptyList()))
            .put(tool("system_info", "Device, battery, storage, network and server information.", JSONObject(), emptyList()))
            .put(tool("local_minicpm_chat", "Run MiniCPM5-2B locally on Xclipse for private/offline agent subtasks.",
                JSONObject()
                    .put("messages", JSONObject().put("type", "array"))
                    .put("max_tokens", JSONObject().put("type", "integer"))
                    .put("temperature", JSONObject().put("type", "number")),
                listOf("messages")))
            .put(tool("local_stack_control", "Start, stop or inspect the local model and tunnel stack.",
                JSONObject()
                    .put("action", JSONObject().put("type", "string").put("enum", JSONArray().put("start").put("stop").put("status")))
                    .put("include_tunnel", JSONObject().put("type", "boolean")),
                listOf("action")))
    }

    private fun callTool(params: JSONObject): JSONObject {
        val name = params.optString("name")
        val args = params.optJSONObject("arguments") ?: JSONObject()
        var isError = false
        val text = try {
            when (name) {
                "run_command" -> {
                    val result = tools.runCommand(args.getString("command"), args.optLong("timeout_ms", 30_000))
                    isError = result.second != 0
                    "exit ${result.second}\n${result.first}"
                }
                "start_process" -> "started ${tools.startProcess(args.getString("command"))}"
                "stop_process" -> if (tools.stopProcess(args.getString("id"))) "stopped" else {
                    isError = true
                    "not found"
                }
                "list_processes" -> tools.listProcesses().joinToString("\n") {
                    "${it.id}  ${if (it.alive) "running" else "exited"}  ${it.command}"
                }
                "read_file" -> tools.readFile(args.getString("path"))
                "write_file" -> if (tools.writeFile(args.getString("path"), args.getString("content"))) "written" else {
                    isError = true
                    "failed"
                }
                "list_dir" -> tools.listDir(args.getString("path")).joinToString("\n")
                "gpu_info" -> tools.gpuInfo()
                "system_info" -> tools.systemInfo().toString(2)
                "local_minicpm_chat" -> tools.localChat(
                    args.optJSONArray("messages") ?: JSONArray(),
                    args.optInt("max_tokens", 512),
                    args.optDouble("temperature", 0.7),
                )
                "local_stack_control" -> tools.stackControl(args.getString("action"), args.optBoolean("include_tunnel", false))
                else -> {
                    isError = true
                    "unknown tool $name"
                }
            }
        } catch (e: Exception) {
            isError = true
            e.message ?: "error"
        }
        return JSONObject()
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            .put("isError", isError)
    }
}
