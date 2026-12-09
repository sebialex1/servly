package com.sebialex.servly.server

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import com.sebialex.servly.SecureSettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** MiniCPM5-2B on the Xclipse GPU: llama-server inside the embedded Linux. */
class LocalModel(
    private val context: Context,
    private val linux: LinuxEnv,
    private val secure: SecureSettings,
    private val log: (String) -> Unit,
) {
    val loading = mutableStateOf(false)
    val loaded = mutableStateOf(false)

    val modelFile = File(context.filesDir, "linux/models/MiniCPM5-2B-Q4_K_M.gguf")
    private val port = 8081
    private var server: Process? = null

    private companion object {
        const val CONTEXT = 8192
    }

    fun modelPresent(): Boolean {
        if (!modelFile.exists() || modelFile.length() < 1024) return false
        return try {
            val header = ByteArray(4)
            val n = modelFile.inputStream().use { it.read(header) }
            n == 4 && header.contentEquals("GGUF".toByteArray())
        } catch (e: Exception) {
            false
        }
    }

    /** Blocking: downloads the model if needed, starts llama-server and waits for /health. */
    fun start(): Boolean {
        if (loaded.value) return true
        loading.value = true
        try {
            if (!linux.ensure()) {
                log("linux unavailable")
                return false
            }
            if (!modelPresent()) {
                if (modelFile.exists()) {
                    log("model file is incomplete, downloading again")
                    modelFile.delete()
                }
                if (!download()) return false
            }
            val memory = android.app.ActivityManager.MemoryInfo()
            (context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(memory)
            val availableMb = memory.availMem / (1024 * 1024)
            log("available memory: $availableMb MB")
            if (availableMb < 1200) {
                log("not enough free memory to load the model, close other apps")
                return false
            }
            // Offload as much as possible first; shared GPU memory on an 8 GB phone is tight,
            // so fall back step by step when an attempt does not come up.
            for (gpuLayers in listOf(99, 48, 24, 16)) {
                if (startOnce(gpuLayers)) {
                    loaded.value = true
                    return true
                }
                stop()
                log("model failed with $gpuLayers gpu layers, retrying lower")
            }
            return false
        } finally {
            loading.value = false
        }
    }

    private fun startOnce(gpuLayers: Int): Boolean {
        val dir = File(linux.llamaDir())
        val command = listOf(
            File(dir, "llama-server").absolutePath,
            "-m", modelFile.absolutePath,
            "--host", "127.0.0.1", "--port", "$port",
            // One slot, 8k context, quantized KV cache: keeps the GPU allocation small.
            "-ngl", "$gpuLayers", "-c", "$CONTEXT", "-t", "4", "-np", "1", "--no-warmup", "-b", "512", "-ub", "512",
            // Quantized KV needs flash attention, so ask for it explicitly.
            "-fa", "on", "-ctk", "q8_0", "-ctv", "q8_0",
            // We choose ngl/ctx ourselves; the fit probe is what failed before.
            "-fit", "off",
        )
        log("starting llama-server: ngl=$gpuLayers ctx=$CONTEXT kv=q8_0 fa=on")
        val builder = ProcessBuilder(command)
        builder.directory(dir)
        builder.environment()["LD_LIBRARY_PATH"] = "${linux.llamaDir()}:${linux.vulkanLibDir()}"
        builder.environment()["PATH"] = "/system/bin"
        builder.environment().remove("LD_PRELOAD")
        val process = builder.redirectErrorStream(true).start()
        server = process
        thread(isDaemon = true) {
            process.inputStream.bufferedReader().forEachLine { line ->
                log("llama: $line")
            }
        }
        repeat(180) {
            if (!process.isAlive) return false
            if (healthy()) return true
            Thread.sleep(1000)
        }
        return false
    }

    fun stop() {
        server?.destroy()
        server = null
        loaded.value = false
    }

    fun healthy(): Boolean = try {
        val conn = URL("http://127.0.0.1:$port/health").openConnection() as HttpURLConnection
        conn.connectTimeout = 2000
        conn.readTimeout = 2000
        val code = conn.responseCode
        conn.disconnect()
        code == 200
    } catch (e: Exception) {
        false
    }

    fun chat(messages: JSONArray, maxTokens: Int, temperature: Double): String {
        if (!loaded.value) throw IllegalStateException("local model is not running")
        val body = JSONObject()
            .put("messages", messages)
            .put("max_tokens", maxTokens)
            .put("temperature", temperature)
            .toString()
        val conn = URL("http://127.0.0.1:$port/v1/chat/completions").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 5000
        conn.readTimeout = 180_000
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Authorization", "Bearer ${secure.apiKey}")
        conn.outputStream.use { it.write(body.toByteArray()) }
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        return JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
    }

    private fun download(): Boolean {
        val url = "https://huggingface.co/openbmb/MiniCPM5-2B-GGUF/resolve/main/MiniCPM5-2B-Q4_K_M.gguf"
        val part = File(modelFile.parentFile, modelFile.name + ".part")
        modelFile.parentFile?.mkdirs()
        log("downloading MiniCPM5-2B Q4_K_M (~1.5 GB)...")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        val total = conn.contentLengthLong
        try {
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buffer = ByteArray(1 shl 16)
                    var read = 0L
                    var lastLog = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        read += n
                        if (read - lastLog > 100L * 1024 * 1024) {
                            lastLog = read
                            log("downloaded ${read / 1024 / 1024} MB" + if (total > 0) " / ${total / 1024 / 1024} MB" else "")
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        val complete = total <= 0 || part.length() == total
        val magic = try {
            val header = ByteArray(4)
            val n = part.inputStream().use { it.read(header) }
            n == 4 && header.contentEquals("GGUF".toByteArray())
        } catch (e: Exception) {
            false
        }
        if (!complete || !magic) {
            log("model download incomplete or invalid (${part.length()} bytes)")
            part.delete()
            return false
        }
        return part.renameTo(modelFile)
    }
}
