package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import android.net.ConnectivityManager
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.roundToInt

data class FrameStats(val fps: Int, val avgMs: Float, val p99Ms: Float, val low1Fps: Int, val jankPct: Int)

/** Frame times of other apps, through the display compositor. Requires Shizuku or root. */
object Frames {
    /** Column 2 of each line is the moment a frame really reached the screen, in nanoseconds. */
    internal fun parse(out: String, newerThan: Long = 0): List<Long> = out.lineSequence().drop(1)
        .mapNotNull { it.trim().split(Regex("\\s+")).takeIf { p -> p.size == 3 }?.get(1)?.toLongOrNull() }
        .filter { it > newerThan && it != Long.MAX_VALUE }.toList()

    fun stats(present: List<Long>): FrameStats? {
        // Pauses longer than half a second are loading screens, not stutters.
        val d = present.sorted().zipWithNext { a, b -> (b - a) / 1e6f }.filter { it in 1f..500f }
        if (d.size < 10) return null
        val s = d.sorted()
        val p99 = s[((s.size - 1) * .99f).roundToInt()]
        val median = s[s.size / 2]
        val worst = s.takeLast((s.size / 100).coerceAtLeast(1)).average()
        return FrameStats((1000 / d.average()).roundToInt(), d.average().toFloat(), p99, (1000 / worst).roundToInt(), d.count { it > median * 1.8f } * 100 / d.size)
    }

    internal fun pickLayer(list: String, pkg: String): String? {
        val l = list.lineSequence().map { it.trim() }.filter { pkg in it }
            .map { it.removePrefix("RequestedLayerState{").substringBefore(" parentId=").trimEnd('}') }.toList()
        return l.find { it.startsWith("SurfaceView") && "BLAST" in it } ?: l.find { it.startsWith("SurfaceView") && tr(S.background) !in it } ?: l.lastOrNull { "/" in it }
    }

    private var layer: String? = null
    private var layerPkg = ""

    suspend fun sample(pkg: String): List<Long> {
        if (!Shell.ready) return emptyList()
        if (layer == null || layerPkg != pkg) { layerPkg = pkg; layer = pickLayer(Shell.exec("dumpsys", "SurfaceFlinger", "--list").out, pkg) }
        val f = parse(Shell.exec("dumpsys", "SurfaceFlinger", "--latency", layer ?: return emptyList()).out)
        if (f.isEmpty()) layer = null // the layer may have been replaced: search again next time
        return f
    }
}

data class NetStats(val avgMs: Float, val jitterMs: Float, val lossPct: Int, val samples: Int)

object NetProbe {
    /** Duration of a TCP connection to a public DNS server; approximates network latency. */
    fun rtt(host: String = "1.1.1.1", port: Int = 443): Float? = runCatching {
        Socket().use { s -> val t = System.nanoTime(); s.connect(InetSocketAddress(host, port), 1500); (System.nanoTime() - t) / 1e6f }
    }.getOrNull()

    fun stats(v: List<Float?>): NetStats? {
        val ok = v.filterNotNull()
        if (ok.isEmpty()) return null
        val jitter = if (ok.size < 2) 0f else ok.zipWithNext { a, b -> kotlin.math.abs(a - b) }.average().toFloat()
        return NetStats(ok.average().toFloat(), jitter, (v.size - ok.size) * 100 / v.size, v.size)
    }

    fun dnsServers(): List<String> {
        val cm = Core.app.getSystemService(ConnectivityManager::class.java)
        return cm.getLinkProperties(cm.activeNetwork)?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty()
    }
}
