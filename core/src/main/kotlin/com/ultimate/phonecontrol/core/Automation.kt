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
    LOW_BATTERY("Preset bij lage batterij", "Past een preset toe zodra de batterij onder deze grens komt en herstelt bij het laden.", "%", listOf(10, 15, 20, 30, 40, 50), 20, "saver"),
    HOT_PRESET("Preset bij hoge temperatuur", "Past een preset toe zodra de batterij zo warm wordt en herstelt na afkoelen.", " °C", listOf(38, 40, 42, 45), 42, if (RedMagic.detected) "rm_cool" else "saver"),
    NIGHT("Nachtmodus op tijd", "Past een preset toe tussen de gekozen tijden en herstelt daarna.", "", emptyList(), 0, "night"),
    CHARGE_LIMIT("Laadherinnering", "Melding zodra de batterij tijdens het laden dit niveau bereikt.", "%", listOf(70, 80, 85, 90, 100), 80),
    BATTERY_HOT("Batterij te warm", "Waarschuwing boven deze temperatuur.", " °C", listOf(38, 40, 42, 45), 42),
    STORAGE_LOW("Opslagwaarschuwing", "Waarschuwing als er minder vrij is dan dit percentage.", "%", listOf(5, 10, 15, 20), 10),
    CLEANUP("Geplande opschoning", "Verwijdert tijdelijke bestanden, cachemappen en lege mappen. Nooit persoonlijke bestanden.", " dagen", listOf(1, 3, 7, 14, 30), 7),
    REMINDER("Optimalisatieherinnering", "Herinnert je eraan om te optimaliseren.", " dagen", listOf(1, 3, 7, 14, 30), 7),
    PERFORMANCE("Prestatiemelding", "Melding als Android een geheugentekort of oververhitting meldt.", "", emptyList(), 0),
}

/** Android voert periodiek werk op zijn vroegst elke 15 minuten uit; tijdens het laden kijken we vaker. */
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

        /** Meldt één keer per overgang, niet elke 15 minuten opnieuw. */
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
            if (edge("charge", b.charging && b.level >= r.threshold)) Notify.show(10, "Batterij op ${b.level}%", "Je kunt de lader loskoppelen.", "battery")
        }
        rules[RuleType.BATTERY_HOT]?.let { r ->
            if (edge("hot", b.tempC >= r.threshold)) Notify.show(11, "Batterij is ${b.tempC} °C", "Haal het toestel van de lader of laat het afkoelen.", "battery")
        }
        rules[RuleType.STORAGE_LOW]?.let { r ->
            if (edge("storage", 100 - s.diskUsedPct <= r.threshold)) Notify.show(12, "Opslag bijna vol", "Nog ${s.diskFree.asBytes()} vrij. Tik om op te ruimen.", "cleaner")
        }
        rules[RuleType.PERFORMANCE]?.let {
            if (edge("perf", s.lowRam || (s.thermal ?: 0) >= 3))
                Notify.show(13, "Prestaties beperkt", if (s.lowRam) "Android meldt een geheugentekort." else DeviceInfo.thermalLabel(s.thermal), "performance")
        }
        rules[RuleType.REMINDER]?.let { r -> if (due("remind", r.threshold)) Notify.show(14, "Tijd voor een controle", "Tik om je telefoon te laten analyseren.", "home") }
        rules[RuleType.CLEANUP]?.let { r ->
            if (due("clean", r.threshold)) {
                if (Access.ALL_FILES.granted()) {
                    val cl = Cleaner()
                    val res = cl.delete(cl.scan(Core.prefs.get(Prefs.LARGE_MB)).safeItems)
                    Notify.show(15, "Opschoning klaar", "${res.deleted} items verwijderd, ${res.bytes.asBytes()} vrijgemaakt.", "cleaner")
                } else Notify.show(15, "Opschoning niet mogelijk", "Geef toegang tot bestanden.", "cleaner")
            }
        }

        // Presets: hooguit één automatisering is eigenaar, zodat herstellen altijd klopt.
        val minute = LocalTime.now().let { it.hour * 60 + it.minute }
        val low = rules[RuleType.LOW_BATTERY]
        val night = rules[RuleType.NIGHT]
        val owner = st.optString("owner")
        val hot = rules[RuleType.HOT_PRESET]
        // Drie graden marge voorkomt heen en weer schakelen rond de grens.
        val hotOn = hot != null && b.tempC >= hot.threshold - (if (owner == "hot") 3 else 0)
        val lowOn = low != null && !b.charging && b.level <= low.threshold + (if (owner == "low") 3 else 0)
        val nightOn = night != null && inWindow(minute, night.startMin, night.endMin)
        val want = if (hotOn) "hot" else if (lowOn) "low" else if (nightOn) "night" else ""
        if (want != owner) {
            // Alleen herstellen als de gebruiker intussen geen andere preset koos.
            if (owner.isNotEmpty() && Core.prefs.get(Prefs.ACTIVE_PRESET) == st.optString("ownerPreset")) PresetEngine.restore()
            val rule = if (want == "hot") hot else if (want == "low") low else if (want == "night") night else null
            rule?.let { r ->
                PresetEngine.find(r.presetId)?.let { p ->
                    val res = PresetEngine.apply(p)
                    val done = res.count { it.status == Status.DONE || it.status == Status.ALREADY }
                    Notify.show(16, "${p.name} actief", "$done van ${res.size} instellingen toegepast.", "presets")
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

    /** Optimalisatie vanuit widget of snelle instelling, met alleen de vooraf goedgekeurde acties. */
    suspend fun optimizeInBackground() {
        if (!Core.prefs.get(Prefs.CONSENT)) {
            Notify.show(17, "Eerst toestemming nodig", "Open de app en kies welke acties automatisch mogen.", "home")
            return
        }
        val r = (Optimizer.run().last() as OptEvent.Done).report
        Notify.show(17, "Optimalisatie klaar", "${r.actions.count { it.status == Status.DONE }} acties uitgevoerd. Score ${r.scoreAfter}.", "reports")
    }
}

class OptimizeWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result { Automation.optimizeInBackground(); return Result.success() }
    companion object {
        fun enqueue(c: Context) = WorkManager.getInstance(c).enqueueUniqueWork("optimize", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<OptimizeWorker>().build())
    }
}
