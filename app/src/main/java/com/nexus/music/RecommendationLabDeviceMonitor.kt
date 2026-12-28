package com.nexus.music

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import java.util.Locale

/** Read-only live diagnostics. Android process/system counters; nothing is uploaded or persisted. */
internal class RecommendationLabDeviceMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val startedAt = SystemClock.elapsedRealtime()
    private val startedCpuMs = Process.getElapsedCpuTime()
    private val startedRx = TrafficStats.getUidRxBytes(Process.myUid())
    private val startedTx = TrafficStats.getUidTxBytes(Process.myUid())
    private val initialBattery = batterySnapshot()
    private var previousCpuMs = startedCpuMs
    private var previousElapsedMs = startedAt

    @Synchronized
    fun snapshotText(): String {
        val now = SystemClock.elapsedRealtime()
        val cpuNow = Process.getElapsedCpuTime()
        val wallDelta = (now - previousElapsedMs).coerceAtLeast(1L)
        val cpuPercent = if (wallDelta >= 1_000L) {
            (cpuNow - previousCpuMs).coerceAtLeast(0L).toDouble() / wallDelta * 100.0
        } else null
        previousElapsedMs = now
        previousCpuMs = cpuNow
        val memory = Debug.MemoryInfo()
        Debug.getMemoryInfo(memory)
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val systemMemory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(systemMemory)
        val runtime = Runtime.getRuntime()
        val battery = batterySnapshot()
        val rx = TrafficStats.getUidRxBytes(Process.myUid())
        val tx = TrafficStats.getUidTxBytes(Process.myUid())
        val batteryChange = if (initialBattery.level >= 0 && battery.level >= 0) {
            val delta = initialBattery.level - battery.level
            if (delta >= 0) "-$delta" else "+${-delta}"
        } else "unavailable"
        return buildString {
            appendLine("LIVE DEVICE / APP COST · refreshes every 5 seconds")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT} · ABI ${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}")
            appendLine("CPU cores: ${runtime.availableProcessors()} · app CPU: ${cpuPercent?.let { "${fmt(it)}% of one core (interval)" } ?: "warming up"}")
            appendLine("App memory PSS: ${memory.totalPss / 1024} MB (native ${memory.nativePss / 1024}, Java ${memory.dalvikPss / 1024}, other ${memory.otherPss / 1024} MB)")
            appendLine("App heap: ${(runtime.totalMemory() - runtime.freeMemory()) / MIB} MB used / ${runtime.maxMemory() / MIB} MB max")
            appendLine("System RAM: ${systemMemory.availMem / MIB} MB available / ${systemMemory.totalMem / MIB} MB total")
            appendLine("App threads: ${threadCount()}")
            appendLine("App network since opened: RX ${byteDelta(startedRx, rx)} · TX ${byteDelta(startedTx, tx)}")
            appendLine("Battery: ${battery.level.takeIf { it >= 0 }?.let { "$it%" } ?: "unavailable"} · level change since opened: $batteryChange percentage point(s)")
            appendLine("Battery current: ${battery.currentMa?.let { "${fmt(it)} mA" } ?: "unavailable"} (instantaneous; sign/device dependent)")
            appendLine("Battery voltage: ${battery.voltageMv?.let { "$it mV" } ?: "unavailable"} · temperature: ${battery.temperatureC?.let { "${fmt(it)} °C" } ?: "unavailable"}")
            appendLine("Thermal status: ${thermalStatus()}")
            appendLine("Observed for: ${(now - startedAt) / 1000L}s")
            appendLine()
            appendLine("INTERPRETATION / LIMITS")
            appendLine("• CPU is this app process only; multi-core values can exceed 100%.")
            appendLine("• PSS is app memory including proportionally shared pages; heap is a separate runtime view.")
            appendLine("• Network is total app UID traffic, not music-only traffic.")
            appendLine("• Battery percentage is coarse and rounded. Instant current is not app-only power draw.")
            appendLine("• Compare the same phone before/after a fixed test with similar brightness, volume, signal and screen state.")
            appendLine("• Diagnostics stay on this phone; nothing is transmitted.")
        }
    }

    private data class BatterySnapshot(val level: Int, val currentMa: Double?, val voltageMv: Int?, val temperatureC: Double?)

    private fun batterySnapshot(): BatterySnapshot {
        val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val rawLevel = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        val level = if (rawLevel >= 0) (rawLevel * 100 / scale).coerceIn(0, 100) else -1
        val voltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }
        val rawTemp = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val temperature = rawTemp.takeIf { it != Int.MIN_VALUE }?.div(10.0)
        val manager = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val rawCurrent = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: Int.MIN_VALUE
        val current = rawCurrent.takeIf { it != Int.MIN_VALUE }?.div(1000.0)
        return BatterySnapshot(level, current, voltage, temperature)
    }

    private fun threadCount(): String = runCatching {
        java.io.File("/proc/self/status").useLines { lines ->
            lines.firstOrNull { it.startsWith("Threads:") }?.substringAfter(':')?.trim()
        } ?: "unavailable"
    }.getOrDefault("unavailable")

    private fun thermalStatus(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "API unavailable"
        val power = appContext.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager ?: return "unavailable"
        return when (power.currentThermalStatus) {
            android.os.PowerManager.THERMAL_STATUS_NONE -> "none"
            android.os.PowerManager.THERMAL_STATUS_LIGHT -> "light"
            android.os.PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
            android.os.PowerManager.THERMAL_STATUS_SEVERE -> "severe"
            android.os.PowerManager.THERMAL_STATUS_CRITICAL -> "critical"
            android.os.PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency"
            android.os.PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown"
            else -> "unknown"
        }
    }

    private fun byteDelta(start: Long, current: Long): String {
        if (start < 0L || current < start) return "unavailable"
        val bytes = current - start
        return when {
            bytes >= MIB -> String.format(Locale.ROOT, "%.2f MB", bytes / MIB.toDouble())
            bytes >= 1024L -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }

    private fun fmt(value: Double) = String.format(Locale.ROOT, "%.1f", value)
    private companion object { const val MIB = 1024L * 1024L }
}
