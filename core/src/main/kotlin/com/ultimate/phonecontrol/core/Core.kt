package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Simple service locator: one app, one process, so no DI framework needed. */
@SuppressLint("StaticFieldLeak") // application context only
object Core {
    lateinit var app: Context
        private set
    /** For actions the user started: they finish even when the dialog or screen closes. */
    val actions = CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> Log.e("UPC", "Action failed", e); Errors.log("Action", e) })
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Log.e("UPC", "Background task failed", e); Errors.log("Background task", e) },
    )
    val db: AppDb by lazy { AppDb.create(app) }
    val prefs: Prefs by lazy { Prefs(app) }

    fun init(context: Context) {
        app = context.applicationContext
        Shell.init()
        Notify.createChannels(app)
        Recovery.start()
    }
}

enum class Status { DONE, ALREADY, NEEDS_ACCESS, UNSUPPORTED, FAILED }

/** Honest result of a single action; every screen shows it unfiltered. */
data class Outcome(val label: String, val status: Status, val detail: String = "", val needs: Access? = null)

fun Long.asBytes(): String {
    if (this < 1024) return "$this B"
    val units = listOf("KB", tr(S.mb), "GB", "TB")
    var v = this / 1024.0
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return (if (v >= 100) "%.0f %s" else "%.1f %s").format(v, units[i])
}

fun Long.asDuration(): String {
    val m = this / 60000
    val d = m / 1440
    val h = m / 60 % 24
    return when {
        d > 0 -> "${d}d ${h}h"
        h > 0 -> "${h}h ${m % 60}m"
        else -> "${m}m"
    }
}

/** Text from strings.xml in the language of the phone. 0 means: no text. */
fun tr(@androidx.annotation.StringRes id: Int, vararg args: Any?): String =
    if (id == 0) "" else if (args.isEmpty()) Core.app.getString(id) else Core.app.getString(id, *args)
