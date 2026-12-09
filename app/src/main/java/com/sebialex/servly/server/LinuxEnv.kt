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
    private val llama = File(base, "llama")
    private val vklib = File(base, "vklib")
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
            installLlama()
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
        binds += listOf("-b", "${base.absolutePath}:${base.absolutePath}")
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

    fun llamaDir(): String = llama.absolutePath

    fun vulkanLibDir(): String = vklib.absolutePath

    private fun installLlama() {
        llama.mkdirs()
        vklib.mkdirs()
        // Older installs had the backend libraries under versioned names; clear the stale links.
        listOf("libggml-vulkan.so", "libggml-vulkan.so.1", "libggml-cpu.so", "libggml-cpu.so.1").forEach { name ->
            val file = File(llama, name)
            if (file.exists() && java.nio.file.Files.isSymbolicLink(file.toPath())) file.delete()
        }
        listOf("libggml-vulkan.so.1.2.0", "libggml-cpu.so.1.2.0").forEach { name ->
            File(llama, name).takeIf { it.exists() && !java.nio.file.Files.isSymbolicLink(it.toPath()) }?.delete()
        }
        val files = listOf(
            "llama-server",
            "libllama-server-impl.so",
            "libggml-base.so.1.2.0",
            "libggml-cpu.so",
            "libggml-vulkan.so",
            "libggml.so.1.2.0",
            "libllama.so.1.1.1",
            "libllama-common.so.1.1.1",
            "libmtmd.so.1.1.1",
            "libc++_shared.so",
            "libssl.so.3",
            "libcrypto.so.3",
        )
        files.forEach { copyAsset("linux/llama/$it", File(llama, it)) }
        File(llama, "llama-server").setExecutable(true)
        // The binaries link against SONAMEs; the backend loader also looks up the
        // unversioned names, so each asset gets both.
        val links = mapOf(
            "libggml-base.so" to "libggml-base.so.1.2.0",
            "libggml-base.so.1" to "libggml-base.so.1.2.0",
            "libggml-cpu.so.1" to "libggml-cpu.so",
            "libggml-vulkan.so.1" to "libggml-vulkan.so",
            "libggml.so" to "libggml.so.1.2.0",
            "libggml.so.1" to "libggml.so.1.2.0",
            "libllama.so" to "libllama.so.1.1.1",
            "libllama.so.1" to "libllama.so.1.1.1",
            "libllama-common.so" to "libllama-common.so.1.1.1",
            "libllama-common.so.1" to "libllama-common.so.1.1.1",
            "libmtmd.so" to "libmtmd.so.1.1.1",
            "libmtmd.so.1" to "libmtmd.so.1.1.1",
        )
        links.forEach { (name, target) ->
            try {
                Os.symlink(target, File(llama, name).absolutePath)
            } catch (_: Exception) {
            }
        }
        // Go through the system Vulkan driver, the only GPU driver an app may use.
        try {
            Os.symlink("/system/lib64/libvulkan.so", File(vklib, "libvulkan.so.1").absolutePath)
        } catch (_: Exception) {
        }
    }

    private fun copyAsset(path: String, target: File) {        if (target.exists() && target.length() > 0) return
        target.parentFile?.mkdirs()
        context.assets.open(path).use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
    }
}
