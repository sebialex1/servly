package com.sebialex.servly.server

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.StatFs
import java.io.File

data class ResourceStats(
    val gpuBusy: Int?,
    val gpuClockMhz: Int?,
    val gpuMaxMhz: Int?,
    val gpuModel: String?,
    val ramUsed: Long,
    val ramTotal: Long,
    val storageUsed: Long,
    val storageTotal: Long,
    val battery: Int,
) {
    val gpuFraction: Float? get() = gpuBusy?.let { (it / 100f).coerceIn(0f, 1f) }
    val ramFraction: Float get() = if (ramTotal > 0) ramUsed.toFloat() / ramTotal else 0f
    val storageFraction: Float get() = if (storageTotal > 0) storageUsed.toFloat() / storageTotal else 0f
    val batteryFraction: Float get() = (battery.coerceIn(0, 100)) / 100f
}

object Resources {
    fun read(context: Context): ResourceStats {
        fun sys(path: String): String? = try {
            val file = File(path)
            if (file.canRead()) file.readText().trim() else null
        } catch (e: Exception) {
            null
        }

        val memory = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        val storage = StatFs(context.filesDir.absolutePath)
        val battery = (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

        return ResourceStats(
            gpuBusy = sys("/sys/kernel/gpu/gpu_busy")?.toIntOrNull(),
            gpuClockMhz = sys("/sys/kernel/gpu/gpu_clock")?.toLongOrNull()?.let { (it / 1000).toInt() },
            gpuMaxMhz = sys("/sys/kernel/gpu/gpu_max_clock")?.toLongOrNull()?.let { (it / 1000).toInt() },
            gpuModel = sys("/sys/kernel/gpu/gpu_model"),
            ramUsed = memory.totalMem - memory.availMem,
            ramTotal = memory.totalMem,
            storageUsed = storage.totalBytes - storage.availableBytes,
            storageTotal = storage.totalBytes,
            battery = battery,
        )
    }

    fun gb(bytes: Long): String = "%.1f GB".format(bytes / 1_073_741_824f)
}
