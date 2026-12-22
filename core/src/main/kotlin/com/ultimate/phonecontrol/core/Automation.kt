package com.ultimate.phonecontrol.core

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import org.json.JSONObject
import java.time.LocalTime
import java.util.concurrent.TimeUnit

enum class RuleType(val title: String, val desc: String, val unit: String, val options: List<Int>, val default: Int, val preset: String = "") {
    LOW_BATTERY("Low battery preset", "Applies a preset once the battery drops below this level and restores when charging.", "%", listOf(10, 15, 20, 30, 40, 50), 20, "saver"),
    HOT_PRESET("High temperature preset", "Applies a preset once the battery gets this warm and restores after cooling down.", " °C", listOf(38, 40, 42, 45), 42, if (RedMagic.detected) "rm_cool" else "saver"),
    NIGHT("Scheduled night mode", "Applies a preset between the chosen times and restores afterwards.", "", emptyList(), 0, "night"),
    CHARGE_LIMIT("Charging reminder", "Alert once the battery reaches this level while charging.", "%", listOf(70, 80, 85, 90, 100), 80),
    BATTERY_HOT("Battery too warm", "Alert above this temperature.", " °C", listOf(38, 40, 42, 45), 42),
    STORAGE_LOW("Storage warning", "Alert when less than this percentage is free.", "%", listOf(5, 10, 15, 20), 10),
    CLEANUP("Scheduled cleanup", "Deletes temporary files, cache folders and empty folders. Never personal files.", " days", listOf(1, 3, 7, 14, 30), 7),
    REMINDER("Optimization reminder", "Reminds you to optimize.", " days", listOf(1, 3, 7, 14, 30), 7),
    PERFORMANCE("Performance alert", "Alert when Android reports low memory or overheating.", "", emptyList(), 0),
}

/** Android runs periodic work every 15 minutes at the earliest; while charging we check more often. */
class AutomationWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        Automation.tick()
        return Result.success()
    }
}

object Automation {
    private const val DAY = 86_400_000L

    fun schedule(c: Context) {
        WorkManager.getInstance(c).enqueueUniquePeriodicWork("automation", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<AutomationWorker>(15, TimeUnit.MINUTES).build())
    }

    internal fun inWindow(now: Int, start: Int, end: Int) =
        if (start == end) false else if (start < end) now in start until end else now >= start || now < end

    suspend fun tick() {
        val now = System.currentTimeMillis()
        val dao = Core.db.dao()
        val s = DeviceInfo.snapshot(false)
        val b = s.battery
        dao.add(BatterySample(now, b.level, b.tempC, b.currentMa ?: 0, b.charging))
        dao.trimSamples(now - 30 * DAY)
        val rules = dao.rules().first().filter { it.enabled }.associateBy { r -> RuleType.entries.find { it.name == r.type } }
        val st = runCatching { JSONObject(Core.prefs.get(Prefs.RULE_STATE)) }.getOrElse { JSONObject() }

        /** Reports once per transition, not again every 15 minutes. */
        fun edge(key: String, active: Boolean): Boolean {
            val was = st.optBoolean(key)
            st.put(key, active)
            return active && !was
        }
        fun due(key: String, days: Int): Boolean {
            if (!st.has(key)) { st.put(key, now); return false }
            if (now - st.getLong(key) < days * DAY) return false
            st.put(key, now)
            return true
        }

        rules[RuleType.CHARGE_LIMIT]?.let { r ->
            if (edge("charge", b.charging && b.level >= r.threshold)) Notify.show(10, "Battery at ${b.level}%", "You can unplug the charger.", "battery")
        }
        rules[RuleType.BATTERY_HOT]?.let { r ->
            if (edge("hot", b.tempC >= r.threshold)) Notify.show(11, "Battery is ${b.tempC} °C", "Unplug the charger or let the device cool down.", "battery")
        }
        rules[RuleType.STORAGE_LOW]?.let { r ->
            if (edge("storage", 100 - s.diskUsedPct <= r.threshold)) Notify.show(12, "Storage almost full", "${s.diskFree.asBytes()} left. Tap to clean up.", "cleaner")
        }
        rules[RuleType.PERFORMANCE]?.let {
            if (edge("perf", s.lowRam || (s.thermal ?: 0) >= 3))
                Notify.show(13, "Performance limited", if (s.lowRam) "Android reports low memory." else DeviceInfo.thermalLabel(s.thermal), "performance")
        }
        rules[RuleType.REMINDER]?.let { r -> if (due("remind", r.threshold)) Notify.show(14, "Time for a checkup", "Tap to analyze your phone.", "home") }
        rules[RuleType.CLEANUP]?.let { r ->
            if (due("clean", r.threshold)) {
                if (Access.ALL_FILES.granted()) {
                    val cl = Cleaner()
                    val res = cl.delete(cl.scan(Core.prefs.get(Prefs.LARGE_MB)).safeItems)
                    Notify.show(15, "Cleanup finished", "${res.deleted} items deleted, ${res.bytes.asBytes()} freed.", "cleaner")
                } else Notify.show(15, "Cleanup not possible", "Grant file access.", "cleaner")
            }
        }

        // Presets: at most one automation is the owner, so restoring is always correct.
        val minute = LocalTime.now().let { it.hour * 60 + it.minute }
        val low = rules[RuleType.LOW_BATTERY]
        val night = rules[RuleType.NIGHT]
        val owner = st.optString("owner")
        val hot = rules[RuleType.HOT_PRESET]
        // A margin of three degrees prevents flapping around the threshold.
        val hotOn = hot != null && b.tempC >= hot.threshold - (if (owner == "hot") 3 else 0)
        val lowOn = low != null && !b.charging && b.level <= low.threshold + (if (owner == "low") 3 else 0)
        val nightOn = night != null && inWindow(minute, night.startMin, night.endMin)
        val want = if (hotOn) "hot" else if (lowOn) "low" else if (nightOn) "night" else ""
        if (want != owner) {
            // Only restore if the user has not chosen another preset in the meantime.
            if (owner.isNotEmpty() && Core.prefs.get(Prefs.ACTIVE_PRESET) == st.optString("ownerPreset")) PresetEngine.restore()
            val rule = if (want == "hot") hot else if (want == "low") low else if (want == "night") night else null
            rule?.let { r ->
                PresetEngine.find(r.presetId)?.let { p ->
                    val res = PresetEngine.apply(p)
                    val done = res.count { it.status == Status.DONE || it.status == Status.ALREADY }
                    Notify.show(16, "${p.name} active", "$done of ${res.size} settings applied.", "presets")
                    st.put("ownerPreset", p.id)
                }
            }
            st.put("owner", want)
        }
        Core.prefs.set(Prefs.RULE_STATE, st.toString())

        if (b.charging && b.level < 100 && (RuleType.CHARGE_LIMIT in rules || RuleType.BATTERY_HOT in rules))
            WorkManager.getInstance(Core.app).enqueueUniqueWork("charging", ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<AutomationWorker>().setInitialDelay(4, TimeUnit.MINUTES).build())
    }

    /** Optimization from the widget or quick tile, with only the pre-approved actions. */
    suspend fun optimizeInBackground() {
        if (!Core.prefs.get(Prefs.CONSENT)) {
            Notify.show(17, "Permission needed first", "Open the app and choose which actions may run automatically.", "home")
            return
        }
        val r = (Optimizer.run().last() as OptEvent.Done).report
        Notify.show(17, "Optimization finished", "${r.actions.count { it.status == Status.DONE }} actions completed. Score ${r.scoreAfter}.", "reports")
    }
}

class OptimizeWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result { Automation.optimizeInBackground(); return Result.success() }
    companion object {
        fun enqueue(c: Context) = WorkManager.getInstance(c).enqueueUniqueWork("optimize", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<OptimizeWorker>().build())
    }
}
