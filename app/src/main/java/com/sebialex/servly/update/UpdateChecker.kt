package com.sebialex.servly.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class Release(
    val tag: String,
    val name: String,
    val versionCode: Int?,
    val apkUrl: String?,
)

object UpdateChecker {
    const val REPO = "sebialex1/servly"
    private const val API = "https://api.github.com"
    private val CODE = Regex("(?im)^\\s*versionCode:\\s*(\\d+)\\s*$")

    fun installedVersionCode(context: Context): Int {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (android.os.Build.VERSION.SDK_INT >= 28) {
            info.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            info.versionCode
        }
    }

    fun installedVersionName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"

    fun fetchReleases(): List<Release> {
        val conn = URL("$API/repos/$REPO/releases?per_page=20").openConnection() as HttpURLConnection
        conn.connectTimeout = 8_000
        conn.readTimeout = 8_000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val array = JSONArray(body)
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            val code = CODE.find(o.optString("body"))?.groupValues?.get(1)?.toIntOrNull()
            val apk = o.optJSONArray("assets")?.let { assets ->
                (0 until assets.length()).map { assets.getJSONObject(it) }
                    .firstOrNull { it.optString("name").endsWith(".apk") }
                    ?.optString("browser_download_url")
            }
            Release(o.optString("tag_name"), o.optString("name"), code, apk)
        }
    }

    fun latest(releases: List<Release>, installed: Int): Release? =
        releases.filter { it.versionCode != null && it.apkUrl != null && it.versionCode > installed }
            .maxByOrNull { it.versionCode!! }

    fun download(context: Context, release: Release): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, "${release.tag}.apk")
        val conn = URL(release.apkUrl!!).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 10_000
        conn.readTimeout = 60_000
        conn.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
        conn.disconnect()
        return file
    }

    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
