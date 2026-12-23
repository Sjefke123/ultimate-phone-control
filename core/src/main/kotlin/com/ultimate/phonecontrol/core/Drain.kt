package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Measured battery use while one profile was active and the charger was not connected. */
data class ProfileDrain(val preset: String, val hours: Float, val pctPerHour: Float, val mA: Int?)

data class AppDrain(val pkg: String, val label: String, val mAh: Float, val wakeups: Int, val limited: Boolean, val locked: Boolean)

/** Median current over a period, with the spread of the middle half of all samples. */
data class DrainRun(val mA: Float, val spread: Float, val samples: Int)

object Drain {
    private const val MAX_GAP = 4 * 3_600_000L

    private inline fun discharge(h: List<BatterySample>, each: (BatterySample, BatterySample) -> Unit) =
        h.zipWithNext { x, y -> if (!x.charging && !y.charging && y.level <= x.level && y.time - x.time in 1 until MAX_GAP) each(x, y) }

    fun perHour(h: List<BatterySample>): Float? {
        var pct = 0; var ms = 0L
        discharge(h) { x, y -> pct += x.level - y.level; ms += y.time - x.time }
        return if (ms < 1_800_000) null else pct * 3_600_000f / ms
    }

    /** Only profiles with at least one hour of measurements. */
    fun perProfile(h: List<BatterySample>): List<ProfileDrain> {
        class Sum { var pct = 0; var ms = 0L; var uah = 0L; var uahMs = 0L }
        val sums = linkedMapOf<String, Sum>()
        discharge(h) { x, y ->
            val s = sums.getOrPut(x.profile) { Sum() }
            s.pct += x.level - y.level; s.ms += y.time - x.time
            if (x.chargeUah > 0 && y.chargeUah in 1..x.chargeUah) { s.uah += x.chargeUah - y.chargeUah; s.uahMs += y.time - x.time }
        }
        return sums.filter { it.value.ms >= 3_600_000 }.map { (p, s) ->
            ProfileDrain(p, s.ms / 3_600_000f, s.pct * 3_600_000f / s.ms, if (s.uahMs < 3_600_000 || s.uah == 0L) null else (s.uah / 1000f * 3_600_000 / s.uahMs).toInt())
        }.sortedBy { it.pctPerHour }
    }

    /** Android's own prediction, learned from recent use. */
    fun timeLeftMs(): Long? = if (Build.VERSION.SDK_INT < 31) null else
        runCatching { Core.app.getSystemService(PowerManager::class.java).batteryDischargePrediction?.toMillis() }.getOrNull()?.takeIf { it > 0 }

    /** Samples the real battery current. Null while charging or if the device does not report current. */
    suspend fun measure(seconds: Int, onStep: (Float) -> Unit = {}): DrainRun? = withContext(Dispatchers.Default) {
        val v = ArrayList<Float>()
        val n = seconds * 2
        repeat(n) { i ->
            val b = DeviceInfo.battery()
            if (b.charging) return@withContext null
            b.currentMa?.let { v += abs(it).toFloat() }
            onStep((i + 1f) / n)
            delay(500)
        }
        stats(v)
    }

    internal fun stats(v: List<Float>): DrainRun? {
        if (v.size < 10) return null
        val s = v.sorted()
        return DrainRun(s[s.size / 2], s[s.size * 3 / 4] - s[s.size / 4], s.size)
    }

    /** Saved share in percent; null if the difference is smaller than the noise. */
    fun saved(before: DrainRun, after: DrainRun): Int? {
        val d = before.mA - after.mA
        return if (before.mA <= 0 || abs(d) < maxOf(before.mA * .05f, (before.spread + after.spread) / 2)) null else (d * 100 / before.mA).toInt()
    }

    // --- Which apps use the battery. Needs Shizuku or root, because Android hides this from regular apps. ---

    private val power = Regex("""^\s*UID (?:u(\d+)a(\d+)|(\d+)): ([\d.]+)""", RegexOption.IGNORE_CASE)
    private val alarm = Regex("""^\s+(?:u\d+a\d+|\d+):(\S+) \S+ running, (\d+) wakeups""")

    /** App id to estimated mAh since the last full charge. */
    internal fun parsePower(out: String): Map<Int, Float> = out.lineSequence().dropWhile { "Estimated power use" !in it }.drop(1).takeWhile { it.isNotBlank() }
        .mapNotNull { power.find(it)?.groupValues }.map { g -> (if (g[2].isNotEmpty()) g[1].toInt() * 100_000 + 10_000 + g[2].toInt() else g[3].toInt()) to g[4].toFloat() }
        .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }

    /** Package to the number of times it woke the phone from sleep since the last restart. */
    internal fun parseWakeups(out: String): Map<String, Int> = out.lineSequence().mapNotNull { alarm.find(it)?.groupValues }.groupBy({ it[1] }, { it[2].toInt() }).mapValues { it.value.sum() }

    suspend fun apps(): List<AppDrain> = withContext(Dispatchers.IO) {
        val pm = Core.app.packageManager
        val use = parsePower(Shell.exec("sh", "-c", if (Build.VERSION.SDK_INT >= 31) "dumpsys batterystats --usage" else "dumpsys batterystats --charged | grep -A 120 'Estimated power use'").out)
        val wake = parseWakeups(Shell.exec("sh", "-c", "dumpsys alarm | grep ' wakeups'").out)
        val limited = Core.prefs.get(Prefs.LIMITED).map { it.substringBefore(':') }.toSet()
        AppsRepo.load().filter { !it.system || it.launchable }.mapNotNull { a ->
            val uid = runCatching { pm.getPackageUid(a.pkg, 0) }.getOrNull() ?: return@mapNotNull null
            // Below 10000 an id belongs to Android itself, also if apps such as Settings share it.
            if (uid % 100_000 < 10_000) null else AppDrain(a.pkg, a.label, use[uid] ?: 0f, wake[a.pkg] ?: 0, a.pkg in limited, a.protectedApp)
        }.plus(AppDrain("android", tr(S.android_system), use.filterKeys { it < 10_000 }.values.sum(), wake["android"] ?: 0, limited = false, locked = true)).filter { it.mAh >= .1f || it.wakeups > 0 || it.limited }.sortedWith(compareByDescending<AppDrain> { it.mAh }.thenByDescending { it.wakeups })
    }

    /** The same restriction as "Restricted" under App info > Battery. The old standby bucket is kept, so this can be undone. */
    suspend fun limit(pkg: String, label: String, on: Boolean): Outcome {
        val title = if (on) tr(S.restrict_in_the_background, label) else tr(S.allow_in_the_background, label)
        if (!Shell.ready) return Outcome(title, Status.NEEDS_ACCESS, tr(S.requires, Access.SHELL.title), Access.SHELL)
        val app = AppsRepo.load(setOf(pkg)).firstOrNull() ?: return Outcome(title, Status.FAILED, tr(S.app_not_found))
        if (on && app.protectedApp) return Outcome(title, Status.UNSUPPORTED, tr(S.essential_system_app_protected))
        val list = Core.prefs.get(Prefs.LIMITED)
        val was = list.find { it.substringBefore(':') == pkg }
        if (on && was != null) return Outcome(title, Status.ALREADY)
        val bucket = if (on) Shell.exec("am", "get-standby-bucket", pkg).out.trim().toIntOrNull() ?: 10 else was?.substringAfter(':')?.toIntOrNull() ?: 10
        val r = Shell.exec("cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", if (on) "ignore" else "allow")
        if (r.ok && Build.VERSION.SDK_INT >= 28) Shell.exec("am", "set-standby-bucket", pkg, if (on) (if (Build.VERSION.SDK_INT >= 30) "restricted" else "rare") else bucketName(bucket))
        val now = Shell.exec("cmd", "appops", "get", pkg, "RUN_ANY_IN_BACKGROUND").out
        val ok = r.ok && ("ignore" in now) == on
        if (ok) Core.prefs.set(Prefs.LIMITED, if (on) list + "$pkg:$bucket" else list.filterNot { it.substringBefore(':') == pkg }.toSet())
        val o = if (ok) Outcome(title, Status.DONE) else Outcome(title, Status.FAILED, r.out.lineSequence().firstOrNull().orEmpty().take(160).ifEmpty { tr(S.android_kept_the_old_setting) })
        Core.db.dao().add(Tx(time = System.currentTimeMillis(), source = tr(S.battery_use_per_app), knob = title, oldValue = null, newValue = if (on) 0 else 1, status = o.status.name, detail = o.detail, access = Access.SHELL.title))
        return o
    }

    internal fun bucketName(b: Int) = when { b <= 10 -> "active"; b <= 20 -> "working_set"; b <= 30 -> "frequent"; else -> "rare" }
}
