package com.ultimate.phonecontrol.core

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Support for REDMAGIC devices. The fan paths were found by the community, not documented by the manufacturer. */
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

    /** Null if the fan cannot be read. */
    suspend fun fanLevel(): Int? = withContext(Dispatchers.IO) {
        val direct = runCatching { File(LEVEL).readText().trim().toInt() }.getOrNull()
        direct ?: if (Shell.ready) Shell.exec("cat", LEVEL).takeIf { it.ok }?.out?.trim()?.toIntOrNull() else null
    }

    suspend fun setFan(level: Int): Boolean {
        val v = level.coerceIn(0, 5)
        // Fixed command with only a bounded number; no outside input.
        val r = Shell.exec("sh", "-c", "echo ${if (v > 0) 1 else 0} > $ENABLE; echo $v > $LEVEL")
        if (!r.ok) error("REDMAGIC OS blocks this without root. Turn on the fan through Game Space or the control panel.")
        return true
    }

    /** Read only: which manufacturer settings this device has. Useful for tuning the app to it. */
    suspend fun vendorReport(): String {
        val want = Regex("fan|refresh|cool|game|trigger|fps|hz|nubia|perf|charge|touch", RegexOption.IGNORE_CASE)
        return buildString {
            appendLine("Device: ${Build.MANUFACTURER} / ${Build.BRAND} / ${Build.MODEL} / ${Build.DEVICE}")
            appendLine("Build: ${Build.DISPLAY}, Android ${Build.VERSION.RELEASE}")
            appendLine("Display modes: max ${SystemControl.maxRefresh} Hz")
            for (t in listOf("system", "secure", "global")) {
                appendLine("\n[$t]")
                Shell.exec("settings", "list", t).out.lineSequence().filter { want.containsMatchIn(it.substringBefore('=')) }.forEach { appendLine(it.take(160)) }
            }
            appendLine("\n[fan]")
            appendLine(Shell.exec("ls", "-l", "/sys/kernel/fan").out.take(2000))
        }
    }
}
