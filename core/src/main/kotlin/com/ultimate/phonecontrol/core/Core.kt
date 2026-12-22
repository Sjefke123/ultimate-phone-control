package com.ultimate.phonecontrol.core

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Eenvoudige service locator: één app, één proces, dus geen DI-framework nodig. */
@SuppressLint("StaticFieldLeak") // alleen de applicationContext
object Core {
    lateinit var app: Context
        private set
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Log.e("UPC", "Achtergrondtaak mislukt", e) },
    )
    val db: AppDb by lazy { AppDb.create(app) }
    val prefs: Prefs by lazy { Prefs(app) }

    fun init(context: Context) {
        app = context.applicationContext
        Shell.init()
        Notify.createChannels(app)
    }
}

enum class Status { DONE, ALREADY, NEEDS_ACCESS, UNSUPPORTED, FAILED }

/** Eerlijk resultaat van één actie; elk scherm toont dit ongefilterd. */
data class Outcome(val label: String, val status: Status, val detail: String = "", val needs: Access? = null)

fun Long.asBytes(): String {
    if (this < 1024) return "$this B"
    val units = listOf("KB", "MB", "GB", "TB")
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
        d > 0 -> "${d}d ${h}u"
        h > 0 -> "${h}u ${m % 60}m"
        else -> "${m}m"
    }
}
