package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Runs once per process start: puts settings back after a crash, a killed service or a reboot. */
object Recovery {
    @Volatile private var job: Job? = null

    internal fun start() {
        job = Core.scope.launch {
            val n = runCatching { PresetEngine.recover() }.getOrElse { Errors.log(tr(S.recovery), it); 0 }
            if (n > 0) Notify.show(18, tr(S.settings_restored), tr(S.settings_are_back_to_their_old, n), "history")
        }
        Core.scope.launch {
            Shell.state.map { it.rootGranted || it.shizukuGranted }.distinctUntilChanged().filter { it }.collect {
                val n = runCatching { PresetEngine.retry() }.getOrElse { Errors.log(tr(S.recovery), it); 0 }
                if (n > 0) Notify.show(18, tr(S.settings_restored), tr(S.settings_are_back_to_their_old_2, n), "history")
            }
        }
    }

    suspend fun await() { job?.join() }
}

data class ErrorRow(val time: Long, val where: String, val message: String)

/** Small local error history for Diagnostics. Never leaves the device and never contains file names or addresses. */
object Errors {
    private const val MAX = 40
    private val file get() = File(Core.app.filesDir, "errors.json")
    private val private = Regex("""(/(storage|sdcard|data)/\S*)|(\S+@\S+)|(https?://\S+)|(content://\S+)""")

    internal fun clean(s: String) = s.replace(private, "[hidden]").take(300)

    @Synchronized fun log(where: String, t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) return
        val at = t.stackTrace.firstOrNull { it.className.startsWith("com.ultimate") }?.let { " (${it.fileName}:${it.lineNumber})" }.orEmpty()
        add(where, "${t.javaClass.simpleName}: ${t.message.orEmpty()}$at")
    }

    @Synchronized fun add(where: String, message: String) {
        runCatching {
            val all = (listOf(ErrorRow(System.currentTimeMillis(), where, clean(message))) + list()).take(MAX)
            file.writeText(JSONArray(all.map { JSONObject().put("t", it.time).put("w", it.where).put("m", it.message) }).toString())
        }
    }

    @Synchronized fun list(): List<ErrorRow> = runCatching {
        JSONArray(file.readText()).let { a -> List(a.length()) { a.getJSONObject(it) }.map { ErrorRow(it.getLong("t"), it.getString("w"), it.getString("m")) } }
    }.getOrDefault(emptyList())

    @Synchronized fun clear() { file.delete() }
}
