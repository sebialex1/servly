package com.sebialex.servly.server

import android.content.Context
import android.net.ConnectivityManager
import android.system.Os
import java.io.File
import java.util.zip.ZipInputStream

/**
 * The built-in Linux userland: a bionic bootstrap (Termux-style packages) run through PRoot.
 *
 * Bionic is the point: the phone's Vulkan/GLES drivers are bionic libraries, so only a bionic
 * guest can load them. Verified on this device - Vulkan inside this rootfs enumerates the
 * Samsung Xclipse 920.
 */
class LinuxEnv(private val context: Context, private val log: (String) -> Unit) {

    private val base = File(context.filesDir, "linux")
    private val bin = File(base, "bin")
    private val rootfs = File(base, "rootfs")
    private val tmp = File(base, "tmp")
    private val proot = File(bin, "proot")
    private val loader = File(bin, "loader")
    private val prefix = "/data/data/com.termux/files/usr"
    private val home = "/data/data/com.termux/files/home"

    @Volatile
    private var ready = false

    val installed: Boolean get() = ready

    @Synchronized
    fun ensure(): Boolean {
        if (ready) return true
        return try {
            bin.mkdirs()
            tmp.mkdirs()
            copyAsset("linux/proot", proot)
            copyAsset("linux/loader", loader)
            copyAsset("linux/loader32", File(bin, "loader32"))
            copyAsset("linux/libtalloc.so.2", File(bin, "libtalloc.so.2"))
            copyAsset("linux/libandroid-shmem.so", File(bin, "libandroid-shmem.so"))
            proot.setExecutable(true)
            loader.setExecutable(true)
            if (!File(rootfs, "$prefix/bin/bash").exists()) {
                log("installing bionic userland...")
                extractBootstrap()
            }
            fixExecutables()
            File(rootfs, home).mkdirs()
            File(rootfs, "$prefix/tmp").mkdirs()
            File(rootfs, "/data/data/com.termux/cache/apt/archives/partial").mkdirs()
            writeResolvConf()
            ready = true
            log("linux ready")
            true
        } catch (e: Exception) {
            log("linux setup failed: ${e.message}")
            false
        }
    }

    /** proot ... bash -lc; the caller appends the command. */
    fun prefix(): List<String> {
        val binds = mutableListOf("-b", "/dev", "-b", "/proc", "-b", "/sys", "-b", "/apex", "-b", "/system")
        for (system in listOf("/vendor", "/odm", "/linkerconfig", "/product", "/storage/self/primary")) {
            if (File(system).exists()) {
                binds += listOf("-b", if (system == "/storage/self/primary") "$system:/sdcard" else "$system:$system")
            }
        }
        binds += listOf("-b", "${bin.absolutePath}:${bin.absolutePath}")
        return listOf(
            proot.absolutePath,
            "-L",
            "--kill-on-exit",
            // Not 0: Termux's apt refuses to run as (fake) root.
            "--change-id=1000:1000",
            "--rootfs=${rootfs.absolutePath}",
            "--cwd=$home",
        ) + binds + listOf("$prefix/bin/bash", "-lc")
    }

    fun environment(): Map<String, String> = mapOf(
        "PROOT_LOADER" to loader.absolutePath,
        "PROOT_TMP_DIR" to tmp.absolutePath,
        "LD_LIBRARY_PATH" to bin.absolutePath,
        "HOME" to home,
        "PATH" to "$prefix/bin",
        "TERM" to "dumb",
        "LANG" to "C.UTF-8",
        // Go, curl and Python look for the CA bundle here; the guest does not use Android's store.
        "SSL_CERT_FILE" to "$prefix/etc/tls/cert.pem",
        "CURL_CA_BUNDLE" to "$prefix/etc/tls/cert.pem",
        "REQUESTS_CA_BUNDLE" to "$prefix/etc/tls/cert.pem",
    )

    private fun extractBootstrap() {
        val symlinks = mutableListOf<Pair<String, String>>() // target to link
        ZipInputStream(context.assets.open("linux/bootstrap.zip")).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (name == "SYMLINKS.txt") {
                    // target←linkPath, one per line; the link is created after extraction.
                    String(zip.readBytes(), Charsets.UTF_8).lineSequence().forEach { line ->
                        val parts = line.split("←")
                        if (parts.size == 2) symlinks += parts[0] to parts[1]
                    }
                    continue
                }
                val target = File(rootfs, prefix.trimStart('/') + "/" + name)
                if (entry.isDirectory) {
                    target.mkdirs()
                    continue
                }
                target.parentFile?.mkdirs()
                target.outputStream().use { out -> zip.copyTo(out) }
                // ZipInputStream does not expose Unix modes: mark the executables by location.
                if (name.startsWith("bin/") || name.startsWith("lib/apt/") || name.startsWith("libexec/") || name.contains(".so")) {
                    target.setExecutable(true)
                }
            }
        }
        for ((linkTarget, linkPath) in symlinks) {
            val link = File(rootfs, prefix.trimStart('/') + "/" + linkPath.removePrefix("./"))
            link.parentFile?.mkdirs()
            try {
                if (link.exists()) link.delete()
                Os.symlink(linkTarget, link.absolutePath)
            } catch (_: Exception) {
            }
        }
        log("bionic userland installed")
    }

    private fun writeResolvConf() {
        val servers = try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.getLinkProperties(cm.activeNetwork)?.dnsServers?.mapNotNull { it.hostAddress } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        val list = if (servers.isEmpty()) listOf("8.8.8.8", "1.1.1.1") else servers
        File(rootfs, "etc").mkdirs()
        File(rootfs, "etc/resolv.conf").writeText(list.joinToString("\n") { "nameserver $it" } + "\n")
        File(rootfs, "etc/hosts").writeText("127.0.0.1 localhost\n::1 localhost\n")
    }

    /** Older installs were extracted before apt's method binaries got their exec bit. */
    private fun fixExecutables() {
        val marker = File(base, ".exec-ok")
        if (marker.exists()) return
        rootfs.walkTopDown().forEach { file ->
            val path = file.path
            if (file.isFile && (path.contains("/bin/") || path.contains("/lib/apt/") || path.contains("/libexec/") || path.endsWith(".so"))) {
                file.setExecutable(true)
            }
        }
        marker.writeText("1")
    }

    private fun copyAsset(path: String, target: File) {        if (target.exists() && target.length() > 0) return
        target.parentFile?.mkdirs()
        context.assets.open(path).use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
    }
}
