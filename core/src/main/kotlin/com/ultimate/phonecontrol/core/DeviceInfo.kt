package com.ultimate.phonecontrol.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.view.Display
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import kotlin.math.abs

data class Battery(
    val level: Int, val tempC: Float, val voltageMv: Int, val currentMa: Int?, val charging: Boolean, val full: Boolean,
    val plug: String, val health: String, val technology: String, val cycles: Int?, val chargeUah: Long?, val timeToFullMs: Long?,
) {
    val watts: Float? get() = currentMa?.let { abs(it) / 1000f * voltageMv / 1000f }
    /** Schatting: huidige lading gedeeld door percentage. Geen fabrieksmeting. */
    val estimatedFullMah: Int? get() = if (chargeUah != null && level >= 20) (chargeUah / 1000 * 100 / level).toInt() else null
}

data class Snapshot(
    val battery: Battery, val ramTotal: Long, val ramAvail: Long, val lowRam: Boolean, val diskTotal: Long, val diskFree: Long,
    val coreMhz: List<Int>, val coreMaxMhz: List<Int>, val cpuLoad: Int?, val refreshHz: Float, val network: String, val online: Boolean,
    val wifi: Boolean, val uptimeMs: Long, val thermal: Int?,
) {
    val ramUsedPct get() = if (ramTotal == 0L) 0 else ((ramTotal - ramAvail) * 100 / ramTotal).toInt()
    val diskUsedPct get() = if (diskTotal == 0L) 0 else ((diskTotal - diskFree) * 100 / diskTotal).toInt()
}

object DeviceInfo {
    private val c get() = Core.app

    fun battery(): Battery {
        val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: Intent()
        val bm = c.getSystemService(BatteryManager::class.java)
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val rawCurrent = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        // Fabrikanten leveren microampère of milliampère, en het teken verschilt per merk.
        val ma = if (rawCurrent == Int.MIN_VALUE || rawCurrent == 0) null
            else (if (abs(rawCurrent) > 20000) rawCurrent / 1000 else rawCurrent).let { if (charging) abs(it) else -abs(it) }
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return Battery(
            level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale,
            tempC = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f,
            voltageMv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0),
            currentMa = ma, charging = charging, full = status == BatteryManager.BATTERY_STATUS_FULL,
            plug = when (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
                BatteryManager.BATTERY_PLUGGED_AC -> "Netadapter"
                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Draadloos"
                BatteryManager.BATTERY_PLUGGED_DOCK -> "Dock"
                else -> "Niet aangesloten"
            },
            health = when (i.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Goed"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Oververhit"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Defect"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Te hoge spanning"
                BatteryManager.BATTERY_HEALTH_COLD -> "Te koud"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Storing"
                else -> "Niet beschikbaar"
            },
            technology = i.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY).orEmpty().ifEmpty { "Onbekend" },
            cycles = if (Build.VERSION.SDK_INT >= 34) i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1).takeIf { it > 0 } else null,
            chargeUah = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).takeIf { it > 100_000 },
            timeToFullMs = if (Build.VERSION.SDK_INT >= 28 && charging) bm.computeChargeTimeRemaining().takeIf { it > 0 } else null,
        )
    }

    private fun mhz(core: Int, file: String): Int =
        runCatching { File("/sys/devices/system/cpu/cpu$core/cpufreq/$file").readText().trim().toInt() / 1000 }.getOrDefault(0)

    private var lastStat: LongArray? = null

    /** Echte CPU-belasting is sinds Android 8 alleen met shell-rechten te lezen. */
    private suspend fun cpuLoad(): Int? {
        if (!Shell.ready) return null
        val r = Shell.exec("head", "-n", "1", "/proc/stat")
        val v = r.out.split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        if (!r.ok || v.size < 5) return null
        val now = longArrayOf(v.take(8).sum(), v[3] + v[4])
        val prev = lastStat
        lastStat = now
        return prev?.let { loadPercent(it[0], it[1], now[0], now[1]) }
    }

    internal fun loadPercent(total0: Long, idle0: Long, total1: Long, idle1: Long): Int? {
        val dt = total1 - total0
        return if (dt <= 0) null else (100 - (idle1 - idle0) * 100 / dt).toInt().coerceIn(0, 100)
    }

    suspend fun snapshot(withLoad: Boolean = true): Snapshot {
        val mi = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val fs = StatFs(Environment.getDataDirectory().path)
        val cores = Runtime.getRuntime().availableProcessors()
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
        return Snapshot(
            battery(), mi.totalMem, mi.availMem, mi.lowMemory, fs.totalBytes, fs.availableBytes,
            List(cores) { mhz(it, "scaling_cur_freq") }, List(cores) { mhz(it, "cpuinfo_max_freq") },
            if (withLoad) cpuLoad() else null,
            c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 0f,
            when {
                caps == null -> "Geen verbinding"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobiel"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "Verbonden"
            },
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
            SystemClock.elapsedRealtime(),
            if (Build.VERSION.SDK_INT >= 29) c.getSystemService(PowerManager::class.java).currentThermalStatus else null,
        )
    }

    fun live(everyMs: Long = 2000): Flow<Snapshot> = flow { while (true) { emit(snapshot()); delay(everyMs) } }.flowOn(Dispatchers.IO)

    fun thermalLabel(s: Int?) = when (s) {
        null -> "Niet beschikbaar"
        0 -> "Normaal"
        1 -> "Licht warm"
        2 -> "Warm: lichte beperking"
        3 -> "Heet: prestaties beperkt"
        4 -> "Zeer heet"
        else -> "Kritiek"
    }

    val soc: String get() = (if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE).trim()

    data class Gpu(val vendor: String, val renderer: String, val gles: String, val vulkan: String?)

    /** Leest GPU-gegevens via een tijdelijke, onzichtbare OpenGL-context. */
    fun gpu(): Gpu? = runCatching {
        val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        EGL14.eglInitialize(dpy, IntArray(1), 0, IntArray(1), 0)
        val cfg = arrayOfNulls<EGLConfig>(1)
        EGL14.eglChooseConfig(dpy, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE,
            EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE), 0, cfg, 0, 1, IntArray(1), 0)
        val ctx = EGL14.eglCreateContext(dpy, cfg[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        val surf = EGL14.eglCreatePbufferSurface(dpy, cfg[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(dpy, surf, surf, ctx)
        val vk = c.packageManager.systemAvailableFeatures.find { it.name == "android.hardware.vulkan.version" }?.version
        val g = Gpu(GLES20.glGetString(GLES20.GL_VENDOR), GLES20.glGetString(GLES20.GL_RENDERER), GLES20.glGetString(GLES20.GL_VERSION),
            vk?.let { "${it shr 22}.${(it shr 12) and 0x3ff}" })
        // De weergave wordt gedeeld met de UI-renderer, dus eglTerminate mag hier niet.
        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(dpy, surf)
        EGL14.eglDestroyContext(dpy, ctx)
        g
    }.getOrNull()
}
