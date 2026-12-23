package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import org.json.JSONArray
import org.json.JSONObject

/** Actions the big button may perform on its own. The user chooses them in advance. */
enum class OneClick(@param:androidx.annotation.StringRes val titleId: Int, @param:androidx.annotation.StringRes val descId: Int, val access: Access?, val default: Boolean) {
    OWN_CACHE(S.clear_own_cache, S.only_clears_this_apps_cache, null, true),
    CLEAN_JUNK(S.delete_safe_junk, S.temporary_files_cache_folders_and_empty, Access.ALL_FILES, false),
    TRIM_CACHES(S.clear_app_caches, S.android_clears_the_cache_of_all, Access.SHELL, true),
    TIMEOUT(S.shorten_screen_timeout, S.to_1_minute_only_if_it, Access.WRITE_SETTINGS, true),
    AUTO_BRIGHT(S.automatic_brightness, S.turns_on_automatic_brightness, Access.WRITE_SETTINGS, true),
    ANIMATIONS(S.faster_animations, S.system_animations_to_50_nly_if, Access.SECURE, true),
    BG_SCANS(S.background_scanning_off, S.stops_wi_fi_and_bluetooth_scanning, Access.SECURE, true),
    RESTRICT(S.restrict_unused_apps, S.limits_background_activity_notifications_from_th, Access.SHELL, false);
    val title get() = tr(titleId)
    val desc get() = tr(descId)

    companion object { val defaults get() = entries.filter { it.default }.map { it.name }.toSet() }
}

data class Finding(val title: String, val detail: String, val route: String, val severity: Int)

data class Report(
    val time: Long, val scoreBefore: Int, val scoreAfter: Int, val freeBefore: Long, val freeAfter: Long, val ramBefore: Long, val ramAfter: Long,
    val findings: List<Finding>, val actions: List<Outcome>,
) {
    fun toJson(): String = JSONObject().put("time", time).put("sb", scoreBefore).put("sa", scoreAfter).put("fb", freeBefore).put("fa", freeAfter)
        .put("rb", ramBefore).put("ra", ramAfter)
        .put("findings", JSONArray(findings.map { JSONObject().put("t", it.title).put("d", it.detail).put("r", it.route).put("s", it.severity) }))
        .put("actions", JSONArray(actions.map { JSONObject().put("l", it.label).put("s", it.status.name).put("d", it.detail).put("n", it.needs?.name ?: "") }))
        .toString()

    fun toText(): String = buildString {
        appendLine(tr(S.ultimate_phone_control_report, java.text.DateFormat.getDateTimeInstance().format(java.util.Date(time))))
        appendLine(tr(S.android, Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE))
        appendLine(tr(S.score, scoreBefore, scoreAfter))
        appendLine(tr(S.free_storage_2, freeBefore.asBytes(), freeAfter.asBytes()))
        appendLine(tr(S.completed_and_verified))
        actions.forEach { appendLine("- [${it.status}] ${it.label}${if (it.detail.isEmpty()) "" else ": ${it.detail}"}") }
        appendLine(tr(S.findings))
        findings.forEach { appendLine("- ${it.title}: ${it.detail}") }
    }

    companion object {
        fun fromJson(s: String): Report = JSONObject(s).let { o ->
            fun arr(k: String) = o.getJSONArray(k).let { a -> List(a.length()) { a.getJSONObject(it) } }
            Report(o.getLong("time"), o.getInt("sb"), o.getInt("sa"), o.getLong("fb"), o.getLong("fa"), o.getLong("rb"), o.getLong("ra"),
                arr("findings").map { Finding(it.getString("t"), it.getString("d"), it.getString("r"), it.getInt("s")) },
                arr("actions").map { a -> Outcome(a.getString("l"), Status.valueOf(a.getString("s")), a.getString("d"),
                    Access.entries.find { it.name == a.getString("n") }) })
        }
    }
}

sealed interface OptEvent {
    data class Step(val index: Int, val total: Int, val title: String) : OptEvent
    data class Done(val report: Report, val scan: ScanResult?) : OptEvent
}

object Optimizer {
    /** Open formula, measured values only: 100 minus deductions for full storage, low RAM, heat, junk and unused apps. */
    fun score(s: Snapshot, junkBytes: Long, unusedApps: Int): Int {
        var v = 100
        v -= when { s.diskUsedPct >= 95 -> 30; s.diskUsedPct >= 90 -> 20; s.diskUsedPct >= 80 -> 10; else -> 0 }
        v -= when { s.lowRam -> 20; s.ramUsedPct >= 90 -> 10; else -> 0 }
        v -= when { s.battery.tempC >= 45 -> 20; s.battery.tempC >= 40 -> 10; else -> 0 }
        v -= ((s.thermal ?: 0) * 5).coerceAtMost(20)
        v -= when { junkBytes > 1L shl 30 -> 10; junkBytes > 100L shl 20 -> 5; else -> 0 }
        v -= unusedApps.coerceAtMost(10)
        return v.coerceIn(0, 100)
    }

    private fun free() = StatFs(Environment.getDataDirectory().path).availableBytes

    fun run(): Flow<OptEvent> = channelFlow {
        val titles = listOf(tr(S.reading_device_status), tr(S.analyzing_ram), tr(S.scanning_storage), tr(S.checking_battery), tr(S.analyzing_apps),
            tr(S.checking_network), tr(S.checking_system_settings), tr(S.running_allowed_optimizations), tr(S.verifying_the_result))
        suspend fun step(i: Int) = send(OptEvent.Step(i, titles.size, titles[i]))
        val chosen = Core.prefs.get(Prefs.ACTIONS)
        val findings = mutableListOf<Finding>()

        step(0)
        val before = DeviceInfo.snapshot()
        before.thermal?.takeIf { it >= 2 }?.let { findings += Finding(tr(S.device_is_warm), DeviceInfo.thermalLabel(it), "performance", 2) }

        step(1)
        if (before.lowRam) findings += Finding(tr(S.low_memory), tr(S.available_close_heavy_apps_you_are, before.ramAvail.asBytes()), "apps", 2)

        step(2)
        val cleaner = Cleaner()
        val scan = if (Access.ALL_FILES.granted()) cleaner.scan(Core.prefs.get(Prefs.LARGE_MB)) else null
        if (scan == null) findings += Finding(tr(S.storage_not_scanned), tr(S.grant_file_access_to_find_junk), "cleaner", 1)
        else {
            if (scan.safeItems.isNotEmpty()) findings += Finding(tr(S.safe_junk), tr(S.items, scan.safeItems.size, scan.safeBytes.asBytes()), "cleaner", 1)
            scan.items[Junk.DUPLICATE]?.let { d -> findings += Finding(tr(S.duplicates), tr(S.files_2, d.size, d.sumOf { it.size }.asBytes()), "cleaner", 1) }
            scan.items[Junk.LARGE]?.let { d -> findings += Finding(tr(S.large_files), tr(S.files_2, d.size, d.sumOf { it.size }.asBytes()), "cleaner", 0) }
        }
        if (before.diskUsedPct >= 85) findings += Finding(tr(S.storage_almost_full), tr(S.used, before.diskUsedPct), "cleaner", 2)

        step(3)
        val b = before.battery
        if (b.tempC >= 40) findings += Finding(tr(S.battery_is_warm), tr(S.c_let_the_device_cool_down, b.tempC), "battery", 2)
        if (b.level <= 20 && !b.charging) findings += Finding(tr(S.battery_almost_empty), tr(S.a_battery_preset_helps, b.level), "presets", 1)

        step(4)
        val apps = AppsRepo.load()
        val unused = apps.filter { it.unused }
        if (!Access.USAGE.granted()) findings += Finding(tr(S.app_usage_unknown), tr(S.grant_usage_access_to_find_unused), "apps", 1)
        else if (unused.isNotEmpty()) findings += Finding(tr(S.unused_apps), tr(S.apps_in_total, unused.size, unused.sumOf { it.totalBytes }.asBytes()), "apps", 1)
        apps.count { it.bootStart && !it.system }.takeIf { it > 5 }?.let { findings += Finding(tr(S.startup_apps), tr(S.apps_start_together_with_android, it), "performance", 0) }

        step(5)
        if (!before.online) findings += Finding(tr(S.no_working_internet), before.network, "network", 1)

        step(6)
        val cr = Core.app.contentResolver
        if (Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1)
            findings += Finding(tr(S.usb_debugging_is_on), tr(S.turn_this_off_if_you_do), "settings", 1)
        val patch = Build.VERSION.SECURITY_PATCH
        runCatching { java.time.LocalDate.parse(patch) }.getOrNull()?.let {
            if (it.isBefore(java.time.LocalDate.now().minusMonths(6))) findings += Finding(tr(S.old_security_update), tr(S.latest_patch, patch), "diagnostics", 1)
        }
        if (!Core.app.packageManager.hasSystemFeature(PackageManager.FEATURE_SECURE_LOCK_SCREEN) && Build.VERSION.SDK_INT >= 29)
            findings += Finding(tr(S.no_secure_lock_screen), tr(S.this_device_does_not_support_it), "diagnostics", 0)

        step(7)
        val actions = OneClick.entries.filter { it.name in chosen }.map { perform(it, cleaner, scan) }

        step(8)
        val after = DeviceInfo.snapshot(false)
        val junkLeft = if (actions.any { it.label == OneClick.CLEAN_JUNK.title && it.status == Status.DONE }) 0 else scan?.safeBytes ?: 0
        val report = Report(System.currentTimeMillis(), score(before, scan?.safeBytes ?: 0, unused.size), score(after, junkLeft, unused.size),
            before.diskFree, after.diskFree, before.ramAvail, after.ramAvail, findings.sortedByDescending { it.severity }, actions)
        Core.db.dao().add(ReportRow(time = report.time, json = report.toJson()))
        send(OptEvent.Done(report, scan))
    }

    private suspend fun perform(a: OneClick, cleaner: Cleaner, scan: ScanResult?): Outcome {
        if (a.access != null && !a.access.granted()) return Outcome(a.title, Status.NEEDS_ACCESS, tr(S.requires, a.access.title), a.access)
        suspend fun knob(k: Knob, v: Int) = PresetEngine.applyOne(k, v, "1-click").copy(label = a.title)
        return runCatching {
            when (a) {
                OneClick.OWN_CACHE -> {
                    val dir = Core.app.cacheDir
                    val size = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
                    if (size == 0L) Outcome(a.title, Status.ALREADY, tr(S.cache_was_already_empty))
                    else {
                        dir.listFiles()?.forEach { it.deleteRecursively() }
                        Outcome(a.title, Status.DONE, tr(S.freed, size.asBytes()))
                    }
                }
                OneClick.CLEAN_JUNK -> {
                    val items = scan?.safeItems.orEmpty()
                    if (items.isEmpty()) Outcome(a.title, Status.ALREADY, tr(S.no_junk_found))
                    else cleaner.delete(items).also { it.save(tr(S.one_click_optimization)) }.let {
                        Outcome(a.title, if (it.deleted > 0) Status.DONE else Status.FAILED,
                            tr(S.items, it.deleted, it.bytes.asBytes()) + if (it.failed.isEmpty()) "" else tr(S.skipped, it.failed.size))
                    }
                }
                OneClick.TRIM_CACHES -> trimCaches()
                OneClick.TIMEOUT -> if ((SystemControl.read(Knob.TIMEOUT) ?: 0) <= 60) Outcome(a.title, Status.ALREADY, tr(S.already_1_minute_or_less))
                    else knob(Knob.TIMEOUT, 60)
                OneClick.AUTO_BRIGHT -> knob(Knob.AUTO_BRIGHTNESS, 1)
                OneClick.ANIMATIONS -> if ((SystemControl.read(Knob.ANIMATION) ?: 100) <= 50) Outcome(a.title, Status.ALREADY, tr(S.already_50_r_faster))
                    else knob(Knob.ANIMATION, 50)
                OneClick.BG_SCANS -> {
                    val w = knob(Knob.WIFI_SCAN, 0)
                    val bt = knob(Knob.BLE_SCAN, 0)
                    listOf(w, bt).find { it.status == Status.FAILED } ?: listOf(w, bt).find { it.status == Status.DONE } ?: w
                }
                OneClick.RESTRICT -> knob(Knob.RESTRICT_UNUSED, 1)
            }
        }.getOrElse { Outcome(a.title, Status.FAILED, it.message ?: tr(S.unknown_error)) }
    }

    suspend fun trimCaches(): Outcome {
        val title = OneClick.TRIM_CACHES.title
        if (!Shell.ready) return Outcome(title, Status.NEEDS_ACCESS, tr(S.requires, Access.SHELL.title), Access.SHELL)
        val f0 = free()
        val r = Shell.exec("pm", "trim-caches", "999999999999")
        val gained = free() - f0
        return if (r.ok) Outcome(title, Status.DONE, if (gained > 0) tr(S.freed, gained.asBytes()) else tr(S.no_measurable_gain))
            else Outcome(title, Status.FAILED, r.out.take(150))
    }
}
