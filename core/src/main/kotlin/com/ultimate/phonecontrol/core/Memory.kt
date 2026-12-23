package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class MemApp(val pkg: String, val label: String, val bytes: Long, val locked: Boolean)

/** Memory of other apps. Android hides this from regular apps, so it needs Shizuku or root. */
object Memory {
    private val line = Regex("""^\s*(\d+)\s+(\S+)\s*$""")

    /** Output of "ps -A -o RSS,NAME": package to bytes, all processes of an app together. */
    internal fun parse(out: String): Map<String, Long> = out.lineSequence().mapNotNull { line.find(it)?.groupValues }
        .filter { '.' in it[2] && '/' !in it[2] }.groupBy({ it[2].substringBefore(':') }, { it[1].toLong() * 1024 }).mapValues { it.value.sum() }

    /** Null without Shizuku or root. */
    suspend fun apps(): List<MemApp>? = withContext(Dispatchers.IO) {
        if (!Shell.ready) return@withContext null
        val use = parse(Shell.exec("ps", "-A", "-o", "RSS,NAME").out)
        AppsRepo.load(use.keys).filter { it.pkg != Core.app.packageName }.map { MemApp(it.pkg, it.label, use[it.pkg] ?: 0, it.protectedApp) }.sortedByDescending { it.bytes }
    }

    /** Android itself decides which background processes are safe to end. The result is the measured difference, not an estimate. */
    suspend fun closeBackground(): Outcome = withContext(Dispatchers.IO) {
        val title = tr(S.close_background_apps)
        if (!Shell.ready) return@withContext Outcome(title, Status.NEEDS_ACCESS, tr(S.requires, Access.SHELL.title), Access.SHELL)
        val before = DeviceInfo.ramFree()
        val r = Shell.exec("am", "kill-all")
        if (!r.ok) return@withContext Outcome(title, Status.FAILED, r.out.take(160))
        delay(2500)
        val freed = DeviceInfo.ramFree() - before
        Outcome(title, Status.DONE, if (freed > 10L shl 20) tr(S.memory_freed, freed.asBytes()) else tr(S.memory_not_freed))
    }
}
