package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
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
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.view.Display
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import kotlin.math.abs

data class Battery(
    val level: Int, val tempC: Float, val voltageMv: Int, val currentMa: Int?, val charging: Boolean, val full: Boolean,
    val plug: String, val health: String, val technology: String, val cycles: Int?, val chargeUah: Long?, val timeToFullMs: Long?,
) {
    val watts: Float? get() = currentMa?.let { abs(it) / 1000f * voltageMv / 1000f }
    /** Estimate: current charge divided by percentage. Not a factory measurement. */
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
        // Manufacturers report microampere or milliampere, and the sign differs per brand.
        val ma = if (rawCurrent == Int.MIN_VALUE || rawCurrent == 0) null
            else (if (abs(rawCurrent) > 20000) rawCurrent / 1000 else rawCurrent).let { if (charging) abs(it) else -abs(it) }
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return Battery(
            level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale,
            tempC = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f,
            voltageMv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0),
            currentMa = ma, charging = charging, full = status == BatteryManager.BATTERY_STATUS_FULL,
            plug = when (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
                BatteryManager.BATTERY_PLUGGED_AC -> tr(S.mains_charger)
                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> tr(S.wireless)
                BatteryManager.BATTERY_PLUGGED_DOCK -> tr(S.dock)
                else -> tr(S.not_connected)
            },
            health = when (i.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> tr(S.good)
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> tr(S.overheated)
                BatteryManager.BATTERY_HEALTH_DEAD -> tr(S.dead)
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> tr(S.over_voltage)
                BatteryManager.BATTERY_HEALTH_COLD -> tr(S.too_cold)
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> tr(S.failure)
                else -> tr(S.not_available)
            },
            technology = i.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY).orEmpty().ifEmpty { tr(S.unknown) },
            cycles = if (Build.VERSION.SDK_INT >= 34) i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1).takeIf { it > 0 } else null,
            chargeUah = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).takeIf { it > 100_000 },
            timeToFullMs = if (Build.VERSION.SDK_INT >= 28 && charging) bm.computeChargeTimeRemaining().takeIf { it > 0 } else null,
        )
    }

    private fun mhz(core: Int, file: String): Int =
        runCatching { File("/sys/devices/system/cpu/cpu$core/cpufreq/$file").readText().trim().toInt() / 1000 }.getOrDefault(0)

    private var lastStat: LongArray? = null

    /** Real CPU load has only been readable with shell privileges since Android 8. */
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

    fun ramFree(): Long = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.availMem
    fun ramUsedPct(): Int = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        .let { if (it.totalMem == 0L) 0 else ((it.totalMem - it.availMem) * 100 / it.totalMem).toInt() }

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
                caps == null -> tr(S.no_connection)
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> tr(S.mobile)
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> tr(S.ethernet)
                else -> tr(S.connected)
            },
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
            SystemClock.elapsedRealtime(),
            if (Build.VERSION.SDK_INT >= 29) c.getSystemService(PowerManager::class.java).currentThermalStatus else null,
        )
    }

    /** Event-driven: Android reports every change of the display mode. */
    fun refreshRate(): Flow<Float> = callbackFlow {
        val dm = c.getSystemService(DisplayManager::class.java)
        fun now() { trySend(dm.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 0f) }
        val l = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) = Unit
            override fun onDisplayRemoved(id: Int) = Unit
            override fun onDisplayChanged(id: Int) = now()
        }
        dm.registerDisplayListener(l, Handler(Looper.getMainLooper())); now()
        awaitClose { dm.unregisterDisplayListener(l) }
    }

    /** Live for the first minute; a screen that is just left open is refreshed every 6 seconds. */
    fun live(everyMs: Long = 2000): Flow<Snapshot> = flow { var n = 0; while (true) { emit(snapshot()); delay(if (n++ * everyMs < 60_000) everyMs else maxOf(everyMs, 6000)) } }.flowOn(Dispatchers.IO)

    fun thermalLabel(s: Int?) = when (s) {
        null -> tr(S.not_available)
        0 -> tr(S.normal)
        1 -> tr(S.slightly_warm)
        2 -> tr(S.warm_light_throttling)
        3 -> tr(S.hot_performance_limited)
        4 -> tr(S.very_hot)
        else -> tr(S.critical)
    }

    val soc: String get() = (if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE).trim()

    data class Gpu(val vendor: String, val renderer: String, val gles: String, val vulkan: String?)

    /** Reads GPU data through a temporary, invisible OpenGL context. */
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
        // The display is shared with the UI renderer, so eglTerminate must not be called here.
        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(dpy, surf)
        EGL14.eglDestroyContext(dpy, ctx)
        g
    }.getOrNull()
}
