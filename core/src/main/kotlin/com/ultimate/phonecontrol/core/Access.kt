package com.ultimate.phonecontrol.core

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.Settings

/** Alle toegangsvormen die de app kan gebruiken, met uitleg en de officiële route om ze te geven. */
enum class Access(val title: String, val why: String, val runtime: List<String> = emptyList()) {
    WRITE_SETTINGS("Systeeminstellingen wijzigen", "Nodig voor helderheid, schermtime-out, tekstgrootte en trillen bij aanraking."),
    ALL_FILES("Toegang tot alle bestanden", "Nodig om opslag te scannen op rommel, duplicaten en grote bestanden. Er wordt niets verwijderd zonder jouw bevestiging."),
    USAGE("Gebruikstoegang", "Nodig voor app-opslag, laatst gebruikt, ongebruikte apps en spelsessies."),
    DND("Niet storen beheren", "Nodig om Niet storen en stille modus aan of uit te zetten."),
    OVERLAY("Weergeven over andere apps", "Nodig voor de gaming-overlay."),
    NOTIFICATIONS("Meldingen", "Nodig voor herinneringen, opslagwaarschuwingen en laadmeldingen.",
        if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()),
    LOCATION("Locatie", "Android vereist locatietoegang om wifi-netwerken te scannen. De app slaat je locatie niet op.",
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)),
    CAMERA("Camera", "Nodig voor de QR-scanner. Beelden blijven op het apparaat.", listOf(Manifest.permission.CAMERA)),
    SECURE("Beveiligde instellingen", "Nodig voor animatiesnelheid, batterijbesparing en scan-instellingen. Eenmalig te geven via Shizuku, ADB of root."),
    SHELL("Shizuku of root", "Nodig voor geavanceerde acties zoals verversingssnelheid, app-caches opschonen en apps uitschakelen.");

    fun granted(c: Context = Core.app): Boolean = when (this) {
        WRITE_SETTINGS -> Settings.System.canWrite(c)
        ALL_FILES -> if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
            else c.has(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        USAGE -> {
            val ops = c.getSystemService(AppOpsManager::class.java)
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
        }
        DND -> c.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        OVERLAY -> Settings.canDrawOverlays(c)
        NOTIFICATIONS -> c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        LOCATION, CAMERA -> c.has(runtime.first())
        SECURE -> c.has(Manifest.permission.WRITE_SECURE_SETTINGS) || Shell.ready
        SHELL -> Shell.ready
    }

    /** Runtime-permissies die via het standaarddialoogvenster gevraagd worden. */
    fun runtimePermissions(): List<String> =
        if (this == ALL_FILES && Build.VERSION.SDK_INT < 30)
            listOf(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE)
        else runtime

    /** Officieel instellingenscherm; null als het een geavanceerde toegang is (zie Geavanceerd). */
    fun intents(c: Context): List<Intent> {
        val pkg = Uri.parse("package:${c.packageName}")
        return when (this) {
            WRITE_SETTINGS -> listOf(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkg))
            ALL_FILES -> if (Build.VERSION.SDK_INT >= 30) listOf(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            ) else emptyList()
            USAGE -> listOf(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, pkg), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            DND -> listOf(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            OVERLAY -> listOf(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg))
            NOTIFICATIONS -> listOf(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName))
            LOCATION, CAMERA, SECURE, SHELL -> listOf(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
        }
    }
}

fun Context.has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** Start de eerste intent die dit toestel ondersteunt. Geeft false terug als geen enkele werkt. */
fun Context.openFirst(vararg intents: Intent): Boolean {
    for (i in intents) {
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        } catch (_: Exception) { /* niet aanwezig op dit toestel: volgende proberen */ }
    }
    return false
}

fun Context.openSettings(vararg actions: String): Boolean =
    openFirst(*(actions.map { Intent(it) } + Intent(Settings.ACTION_SETTINGS)).toTypedArray())

fun component(pkg: String, cls: String): Intent = Intent().setComponent(ComponentName(pkg, cls))
