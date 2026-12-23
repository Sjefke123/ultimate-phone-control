package com.ultimate.phonecontrol.core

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
enum class OneClick(val title: String, val desc: String, val access: Access?, val default: Boolean) {
    OWN_CACHE("Clear own cache", "Only clears this app's cache.", null, true),
    CLEAN_JUNK("Delete safe junk", "Temporary files, cache folders and empty folders on shared storage. Never photos, videos or documents.", Access.ALL_FILES, false),
    TRIM_CACHES("Clear app caches", "Android clears the cache of all apps. Apps then start a little slower once.", Access.SHELL, true),
    TIMEOUT("Shorten screen timeout", "To 1 minute, only if it is longer now.", Access.WRITE_SETTINGS, true),
    AUTO_BRIGHT("Automatic brightness", "Turns on automatic brightness.", Access.WRITE_SETTINGS, true),
    ANIMATIONS("Faster animations", "System animations to 50%, only if they are slower.", Access.SECURE, true),
    BG_SCANS("Background scanning off", "Stops Wi-Fi and Bluetooth scanning while those radios are off. Indoor location can become less accurate.", Access.SECURE, true),
    RESTRICT("Restrict unused apps", "Limits background activity. Notifications from those apps may arrive later.", Access.SHELL, false);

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
        appendLine("ULTIMATE PHONE CONTROL: report ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(time))}")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        appendLine("Score: $scoreBefore -> $scoreAfter")
        appendLine("Free storage: ${freeBefore.asBytes()} -> ${freeAfter.asBytes()}")
        appendLine("\nCompleted and verified:")
        actions.forEach { appendLine("- [${it.status}] ${it.label}${if (it.detail.isEmpty()) "" else ": ${it.detail}"}") }
        appendLine("\nFindings:")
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
        val titles = listOf("Reading device status", "Analyzing RAM", "Scanning storage", "Checking battery", "Analyzing apps",
            "Checking network", "Checking system settings", "Running allowed optimizations", "Verifying the result")
        suspend fun step(i: Int) = send(OptEvent.Step(i, titles.size, titles[i]))
        val chosen = Core.prefs.get(Prefs.ACTIONS)
        val findings = mutableListOf<Finding>()

        step(0)
        val before = DeviceInfo.snapshot()
        before.thermal?.takeIf { it >= 2 }?.let { findings += Finding("Device is warm", DeviceInfo.thermalLabel(it), "performance", 2) }

        step(1)
        if (before.lowRam) findings += Finding("Low memory", "${before.ramAvail.asBytes()} available. Close heavy apps you are not using.", "apps", 2)

        step(2)
        val cleaner = Cleaner()
        val scan = if (Access.ALL_FILES.granted()) cleaner.scan(Core.prefs.get(Prefs.LARGE_MB)) else null
        if (scan == null) findings += Finding("Storage not scanned", "Grant file access to find junk and duplicates.", "cleaner", 1)
        else {
            if (scan.safeItems.isNotEmpty()) findings += Finding("Safe junk", "${scan.safeItems.size} items, ${scan.safeBytes.asBytes()}", "cleaner", 1)
            scan.items[Junk.DUPLICATE]?.let { d -> findings += Finding("Duplicates", "${d.size} files, ${d.sumOf { it.size }.asBytes()}", "cleaner", 1) }
            scan.items[Junk.LARGE]?.let { d -> findings += Finding("Large files", "${d.size} files, ${d.sumOf { it.size }.asBytes()}", "cleaner", 0) }
        }
        if (before.diskUsedPct >= 85) findings += Finding("Storage almost full", "${before.diskUsedPct}% used", "cleaner", 2)

        step(3)
        val b = before.battery
        if (b.tempC >= 40) findings += Finding("Battery is warm", "${b.tempC} °C. Let the device cool down.", "battery", 2)
        if (b.level <= 20 && !b.charging) findings += Finding("Battery almost empty", "${b.level}%. A battery preset helps.", "presets", 1)

        step(4)
        val apps = AppsRepo.load()
        val unused = apps.filter { it.unused }
        if (!Access.USAGE.granted()) findings += Finding("App usage unknown", "Grant usage access to find unused apps.", "apps", 1)
        else if (unused.isNotEmpty()) findings += Finding("Unused apps", "${unused.size} apps, ${unused.sumOf { it.totalBytes }.asBytes()} in total", "apps", 1)
        apps.count { it.bootStart && !it.system }.takeIf { it > 5 }?.let { findings += Finding("Startup apps", "$it apps start together with Android", "performance", 0) }

        step(5)
        if (!before.online) findings += Finding("No working internet", before.network, "network", 1)

        step(6)
        val cr = Core.app.contentResolver
        if (Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1)
            findings += Finding("USB debugging is on", "Turn this off if you do not use it.", "settings", 1)
        val patch = Build.VERSION.SECURITY_PATCH
        runCatching { java.time.LocalDate.parse(patch) }.getOrNull()?.let {
            if (it.isBefore(java.time.LocalDate.now().minusMonths(6))) findings += Finding("Old security update", "Latest patch: $patch", "diagnostics", 1)
        }
        if (!Core.app.packageManager.hasSystemFeature(PackageManager.FEATURE_SECURE_LOCK_SCREEN) && Build.VERSION.SDK_INT >= 29)
            findings += Finding("No secure lock screen", "This device does not support it", "diagnostics", 0)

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
        if (a.access != null && !a.access.granted()) return Outcome(a.title, Status.NEEDS_ACCESS, "Requires: ${a.access.title}", a.access)
        suspend fun knob(k: Knob, v: Int) = PresetEngine.applyOne(k, v, "1-click").copy(label = a.title)
        return runCatching {
            when (a) {
                OneClick.OWN_CACHE -> {
                    val dir = Core.app.cacheDir
                    val size = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
                    if (size == 0L) Outcome(a.title, Status.ALREADY, "Cache was already empty")
                    else {
                        dir.listFiles()?.forEach { it.deleteRecursively() }
                        Outcome(a.title, Status.DONE, "${size.asBytes()} freed")
                    }
                }
                OneClick.CLEAN_JUNK -> {
                    val items = scan?.safeItems.orEmpty()
                    if (items.isEmpty()) Outcome(a.title, Status.ALREADY, "No junk found")
                    else cleaner.delete(items).also { it.save("One-click optimization") }.let {
                        Outcome(a.title, if (it.deleted > 0) Status.DONE else Status.FAILED,
                            "${it.deleted} items, ${it.bytes.asBytes()}" + if (it.failed.isEmpty()) "" else "; ${it.failed.size} skipped")
                    }
                }
                OneClick.TRIM_CACHES -> trimCaches()
                OneClick.TIMEOUT -> if ((SystemControl.read(Knob.TIMEOUT) ?: 0) <= 60) Outcome(a.title, Status.ALREADY, "Already 1 minute or less")
                    else knob(Knob.TIMEOUT, 60)
                OneClick.AUTO_BRIGHT -> knob(Knob.AUTO_BRIGHTNESS, 1)
                OneClick.ANIMATIONS -> if ((SystemControl.read(Knob.ANIMATION) ?: 100) <= 50) Outcome(a.title, Status.ALREADY, "Already 50% or faster")
                    else knob(Knob.ANIMATION, 50)
                OneClick.BG_SCANS -> {
                    val w = knob(Knob.WIFI_SCAN, 0)
                    val bt = knob(Knob.BLE_SCAN, 0)
                    listOf(w, bt).find { it.status == Status.FAILED } ?: listOf(w, bt).find { it.status == Status.DONE } ?: w
                }
                OneClick.RESTRICT -> knob(Knob.RESTRICT_UNUSED, 1)
            }
        }.getOrElse { Outcome(a.title, Status.FAILED, it.message ?: "Unknown error") }
    }

    suspend fun trimCaches(): Outcome {
        val title = OneClick.TRIM_CACHES.title
        if (!Shell.ready) return Outcome(title, Status.NEEDS_ACCESS, "Requires: ${Access.SHELL.title}", Access.SHELL)
        val f0 = free()
        val r = Shell.exec("pm", "trim-caches", "999999999999")
        val gained = free() - f0
        return if (r.ok) Outcome(title, Status.DONE, if (gained > 0) "${gained.asBytes()} freed" else "No measurable gain")
            else Outcome(title, Status.FAILED, r.out.take(150))
    }
}
