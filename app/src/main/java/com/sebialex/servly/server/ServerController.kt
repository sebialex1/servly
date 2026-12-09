package com.sebialex.servly.server

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.PowerManager
import android.os.StatFs
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import com.sebialex.servly.Prefs
import com.sebialex.servly.SecureSettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

data class ProcInfo(val id: String, val command: String, val alive: Boolean, val startedAt: Long)

data class LiveProc(val pid: Int, val name: String)

enum class StackState { STOPPED, STARTING_MODEL, STARTING_TUNNEL, RUNNING, STOPPING, ERROR }

class ServerController(
    private val context: Context,
    private val prefs: Prefs,
    private val secure: SecureSettings,
) : McpTools {

    val lines = mutableStateListOf<String>()
    val processes = mutableStateListOf<ProcInfo>()
    val running = mutableStateOf(false)
    val endpoint = mutableStateOf("")
    val tunnelUrl = mutableStateOf<String?>(null)
    /** null = not checked yet, true = reachable, false = the tunnel stopped answering. */
    val tunnelAlive = mutableStateOf<Boolean?>(null)
    val stackState = mutableStateOf(StackState.STOPPED)
    val stackMessage = mutableStateOf("")

    private var server: McpHttpServer? = null
    private var tunnel: CloudflaredTunnel? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null
    private val managed = ConcurrentHashMap<String, Managed>()
    private val seq = AtomicInteger(0)
    private val linux = LinuxEnv(context) { append(it) }
    private val localModel = LocalModel(context, linux, secure) { append(it) }

    private class Managed(val id: String, val command: String, val process: Process, val startedAt: Long) {
        @Volatile var alive = true
        val output = StringBuilder()
    }

    fun start(includeTunnel: Boolean? = null) {
        if (running.value) return
        val tunnelMode = includeTunnel ?: prefs.tunnel
        prefs.tunnel = tunnelMode
        running.value = true
        tunnelAlive.value = null
        stackState.value = StackState.STARTING_MODEL
        stackMessage.value = "Loading model..."
        acquireLocks()
        try {
            context.startForegroundService(Intent(context, ServerService::class.java))
        } catch (e: Exception) {
            append("service failed: ${e.message}")
        }
        thread(isDaemon = true) { monitorTunnel() }
        thread(isDaemon = true) {
            try {
                server = McpHttpServer(prefs.port, this, secure.apiKey) { append(it) }.also { it.start() }
            } catch (e: Exception) {
                append("server failed: ${e.message}")
                running.value = false
                stackState.value = StackState.ERROR
                stackMessage.value = "Server failed"
                return@thread
            }
            val gpu = GpuInfo.query()
            if (!GpuInfo.supported(gpu)) {
                append("unsupported gpu: $gpu")
                stackState.value = StackState.ERROR
                stackMessage.value = "Unsupported GPU"
                return@thread
            }
            if (!localModel.start()) {
                stackState.value = StackState.ERROR
                stackMessage.value = "Model failed"
                return@thread
            }
            if (tunnelMode) {
                stackState.value = StackState.STARTING_TUNNEL
                stackMessage.value = "Starting tunnel..."
                endpoint.value = "starting tunnel..."
                startTunnel()
                waitForTunnel()
                if (tunnelUrl.value == null) {
                    stackState.value = StackState.ERROR
                    stackMessage.value = "Tunnel failed"
                    return@thread
                }
            } else {
                endpoint.value = "http://${localIp()}:${prefs.port}/mcp"
                append("serving on ${endpoint.value}")
            }
            stackState.value = StackState.RUNNING
            stackMessage.value = "Ready"
        }
    }

    private fun startTunnel() {
        tunnel?.stop()
        tunnelUrl.value = null
        tunnelAlive.value = null
        tunnel = CloudflaredTunnel(
            context,
            linux,
            prefs.port,
            onUrl = { url ->
                tunnelUrl.value = url
                endpoint.value = "$url/mcp"
            },
            onLog = { append(it) },
        ).also { it.start() }
    }

    private fun waitForTunnel() {
        var waited = 0
        while (tunnelUrl.value == null && waited < 90 && running.value) {
            Thread.sleep(1000)
            waited++
        }
    }

    /** Long-press while running: new tunnel without reloading the model. */
    fun restartTunnel() {
        if (!running.value) return
        thread(isDaemon = true) {
            stackState.value = StackState.STARTING_TUNNEL
            stackMessage.value = "Starting tunnel..."
            startTunnel()
            waitForTunnel()
            val ok = tunnelUrl.value != null
            stackState.value = if (ok) StackState.RUNNING else StackState.ERROR
            stackMessage.value = if (ok) "Ready" else "Tunnel failed"
        }
    }

    fun stop() {
        stackState.value = StackState.STOPPING
        stackMessage.value = "Stopping..."
        tunnel?.stop()
        tunnel = null
        localModel.stop()
        server?.stop()
        server = null
        managed.values.forEach { it.process.destroy() }
        managed.clear()
        processes.clear()
        running.value = false
        endpoint.value = ""
        tunnelUrl.value = null
        tunnelAlive.value = null
        releaseLocks()
        context.stopService(Intent(context, ServerService::class.java))
        stackState.value = StackState.STOPPED
        stackMessage.value = ""
        append("server stopped")
    }

    fun append(line: String) {
        lines.add(line.trimEnd())
        while (lines.size > 500) lines.removeAt(0)
    }

    private fun acquireLocks() {
        try {
            val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "servly:server").apply {
                setReferenceCounted(false)
                acquire()
            }
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            wifiLock = wifi.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "servly:wifi").apply {
                acquire()
            }
        } catch (e: Exception) {
            append("wake lock failed: ${e.message}")
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        try {
            wifiLock?.takeIf { it.isHeld }?.release()
        } catch (_: Exception) {
        }
        wifiLock = null
    }

    /** Every 30 s, while a tunnel URL is known, check that the tunnel still answers. */
    private fun monitorTunnel() {
        var last: Boolean? = null
        while (running.value) {
            Thread.sleep(30_000)
            if (!running.value) break
            val url = tunnelUrl.value ?: continue
            val alive = tunnel?.isProcessAlive() == true && reachable(url)
            tunnelAlive.value = alive
            if (last != alive) {
                if (!alive) append("tunnel check: not reachable ($url)")
                last = alive
            }
        }
    }

    private fun reachable(url: String): Boolean = try {
        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        conn.requestMethod = "GET"
        conn.responseCode
        conn.disconnect()
        true
    } catch (e: Exception) {
        false
    }

    fun clear() {
        lines.clear()
    }

    fun run(command: String) {
        if (command.isBlank()) return
        append("$ $command")
        thread(isDaemon = true) {
            val (out, code) = runCommand(command, 60_000)
            if (out.isNotBlank()) append(out)
            if (code != 0) append("[exit $code]")
        }
    }

    fun agentPrompt(): String = """
        |Servly endpoint: ${endpoint.value}
        |API key: ${secure.apiKey}
        |
        |This is an MCP server over HTTP (Streamable HTTP).
        |POST JSON-RPC to the endpoint with header: Authorization: Bearer <key>
        |Methods: initialize, tools/list, tools/call
        |Tools: run_command, start_process, stop_process, list_processes, read_file, write_file, list_dir, gpu_info, system_info, local_minicpm_chat, local_stack_control
        |OpenAI-compatible API: ${endpoint.value.removeSuffix("/mcp")}/v1 (same key)
    """.trimMargin()

    fun localIp(): String = try {
        java.util.Collections.list(NetworkInterface.getNetworkInterfaces())
            .filter { it.isUp && !it.isLoopback }
            .sortedByDescending { if (it.name.startsWith("wlan")) 1 else 0 }
            .flatMap { java.util.Collections.list(it.inetAddresses) }
            .filterIsInstance<Inet4Address>()
            .firstOrNull()?.hostAddress ?: "127.0.0.1"
    } catch (e: Exception) {
        "127.0.0.1"
    }

    /** Embedded Alpine through PRoot when it is set up, the Android shell otherwise. */
    private fun shell(command: String): ProcessBuilder {
        val builder = if (linux.ensure()) {
            ProcessBuilder(linux.prefix() + "unset LD_LIBRARY_PATH; $command").also { pb ->
                pb.environment().putAll(linux.environment())
                pb.environment().remove("LD_PRELOAD")
            }
        } else {
            ProcessBuilder("/system/bin/sh", "-c", command)
        }
        return builder.redirectErrorStream(true)
    }

    // ---- McpTools ----

    override fun runCommand(command: String, timeoutMs: Long): Pair<String, Int> {
        val process = shell(command).start()
        val output = StringBuilder()
        val reader = thread(isDaemon = true) {
            process.inputStream.bufferedReader().forEachLine {
                synchronized(output) { output.appendLine(it) }
            }
        }
        val done = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!done) {
            process.destroyForcibly()
            reader.join(500)
            return synchronized(output) { output.toString() } + "\n[timed out after ${timeoutMs}ms]" to 124
        }
        reader.join(1000)
        return synchronized(output) { output.toString() } to process.exitValue()
    }

    override fun startProcess(command: String): String {
        val id = "p${seq.incrementAndGet()}"
        val process = shell(command).start()
        val item = Managed(id, command, process, System.currentTimeMillis())
        managed[id] = item
        refreshProcesses()
        thread(isDaemon = true) {
            process.inputStream.bufferedReader().forEachLine {
                synchronized(item.output) { item.output.appendLine(it) }
            }
            process.waitFor()
            item.alive = false
            refreshProcesses()
        }
        return id
    }

    override fun stopProcess(id: String): Boolean {
        val item = managed[id] ?: return false
        item.process.destroy()
        return true
    }

    override fun listProcesses(): List<ProcInfo> =
        managed.values.sortedBy { it.id }.map { ProcInfo(it.id, it.command, it.alive, it.startedAt) }

    /** Everything in this app's process tree: proot, its shells, cloudflared, apt, ... */
    fun liveProcesses(): List<LiveProc> {
        val myPid = android.os.Process.myPid()
        val myUid = android.os.Process.myUid()
        class Entry(val pid: Int, val ppid: Int, val argv: List<String>)
        val entries = mutableListOf<Entry>()
        File("/proc").listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            try {
                val stat = File(dir, "stat").readText()
                val ppid = stat.substringAfterLast(")").trim().split(" ").getOrNull(1)?.toIntOrNull()
                    ?: return@forEach
                val uid = File(dir, "status").readLines().firstOrNull { it.startsWith("Uid:") }
                    ?.split(Regex("\\s+"))?.getOrNull(1)?.toIntOrNull()
                if (uid != myUid) return@forEach
                val argv = File(dir, "cmdline").readBytes().toString(Charsets.UTF_8)
                    .split('\u0000').filter { it.isNotEmpty() }
                if (argv.isEmpty()) return@forEach
                entries += Entry(pid, ppid, argv)
            } catch (_: Exception) {
            }
        }
        val keep = mutableSetOf(myPid)
        var changed = true
        while (changed) {
            changed = false
            entries.forEach { e ->
                if (e.ppid in keep && e.pid !in keep) {
                    keep += e.pid
                    changed = true
                }
            }
        }
        return entries.filter { it.pid in keep && it.pid != myPid }
            .map { describe(it.pid, it.argv) }
            .sortedBy { it.pid }
    }

    private fun describe(pid: Int, argv: List<String>): LiveProc {
        val cmd = argv.joinToString(" ")
        val name = when {
            cmd.contains("cloudflared") -> "cloudflared"
            cmd.contains("dpkg") -> "dpkg"
            Regex("(^|/)apt(-get)?( |$)").containsMatchIn(cmd) -> "apt"
            argv.first().endsWith("/proot") || argv.first() == "proot" -> "proot"
            argv.first().contains("bash") || argv.first().endsWith("/sh") -> "shell"
            else -> File(argv.first()).name.ifEmpty { "proc" }
        }
        return LiveProc(pid, name)
    }

    private fun refreshProcesses() {
        processes.clear()
        processes.addAll(listProcesses())
    }

    override fun readFile(path: String): String = File(path).readText()

    override fun writeFile(path: String, content: String): Boolean {
        val file = File(path)
        file.parentFile?.mkdirs()
        file.writeText(content)
        return true
    }

    override fun listDir(path: String): List<String> =
        File(path).listFiles()?.sortedBy { it.name }?.map {
            if (it.isDirectory) "${it.name}/" else "${it.name} ${it.length()}"
        } ?: emptyList()

    override fun gpuInfo(): String = GpuInfo.query()

    override fun localChat(messages: JSONArray, maxTokens: Int, temperature: Double): String =
        localModel.chat(messages, maxTokens, temperature)

    override fun stackControl(action: String, includeTunnel: Boolean): String = when (action) {
        "start" -> {
            start(includeTunnel)
            JSONObject().put("state", stackState.value.name.lowercase()).toString()
        }
        "stop" -> {
            stop()
            JSONObject().put("state", "stopped").toString()
        }
        "status" -> JSONObject()
            .put("state", stackState.value.name.lowercase())
            .put("message", stackMessage.value)
            .put("endpoint", endpoint.value)
            .put("model_loaded", localModel.loaded.value)
            .put("tunnel_alive", tunnelAlive.value ?: JSONObject.NULL)
            .toString()
        else -> JSONObject().put("error", "unknown action $action").toString()
    }

    override fun systemInfo(): JSONObject {
        val battery = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val stat = StatFs(context.filesDir.absolutePath)
        return JSONObject()
            .put("device", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
            .put("android", android.os.Build.VERSION.RELEASE)
            .put("ip", localIp())
            .put("port", prefs.port)
            .put("tunnel", prefs.tunnel)
            .put("endpoint", endpoint.value)
            .put("battery_percent", battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
            .put("gpu", GpuInfo.query())
            .put("gpu_supported", GpuInfo.supported())
            .put("free_bytes", stat.availableBytes)
            .put("total_bytes", stat.totalBytes)
            .put("time", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
    }
}
