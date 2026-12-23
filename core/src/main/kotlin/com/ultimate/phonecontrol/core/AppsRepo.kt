package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import android.app.usage.StorageStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class AppRow(
    val pkg: String, val label: String, val system: Boolean, val enabled: Boolean, val version: String, val targetSdk: Int,
    val installed: Long, val updated: Long, val appBytes: Long, val dataBytes: Long, val cacheBytes: Long, val lastUsed: Long?, val weekMs: Long,
    val game: Boolean, val launchable: Boolean, val protectedApp: Boolean, val unused: Boolean, val bootStart: Boolean, val apkPath: String,
) { val totalBytes get() = appBytes + dataBytes }

data class PermRow(val name: String, val label: String, val granted: Boolean, val dangerous: Boolean)

object AppsRepo {
    private val c get() = Core.app
    private val pm get() = c.packageManager
    private const val DAY = 86_400_000L

    private val essential = setOf(
        "android", "com.android.systemui", "com.android.settings", "com.android.phone", "com.android.server.telecom",
        "com.google.android.gms", "com.google.android.gsf", "com.android.vending", "com.android.providers.settings",
        "com.android.packageinstaller", "com.google.android.packageinstaller", "com.android.permissioncontroller",
        "com.google.android.permissioncontroller", "com.android.shell", "com.android.externalstorage", "com.android.providers.media",
        "com.google.android.webview", "com.android.webview", "com.android.bluetooth", "com.android.nfc", "com.android.keychain",
        "com.android.providers.telephony", "com.android.providers.contacts", "com.android.documentsui", Shell.SHIZUKU_PKG,
    )

    /** Packages that can make the device unusable when disabled. */
    private fun protectedPackages(): Set<String> {
        val home = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).map { it.activityInfo.packageName }
        val ime = Settings.Secure.getString(c.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
        val dialer = pm.queryIntentActivities(Intent(Intent.ACTION_DIAL), 0).map { it.activityInfo.packageName }
        return essential + home + dialer + listOfNotNull(ime) + c.packageName
    }

    suspend fun load(): List<AppRow> = withContext(Dispatchers.IO) {
        val usage = Access.USAGE.granted()
        val now = System.currentTimeMillis()
        val usm = c.getSystemService(UsageStatsManager::class.java)
        val year = if (usage) usm.queryAndAggregateUsageStats(now - 365 * DAY, now) else emptyMap()
        val week = if (usage) usm.queryAndAggregateUsageStats(now - 7 * DAY, now) else emptyMap()
        val ssm = c.getSystemService(StorageStatsManager::class.java)
        val limit = Core.prefs.get(Prefs.UNUSED_DAYS) * DAY
        val launchers = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.toSet()
        val boot = pm.queryBroadcastReceivers(Intent(Intent.ACTION_BOOT_COMPLETED), 0).map { it.activityInfo.packageName }.toSet()
        val prot = protectedPackages()
        pm.getInstalledPackages(PackageManager.MATCH_DISABLED_COMPONENTS).mapNotNull { p ->
            val ai = p.applicationInfo ?: return@mapNotNull null
            val sys = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0
            val st = if (usage) runCatching { ssm.queryStatsForPackage(ai.storageUuid, p.packageName, Process.myUserHandle()) }.getOrNull() else null
            val last = year[p.packageName]?.lastTimeUsed?.takeIf { it > DAY }
            val launch = p.packageName in launchers
            val persistent = ai.flags and ApplicationInfo.FLAG_PERSISTENT != 0
            @Suppress("DEPRECATION")
            AppRow(
                p.packageName, ai.loadLabel(pm).toString(), sys, ai.enabled, p.versionName.orEmpty(), ai.targetSdkVersion,
                p.firstInstallTime, p.lastUpdateTime,
                st?.appBytes ?: runCatching { java.io.File(ai.sourceDir).length() }.getOrDefault(0), st?.dataBytes ?: 0, st?.cacheBytes ?: 0,
                last, week[p.packageName]?.totalTimeInForeground ?: 0,
                ai.category == ApplicationInfo.CATEGORY_GAME || ai.flags and ApplicationInfo.FLAG_IS_GAME != 0,
                launch, p.packageName in prot || (sys && persistent),
                usage && !sys && launch && p.packageName != c.packageName && now - maxOf(last ?: 0, p.firstInstallTime) > limit,
                p.packageName in boot, ai.sourceDir.orEmpty(),
            )
        }.sortedBy { it.label.lowercase() }
    }

    fun permissions(pkg: String): List<PermRow> = runCatching {
        val p = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        p.requestedPermissions.orEmpty().mapIndexed { i, name ->
            val info = runCatching { pm.getPermissionInfo(name, 0) }.getOrNull()
            @Suppress("DEPRECATION")
            val dangerous = info != null && info.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE == PermissionInfo.PROTECTION_DANGEROUS
            PermRow(name, info?.loadLabel(pm)?.toString() ?: name.substringAfterLast('.'),
                p.requestedPermissionsFlags!![i] and android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED != 0, dangerous)
        }.sortedWith(compareByDescending<PermRow> { it.dangerous }.thenByDescending { it.granted }.thenBy { it.label })
    }.getOrDefault(emptyList())

    /** Foreground app according to the usage log; null if there was no recent switch. */
    fun foreground(sinceMs: Long): String? {
        if (!Access.USAGE.granted()) return null
        val now = System.currentTimeMillis()
        val ev = c.getSystemService(UsageStatsManager::class.java).queryEvents(now - sinceMs, now) ?: return null
        val e = UsageEvents.Event()
        var cur: String? = null
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) cur = e.packageName
        }
        return cur
    }

    fun openInfo(pkg: String) = c.openFirst(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
    fun launch(pkg: String) = pm.getLaunchIntentForPackage(pkg)?.let { c.openFirst(it) } ?: false
    @Suppress("DEPRECATION")
    fun uninstall(pkg: String) = c.openFirst(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))

    private suspend fun shell(app: AppRow, label: String, vararg cmd: String): Outcome = when {
        app.protectedApp -> Outcome(label, Status.UNSUPPORTED, tr(S.essential_system_app_protected))
        !Shell.ready -> Outcome(label, Status.NEEDS_ACCESS, tr(S.requires, Access.SHELL.title), Access.SHELL)
        else -> Shell.exec(*cmd).let { if (it.ok) Outcome(label, Status.DONE) else Outcome(label, Status.FAILED, it.out.lineSequence().firstOrNull { l -> l.isNotBlank() }.orEmpty().take(200)) }
    }

    suspend fun setEnabled(app: AppRow, on: Boolean) =
        if (on) shell(app.copy(protectedApp = false), tr(S.enable, app.label), "pm", "enable", app.pkg)
        else shell(app, tr(S.disable, app.label), "pm", "disable-user", "--user", "0", app.pkg)
    suspend fun forceStop(app: AppRow) = shell(app, tr(S.force_stop, app.label), "am", "force-stop", app.pkg)
    suspend fun compile(app: AppRow) =
        shell(app.copy(protectedApp = false), tr(S.precompile, app.label), "cmd", "package", "compile", "-m", "speed-profile", "-f", app.pkg)

    val isAtLeastR get() = Build.VERSION.SDK_INT >= 30
}
