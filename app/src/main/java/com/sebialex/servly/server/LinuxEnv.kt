package com.sebialex.servly.server

import android.content.Context
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * The built-in Linux userland: an Alpine rootfs run through the bundled PRoot.
 *
 * Assets: proot + its loader and libtalloc, and the Alpine minirootfs tarball.
 * Everything is unpacked into filesDir/linux on first use.
 */
class LinuxEnv(private val context: Context, private val log: (String) -> Unit) {

    private val base = File(context.filesDir, "linux")
    private val bin = File(base, "bin")
    private val rootfs = File(base, "rootfs")
    private val tmp = File(base, "tmp")
    private val proot = File(bin, "proot")
    private val loader = File(bin, "loader")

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
            proot.setExecutable(true)
            loader.setExecutable(true)
            if (!File(rootfs, "bin/sh").exists()) {
                log("installing alpine rootfs...")
                extractRootfs()
                File(rootfs, "etc/resolv.conf").apply { parentFile?.mkdirs() }
                    .writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
            }
            ready = true
            log("linux ready")
            true
        } catch (e: Exception) {
            log("linux setup failed: ${e.message}")
            false
        }
    }

    /** proot ... /bin/sh -lc, the command is appended by the caller. */
    fun prefix(): List<String> {
        val binds = mutableListOf("-b", "/dev", "-b", "/proc", "-b", "/sys", "-b", "/apex", "-b", "/system")
        for (system in listOf("/vendor", "/odm", "/linkerconfig", "/product", "/storage/self/primary")) {
            if (File(system).exists()) binds += listOf("-b", "$system:/${system.trimStart('/').replace("storage/self/primary", "sdcard")}")
        }
        binds += listOf("-b", "${bin.absolutePath}:${bin.absolutePath}")
        return listOf(
            proot.absolutePath,
            "-L",
            "--change-id=0:0",
            "--rootfs=${rootfs.absolutePath}",
            "--cwd=/root",
        ) + binds + listOf("/bin/sh", "-lc")
    }

    fun environment(): Map<String, String> = mapOf(
        "PROOT_LOADER" to loader.absolutePath,
        "PROOT_TMP_DIR" to tmp.absolutePath,
        "LD_LIBRARY_PATH" to bin.absolutePath,
        "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
        "HOME" to "/root",
        "TERM" to "dumb",
    )

    private fun extractRootfs() {
        rootfs.mkdirs()
        val tgz = File(base, "alpine.tar.gz")
        context.assets.open("linux/alpine.tar.gz").use { input ->
            tgz.outputStream().use { input.copyTo(it) }
        }
        val tar = File(base, "alpine.tar")
        GZIPInputStream(tgz.inputStream()).use { gz ->
            tar.outputStream().use { gz.copyTo(it) }
        }
        val process = ProcessBuilder("/system/bin/tar", "-xf", tar.absolutePath, "-C", rootfs.absolutePath)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val code = process.waitFor()
        tgz.delete()
        tar.delete()
        if (code != 0) throw IllegalStateException("tar exit $code: ${output.take(300)}")
    }

    private fun copyAsset(path: String, target: File) {
        if (target.exists() && target.length() > 0) return
        target.parentFile?.mkdirs()
        context.assets.open(path).use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
    }
}
