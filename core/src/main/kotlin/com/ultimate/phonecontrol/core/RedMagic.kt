package com.ultimate.phonecontrol.core

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Ondersteuning voor REDMAGIC-toestellen. De ventilatorpaden zijn door de community gevonden, niet door de fabrikant gedocumenteerd. */
object RedMagic {
    private const val LEVEL = "/sys/kernel/fan/fan_speed_level"
    private const val ENABLE = "/sys/kernel/fan/fan_enable"

    val detected: Boolean by lazy { matches(Build.MANUFACTURER, Build.BRAND, Build.MODEL) }
    val is11Air: Boolean by lazy { Build.MODEL.contains("NX799", true) }
    val name: String get() = if (is11Air) "REDMAGIC 11 Air" else "${Build.BRAND} ${Build.MODEL}"

    internal fun matches(manufacturer: String, brand: String, model: String): Boolean {
        val s = "$manufacturer $brand".lowercase()
        return "redmagic" in s || "red magic" in s || (("nubia" in s || "zte" in s) && model.startsWith("NX", true))
    }

    /** Null als de ventilator niet uit te lezen is. */
    suspend fun fanLevel(): Int? = withContext(Dispatchers.IO) {
        val direct = runCatching { File(LEVEL).readText().trim().toInt() }.getOrNull()
        direct ?: if (Shell.ready) Shell.exec("cat", LEVEL).takeIf { it.ok }?.out?.trim()?.toIntOrNull() else null
    }

    suspend fun setFan(level: Int): Boolean {
        val v = level.coerceIn(0, 5)
        // Vaste opdracht met alleen een begrensd getal; geen invoer van buitenaf.
        val r = Shell.exec("sh", "-c", "echo ${if (v > 0) 1 else 0} > $ENABLE; echo $v > $LEVEL")
        if (!r.ok) error("REDMAGIC OS blokkeert dit zonder root. Zet de ventilator aan via Game Space of het bedieningspaneel.")
        return true
    }

    /** Alleen lezen: welke fabrikantinstellingen dit toestel kent. Handig om de app hierop af te stemmen. */
    suspend fun vendorReport(): String {
        val want = Regex("fan|refresh|cool|game|trigger|fps|hz|nubia|perf|charge|touch", RegexOption.IGNORE_CASE)
        return buildString {
            appendLine("Toestel: ${Build.MANUFACTURER} / ${Build.BRAND} / ${Build.MODEL} / ${Build.DEVICE}")
            appendLine("Build: ${Build.DISPLAY}, Android ${Build.VERSION.RELEASE}")
            appendLine("Schermmodi: max ${SystemControl.maxRefresh} Hz")
            for (t in listOf("system", "secure", "global")) {
                appendLine("\n[$t]")
                Shell.exec("settings", "list", t).out.lineSequence().filter { want.containsMatchIn(it.substringBefore('=')) }.forEach { appendLine(it.take(160)) }
            }
            appendLine("\n[ventilator]")
            appendLine(Shell.exec("ls", "-l", "/sys/kernel/fan").out.take(2000))
        }
    }
}
