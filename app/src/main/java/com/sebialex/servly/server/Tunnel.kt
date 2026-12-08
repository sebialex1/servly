package com.sebialex.servly.server

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Runs a Cloudflare quick tunnel for the local MCP port and reports its public URL.
 * cloudflared runs inside the embedded Linux: it is a Go program that resolves DNS
 * through /etc/resolv.conf, which only exists in the guest.
 */
class CloudflaredTunnel(
    private val context: Context,
    private val linux: LinuxEnv,
    private val port: Int,
    private val onUrl: (String) -> Unit,
    private val onLog: (String) -> Unit,
) {
    private var process: Process? = null
    private val binary = File(context.filesDir, "linux/bin/cloudflared")
    private val urlRegex = Regex("https://[a-z0-9-]+\\.trycloudflare\\.com")

    // cloudflared's logs mention the API host; only the assigned quick-tunnel URL is the endpoint.
    private val notTunnelUrls = setOf("https://api.trycloudflare.com")

    fun start() {
        thread(isDaemon = true) {
            try {
                if (!linux.ensure()) {
                    onLog("tunnel: linux environment not available")
                    return@thread
                }
                if (!binary.exists() || binary.length() == 0L) download()
                binary.setExecutable(true)
                val builder = ProcessBuilder(
                    linux.prefix() +
                        "${binary.absolutePath} tunnel --url http://127.0.0.1:$port --no-autoupdate --logfile stdout",
                )
                builder.environment().putAll(linux.environment())
                builder.environment().remove("LD_PRELOAD")
                val p = builder.redirectErrorStream(true).start()
                process = p
                p.inputStream.bufferedReader().forEachLine { line ->
                    val text = line.trim()
                    // cloudflared is chatty at startup; keep the URL and real problems only.
                    val interesting = text.contains("trycloudflare.com") ||
                        text.contains("ERR", ignoreCase = true) ||
                        text.contains("failed", ignoreCase = true) ||
                        text.contains("error", ignoreCase = true)
                    if (!interesting) return@forEachLine
                    onLog(text)
                    urlRegex.findAll(text)
                        .map { it.value }
                        .filterNot { it in notTunnelUrls }
                        .lastOrNull()
                        ?.let { onUrl(it) }
                }
            } catch (e: Exception) {
                onLog("tunnel failed: ${e.message}")
            }
        }
    }

    fun stop() {
        process?.destroy()
        process = null
    }

    fun isProcessAlive(): Boolean = process?.isAlive == true

    private fun download() {
        binary.parentFile?.mkdirs()
        onLog("downloading cloudflared...")
        val url = "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-arm64"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        conn.inputStream.use { input -> binary.outputStream().use { input.copyTo(it) } }
        conn.disconnect()
        onLog("cloudflared downloaded (${binary.length()} bytes)")
    }
}
