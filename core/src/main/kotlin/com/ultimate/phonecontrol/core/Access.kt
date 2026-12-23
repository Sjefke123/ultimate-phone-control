package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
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
enum class Access(@param:androidx.annotation.StringRes val titleId: Int, @param:androidx.annotation.StringRes val whyId: Int, val runtime: List<String> = emptyList()) {
    WRITE_SETTINGS(S.modify_system_settings, S.needed_for_brightness_screen_timeout_text),
    ALL_FILES(S.all_files_access, S.needed_to_scan_storage_for_junk),
    USAGE(S.usage_access, S.needed_for_app_storage_last_used),
    DND(S.do_not_disturb_access, S.needed_to_turn_do_not_disturb),
    OVERLAY(S.display_over_other_apps, S.needed_for_the_gaming_overlay),
    NOTIFICATIONS(S.notifications, S.needed_for_reminders_storage_warnings_and,
        if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()),
    LOCATION(S.location, S.android_requires_location_access_to_scan,
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)),
    CAMERA(S.camera, S.needed_for_the_qr_scanner_images, listOf(Manifest.permission.CAMERA)),
    SECURE(S.secure_settings, S.needed_for_animation_speed_battery_saver),
    SHELL(S.shizuku_or_root, S.needed_for_advanced_actions_such_as);
    val title get() = tr(titleId)
    val why get() = tr(whyId)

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
