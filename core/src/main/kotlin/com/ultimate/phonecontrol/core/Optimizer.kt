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

/** Acties die de grote knop zelfstandig mag uitvoeren. De gebruiker kiest ze vooraf. */
enum class OneClick(val title: String, val desc: String, val access: Access?, val default: Boolean) {
    OWN_CACHE("Eigen cache wissen", "Wist alleen de cache van deze app.", null, true),
    CLEAN_JUNK("Veilige rommel verwijderen", "Tijdelijke bestanden, cachemappen en lege mappen op gedeelde opslag. Nooit foto's, video's of documenten.", Access.ALL_FILES, false),
    TRIM_CACHES("App-caches opschonen", "Android wist de cache van alle apps. Apps starten daarna één keer iets trager.", Access.SHELL, true),
    TIMEOUT("Schermtime-out verkorten", "Naar 1 minuut, alleen als die nu langer is.", Access.WRITE_SETTINGS, true),
    AUTO_BRIGHT("Automatische helderheid", "Zet automatische helderheid aan.", Access.WRITE_SETTINGS, true),
    ANIMATIONS("Snellere animaties", "Systeemanimaties naar 50%, alleen als ze langzamer zijn.", Access.SECURE, true),
    BG_SCANS("Achtergrondscans uit", "Stopt wifi- en bluetooth-scans terwijl die radio's uit staan. Locatie kan binnenshuis minder precies worden.", Access.SECURE, true),
    RESTRICT("Ongebruikte apps beperken", "Beperkt achtergrondactiviteit. Meldingen van die apps kunnen later komen.", Access.SHELL, false);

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
        appendLine("ULTIMATE PHONE CONTROL: rapport ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(time))}")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        appendLine("Score: $scoreBefore -> $scoreAfter")
        appendLine("Vrije opslag: ${freeBefore.asBytes()} -> ${freeAfter.asBytes()}")
        appendLine("\nUitgevoerd en gecontroleerd:")
        actions.forEach { appendLine("- [${it.status}] ${it.label}${if (it.detail.isEmpty()) "" else ": ${it.detail}"}") }
        appendLine("\nBevindingen:")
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
    /** Open formule, alleen op gemeten waarden: 100 min aftrek voor volle opslag, krap RAM, warmte, rommel en ongebruikte apps. */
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
        val titles = listOf("Apparaatstatus lezen", "RAM analyseren", "Opslag scannen", "Batterij controleren", "Apps analyseren",
            "Netwerk controleren", "Systeeminstellingen controleren", "Toegestane optimalisaties uitvoeren", "Resultaat controleren")
        suspend fun step(i: Int) = send(OptEvent.Step(i, titles.size, titles[i]))
        val chosen = Core.prefs.get(Prefs.ACTIONS)
        val findings = mutableListOf<Finding>()

        step(0)
        val before = DeviceInfo.snapshot()
        before.thermal?.takeIf { it >= 2 }?.let { findings += Finding("Toestel is warm", DeviceInfo.thermalLabel(it), "performance", 2) }

        step(1)
        if (before.lowRam) findings += Finding("Weinig werkgeheugen", "Nog ${before.ramAvail.asBytes()} beschikbaar. Sluit zware apps die je niet gebruikt.", "apps", 2)

        step(2)
        val cleaner = Cleaner()
        val scan = if (Access.ALL_FILES.granted()) cleaner.scan(Core.prefs.get(Prefs.LARGE_MB)) else null
        if (scan == null) findings += Finding("Opslag niet gescand", "Geef bestandstoegang om rommel en duplicaten te vinden.", "cleaner", 1)
        else {
            if (scan.safeItems.isNotEmpty()) findings += Finding("Veilige rommel", "${scan.safeItems.size} items, ${scan.safeBytes.asBytes()}", "cleaner", 1)
            scan.items[Junk.DUPLICATE]?.let { d -> findings += Finding("Duplicaten", "${d.size} bestanden, ${d.sumOf { it.size }.asBytes()}", "cleaner", 1) }
            scan.items[Junk.LARGE]?.let { d -> findings += Finding("Grote bestanden", "${d.size} bestanden, ${d.sumOf { it.size }.asBytes()}", "cleaner", 0) }
        }
        if (before.diskUsedPct >= 85) findings += Finding("Opslag bijna vol", "${before.diskUsedPct}% gebruikt", "cleaner", 2)

        step(3)
        val b = before.battery
        if (b.tempC >= 40) findings += Finding("Batterij is warm", "${b.tempC} °C. Laat het toestel afkoelen.", "battery", 2)
        if (b.level <= 20 && !b.charging) findings += Finding("Batterij bijna leeg", "${b.level}%. Een batterijpreset helpt.", "presets", 1)

        step(4)
        val apps = AppsRepo.load()
        val unused = apps.filter { it.unused }
        if (!Access.USAGE.granted()) findings += Finding("Appgebruik onbekend", "Geef gebruikstoegang om ongebruikte apps te vinden.", "apps", 1)
        else if (unused.isNotEmpty()) findings += Finding("Ongebruikte apps", "${unused.size} apps, samen ${unused.sumOf { it.totalBytes }.asBytes()}", "apps", 1)
        apps.count { it.bootStart && !it.system }.takeIf { it > 5 }?.let { findings += Finding("Apps bij opstarten", "$it apps starten mee met Android", "performance", 0) }

        step(5)
        if (!before.online) findings += Finding("Geen werkend internet", before.network, "network", 1)

        step(6)
        val cr = Core.app.contentResolver
        if (Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1)
            findings += Finding("USB-foutopsporing staat aan", "Zet dit uit als je het niet gebruikt.", "settings", 1)
        val patch = Build.VERSION.SECURITY_PATCH
        runCatching { java.time.LocalDate.parse(patch) }.getOrNull()?.let {
            if (it.isBefore(java.time.LocalDate.now().minusMonths(6))) findings += Finding("Oude beveiligingsupdate", "Laatste patch: $patch", "diagnostics", 1)
        }
        if (!Core.app.packageManager.hasSystemFeature(PackageManager.FEATURE_SECURE_LOCK_SCREEN) && Build.VERSION.SDK_INT >= 29)
            findings += Finding("Geen veilig vergrendelscherm", "Dit toestel ondersteunt het niet", "diagnostics", 0)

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
        if (a.access != null && !a.access.granted()) return Outcome(a.title, Status.NEEDS_ACCESS, "Vereist: ${a.access.title}", a.access)
        suspend fun knob(k: Knob, v: Int) = PresetEngine.applyOne(k, v, "1-klik").copy(label = a.title)
        return runCatching {
            when (a) {
                OneClick.OWN_CACHE -> {
                    val dir = Core.app.cacheDir
                    val size = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
                    if (size == 0L) Outcome(a.title, Status.ALREADY, "Cache was al leeg")
                    else {
                        dir.listFiles()?.forEach { it.deleteRecursively() }
                        Outcome(a.title, Status.DONE, "${size.asBytes()} vrijgemaakt")
                    }
                }
                OneClick.CLEAN_JUNK -> {
                    val items = scan?.safeItems.orEmpty()
                    if (items.isEmpty()) Outcome(a.title, Status.ALREADY, "Geen rommel gevonden")
                    else cleaner.delete(items).let {
                        Outcome(a.title, if (it.deleted > 0) Status.DONE else Status.FAILED,
                            "${it.deleted} items, ${it.bytes.asBytes()}" + if (it.failed.isEmpty()) "" else "; ${it.failed.size} overgeslagen")
                    }
                }
                OneClick.TRIM_CACHES -> trimCaches()
                OneClick.TIMEOUT -> if ((SystemControl.read(Knob.TIMEOUT) ?: 0) <= 60) Outcome(a.title, Status.ALREADY, "Al 1 minuut of korter")
                    else knob(Knob.TIMEOUT, 60)
                OneClick.AUTO_BRIGHT -> knob(Knob.AUTO_BRIGHTNESS, 1)
                OneClick.ANIMATIONS -> if ((SystemControl.read(Knob.ANIMATION) ?: 100) <= 50) Outcome(a.title, Status.ALREADY, "Al 50% of sneller")
                    else knob(Knob.ANIMATION, 50)
                OneClick.BG_SCANS -> {
                    val w = knob(Knob.WIFI_SCAN, 0)
                    val bt = knob(Knob.BLE_SCAN, 0)
                    listOf(w, bt).find { it.status == Status.FAILED } ?: listOf(w, bt).find { it.status == Status.DONE } ?: w
                }
                OneClick.RESTRICT -> knob(Knob.RESTRICT_UNUSED, 1)
            }
        }.getOrElse { Outcome(a.title, Status.FAILED, it.message ?: "Onbekende fout") }
    }

    suspend fun trimCaches(): Outcome {
        val title = OneClick.TRIM_CACHES.title
        if (!Shell.ready) return Outcome(title, Status.NEEDS_ACCESS, "Vereist: ${Access.SHELL.title}", Access.SHELL)
        val f0 = free()
        val r = Shell.exec("pm", "trim-caches", "999999999999")
        val gained = free() - f0
        return if (r.ok) Outcome(title, Status.DONE, if (gained > 0) "${gained.asBytes()} vrijgemaakt" else "Geen meetbare winst")
            else Outcome(title, Status.FAILED, r.out.take(150))
    }
}
