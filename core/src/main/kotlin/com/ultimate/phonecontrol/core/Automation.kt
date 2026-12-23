package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.LocalTime
import java.util.concurrent.TimeUnit

enum class RuleType(@param:androidx.annotation.StringRes val titleId: Int, @param:androidx.annotation.StringRes val descId: Int, @param:androidx.annotation.StringRes val unitId: Int, val options: List<Int>, val default: Int, val preset: String = "") {
    LOW_BATTERY(S.low_battery_preset, S.applies_a_preset_once_the_battery, S.fmt, listOf(10, 15, 20, 30, 40, 50), 20, "saver"),
    HOT_PRESET(S.high_temperature_preset, S.applies_a_preset_once_the_battery_2, S.c, listOf(38, 40, 42, 45), 42, if (RedMagic.detected) "rm_cool" else "saver"),
    NIGHT(S.scheduled_night_mode, S.applies_a_preset_between_the_chosen, 0, emptyList(), 0, "night"),
    CHARGE_LIMIT(S.charging_reminder, S.alert_once_the_battery_reaches_this, S.fmt, listOf(70, 80, 85, 90, 100), 80),
    BATTERY_HOT(S.battery_too_warm, S.alert_above_this_temperature, S.c, listOf(38, 40, 42, 45), 42),
    STORAGE_LOW(S.storage_warning, S.alert_when_less_than_this_percentage, S.fmt, listOf(5, 10, 15, 20), 10),
    CLEANUP(S.scheduled_cleanup, S.deletes_temporary_files_cache_folders_and, S.days, listOf(1, 3, 7, 14, 30), 7),
    REMINDER(S.optimization_reminder, S.reminds_you_to_optimize, S.days, listOf(1, 3, 7, 14, 30), 7),
    PERFORMANCE(S.performance_alert, S.alert_when_android_reports_low_memory, 0, emptyList(), 0),;
    val title get() = tr(titleId)
    val desc get() = tr(descId)
    val unit get() = tr(unitId)
}

class AutomationWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        runCatching { Automation.tick() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; Errors.log(tr(S.automation), it) }
        Automation.plan(applicationContext, if (Automation.CHARGE in tags) Automation.CHARGE else Automation.NEXT)
        return Result.success()
    }
}

object Automation {
    private const val DAY = 86_400_000L
    internal const val NEXT = "auto_next"
    internal const val CHARGE = "auto_charge"
    private val lock = Mutex()

    private suspend fun rules() = Core.db.dao().rules().first().filter { it.enabled }.associateBy { r -> RuleType.entries.find { it.name == r.type } }

    /** Set by the app if a home screen widget is in use. */
    @Volatile var widgetInUse: () -> Boolean = { false }
    @Volatile var refreshWidget: suspend () -> Unit = {}

    /**
     * Minutes until the next check can matter, or null if nothing needs checking.
     * The phone stays asleep longer the further away an event is: a full battery needs no check every 15 minutes.
     */
    internal fun nextCheck(rules: Set<RuleType>, level: Int, tempC: Float, charging: Boolean, minute: Int, owner: String, history: Boolean,
        lowAt: Int = 20, hotAt: Int = 42, night: Pair<Int, Int>? = null, dueMin: Int? = null): Int? = listOfNotNull(
        // 40% per hour is a very heavy load, so the threshold cannot be reached sooner.
        if (RuleType.LOW_BATTERY !in rules) null else if (charging || owner == "low") 120 else ((level - lowAt) * 60 / 40).coerceIn(15, 180),
        if (RuleType.HOT_PRESET !in rules && RuleType.BATTERY_HOT !in rules) null else if (owner == "hot" || hotAt - tempC <= 5) 15 else 30,
        night?.let { (s, e) -> listOf(s, e).minOf { ((it - minute + 1439) % 1440) + 1 } },
        if (RuleType.PERFORMANCE in rules) 30 else null,
        if (RuleType.STORAGE_LOW in rules) 360 else null,
        dueMin?.coerceAtLeast(15),
        if (history) 60 else null,
    ).minOrNull()

    /** While charging: sooner when the limit is close. Fast chargers add up to about 3% per minute. */
    internal fun chargeCheck(level: Int, limit: Int?, hot: Boolean): Long =
        listOfNotNull(limit?.let { if (level >= it) 30L else ((it - level) / 3L).coerceIn(3, 15) }, if (hot) 10L else null).minOrNull() ?: 30L

    /** Call after a rule changed ([now] = true) or when the app starts. */
    suspend fun schedule(c: Context, now: Boolean = true) {
        val wm = WorkManager.getInstance(c)
        // Version 1.0.0 always ran every 15 minutes.
        wm.cancelUniqueWork("automation"); wm.cancelUniqueWork("charging")
        if (now) runCatching { tick() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; Errors.log(tr(S.automation), it) }
        plan(c, if (now) "" else "start")
    }

    /** Plans exactly one next check, and one that Android itself starts when a charger is connected. */
    internal suspend fun plan(c: Context, from: String) {
        val wm = WorkManager.getInstance(c)
        val r = rules()
        val types = r.keys.filterNotNull().toSet()
        val b = DeviceInfo.battery()
        val st = runCatching { JSONObject(Core.prefs.get(Prefs.RULE_STATE)) }.getOrElse { JSONObject() }
        val owner = st.optString("owner")
        val t = System.currentTimeMillis()
        val due = listOf(RuleType.CLEANUP to "clean", RuleType.REMINDER to "remind").mapNotNull { (type, key) ->
            r[type]?.let { ((st.optLong(key, t) + it.threshold * DAY - t) / 60_000).toInt() } }.minOrNull()
        val min = nextCheck(types, b.level, b.tempC, b.charging, LocalTime.now().let { it.hour * 60 + it.minute }, owner,
            Core.prefs.get(Prefs.HISTORY) || widgetInUse(), r[RuleType.LOW_BATTERY]?.threshold ?: 20,
            listOfNotNull(r[RuleType.HOT_PRESET]?.threshold, r[RuleType.BATTERY_HOT]?.threshold).minOrNull() ?: 42, r[RuleType.NIGHT]?.let { it.startMin to it.endMin }, due)
        if (min == null) { if (from != NEXT) wm.cancelUniqueWork(NEXT) }
        else wm.enqueueUniqueWork(NEXT, when (from) { NEXT -> ExistingWorkPolicy.APPEND_OR_REPLACE; "start" -> ExistingWorkPolicy.KEEP; else -> ExistingWorkPolicy.REPLACE },
            OneTimeWorkRequestBuilder<AutomationWorker>().addTag(NEXT).setInitialDelay(min.toLong(), TimeUnit.MINUTES).build())

        val hot = RuleType.BATTERY_HOT in types || RuleType.HOT_PRESET in types
        if (RuleType.CHARGE_LIMIT in types || hot || RuleType.LOW_BATTERY in types) {
            val wait = if (b.charging) chargeCheck(b.level, r[RuleType.CHARGE_LIMIT]?.threshold, hot) else 0L
            wm.enqueueUniqueWork(CHARGE, when (from) { CHARGE -> ExistingWorkPolicy.APPEND_OR_REPLACE; "" -> ExistingWorkPolicy.REPLACE; else -> ExistingWorkPolicy.KEEP },
                OneTimeWorkRequestBuilder<AutomationWorker>().addTag(CHARGE).setInitialDelay(wait, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiresCharging(true).build()).build())
        } else if (from != CHARGE) wm.cancelUniqueWork(CHARGE)
    }

    /** Stores one measurement, tagged with the profile that is active from now on. */
    suspend fun sample() {
        if (!Core.prefs.get(Prefs.HISTORY)) return
        val b = DeviceInfo.battery()
        Core.db.dao().add(BatterySample(System.currentTimeMillis(), b.level, b.tempC, b.currentMa ?: 0, b.charging, Core.prefs.get(Prefs.ACTIVE_PRESET), b.chargeUah ?: 0))
    }

    internal fun inWindow(now: Int, start: Int, end: Int) =
        if (start == end) false else if (start < end) now in start until end else now >= start || now < end

    suspend fun tick() = lock.withLock {
        val now = System.currentTimeMillis()
        val dao = Core.db.dao()
        val s = DeviceInfo.snapshot(false)
        val b = s.battery
        sample()
        refreshWidget()
        dao.trimSamples(now - 30 * DAY)
        val rules = rules()
        val st = runCatching { JSONObject(Core.prefs.get(Prefs.RULE_STATE)) }.getOrElse { JSONObject() }

        /** Reports once per transition, not again on every check. */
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
            if (edge("charge", b.charging && b.level >= r.threshold)) Notify.show(10, tr(S.battery_at, b.level), tr(S.you_can_unplug_the_charger), "battery")
        }
        rules[RuleType.BATTERY_HOT]?.let { r ->
            if (edge("hot", b.tempC >= r.threshold)) Notify.show(11, tr(S.battery_is_c, b.tempC), tr(S.unplug_the_charger_or_let_the), "battery")
        }
        rules[RuleType.STORAGE_LOW]?.let { r ->
            if (edge("storage", 100 - s.diskUsedPct <= r.threshold)) Notify.show(12, tr(S.storage_almost_full), tr(S.left_tap_to_clean_up, s.diskFree.asBytes()), "cleaner")
        }
        rules[RuleType.PERFORMANCE]?.let {
            if (edge("perf", s.lowRam || (s.thermal ?: 0) >= 3))
                Notify.show(13, tr(S.performance_limited), if (s.lowRam) tr(S.android_reports_low_memory) else DeviceInfo.thermalLabel(s.thermal), "performance")
        }
        rules[RuleType.REMINDER]?.let { r -> if (due("remind", r.threshold)) Notify.show(14, tr(S.time_for_a_checkup), tr(S.tap_to_analyze_your_phone), "home") }
        rules[RuleType.CLEANUP]?.let { r ->
            if (due("clean", r.threshold)) {
                if (Access.ALL_FILES.granted()) {
                    val cl = Cleaner()
                    val res = cl.delete(cl.scan(Core.prefs.get(Prefs.LARGE_MB)).safeItems)
                    res.save(tr(S.scheduled_cleanup))
                    Notify.show(15, tr(S.cleanup_finished), tr(S.items_deleted_freed, res.deleted, res.bytes.asBytes()), "cleaner")
                } else Notify.show(15, tr(S.cleanup_not_possible), tr(S.grant_file_access), "cleaner")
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
        // During a game only heat protection may interfere; the rest waits until the session is over.
        val busy = PresetEngine.layerOwners().any { it.startsWith(PresetEngine.GAME) }
        if (want != owner && (!busy || want == "hot" || owner == "hot")) {
            // If the user has chosen another preset in the meantime, there is nothing left to undo here.
            PresetEngine.pop(LAYER)
            val rule = if (want == "hot") hot else if (want == "low") low else if (want == "night") night else null
            rule?.let { r ->
                PresetEngine.find(r.presetId)?.let { p ->
                    val res = PresetEngine.push(LAYER, p)
                    val done = res.count { it.status == Status.DONE || it.status == Status.ALREADY }
                    Notify.show(16, tr(S.active_3, p.name), tr(S.of_settings_applied, done, res.size), "presets")
                }
            }
            st.put("owner", want)
        }
        Core.prefs.set(Prefs.RULE_STATE, st.toString())
    }

    private const val LAYER = "auto"

    /** Optimization from the widget or quick tile, with only the pre-approved actions. */
    suspend fun optimizeInBackground() {
        if (!Core.prefs.get(Prefs.CONSENT)) {
            Notify.show(17, tr(S.permission_needed_first), tr(S.open_the_app_and_choose_which), "home")
            return
        }
        val r = (Optimizer.run().last() as OptEvent.Done).report
        Notify.show(17, tr(S.optimization_finished), tr(S.actions_completed_score, r.actions.count { it.status == Status.DONE }, r.scoreAfter), "reports")
    }
}

class OptimizeWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result { Automation.optimizeInBackground(); return Result.success() }
    companion object {
        fun enqueue(c: Context) = WorkManager.getInstance(c).enqueueUniqueWork("optimize", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<OptimizeWorker>().build())
    }
}
