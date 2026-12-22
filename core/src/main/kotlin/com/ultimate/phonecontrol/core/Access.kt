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

/** All kinds of access the app can use, with an explanation and the official way to grant them. */
enum class Access(val title: String, val why: String, val runtime: List<String> = emptyList()) {
    WRITE_SETTINGS("Modify system settings", "Needed for brightness, screen timeout, text size and touch vibration."),
    ALL_FILES("All files access", "Needed to scan storage for junk, duplicates and large files. Nothing is deleted without your confirmation."),
    USAGE("Usage access", "Needed for app storage, last used, unused apps and game sessions."),
    DND("Do Not Disturb access", "Needed to turn Do Not Disturb and silent mode on or off."),
    OVERLAY("Display over other apps", "Needed for the gaming overlay."),
    NOTIFICATIONS("Notifications", "Needed for reminders, storage warnings and charging alerts.",
        if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()),
    LOCATION("Location", "Android requires location access to scan Wi-Fi networks. The app does not store your location.",
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)),
    CAMERA("Camera", "Needed for the QR scanner. Images stay on the device.", listOf(Manifest.permission.CAMERA)),
    SECURE("Secure settings", "Needed for animation speed, battery saver and scan settings. Granted once through Shizuku, ADB or root."),
    SHELL("Shizuku or root", "Needed for advanced actions such as refresh rate, clearing app caches and disabling apps.");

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

    /** Runtime permissions requested through the standard dialog. */
    fun runtimePermissions(): List<String> =
        if (this == ALL_FILES && Build.VERSION.SDK_INT < 30)
            listOf(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE)
        else runtime

    /** Official settings screen; null for advanced access (see Advanced). */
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

/** Starts the first intent this device supports. Returns false if none works. */
fun Context.openFirst(vararg intents: Intent): Boolean {
    for (i in intents) {
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        } catch (_: Exception) { /* not present on this device: try the next one */ }
    }
    return false
}

fun Context.openSettings(vararg actions: String): Boolean =
    openFirst(*(actions.map { Intent(it) } + Intent(Settings.ACTION_SETTINGS)).toTypedArray())

fun component(pkg: String, cls: String): Intent = Intent().setComponent(ComponentName(pkg, cls))
