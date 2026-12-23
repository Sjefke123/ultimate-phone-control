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
    /** System app that may be removed for this user; false for everything Android or the hardware depends on. */
    val removable: Boolean = false,
) { val totalBytes get() = appBytes + dataBytes }

/** System app that was removed for this user; its APK is still on the system partition. */
data class RemovedApp(val pkg: String, val label: String)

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

    /** Parts of Android, the modem and the chipset. Removing these can break calls, the network or starting up. */
    private val vital = Regex("""^(com\.android\.(providers|networkstack|ims|carrierconfig|cellbroadcast|captiveportallogin|wifi|connectivity|se$|stk|mms\.service|certinstaller|vpndialogs|modulemetadata|internal|localtransport|inputdevices|location|emergency|ons).*""" +
        """|com\.google\.android\.(networkstack|modulemetadata|ext\.|cellbroadcast|captiveportallogin|ims|overlay|connectivity|providers).*|com\.google\.mainline.*|com\.(qualcomm|qti)\..*|org\.codeaurora\..*|vendor\..*|android\..*|.*\.(systemui|overlay)(\..*)?)$""")

    /** Ids below 10000 belong to Android itself. */
    internal fun removable(pkg: String, uid: Int) = uid % 100_000 >= 10_000 && !vital.matches(pkg)

    /** A part without an icon may only go if its purpose is known: removing unknown parts can stop the phone from starting. */
    private fun allowed(pkg: String, uid: Int, icon: Boolean): Boolean {
        val k = Debloat.known[pkg]
        return removable(pkg, uid) && k?.never != true && (icon || k != null)
    }

    /** Packages that can make the device unusable when disabled. */
    private fun protectedPackages(): Set<String> {
        val home = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).map { it.activityInfo.packageName }
        val ime = Settings.Secure.getString(c.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
        val dialer = pm.queryIntentActivities(Intent(Intent.ACTION_DIAL), 0).map { it.activityInfo.packageName }
        val sms = runCatching { android.provider.Telephony.Sms.getDefaultSmsPackage(c) }.getOrNull()
        return essential + home + dialer + listOfNotNull(ime, sms) + c.packageName
    }

    /** All apps, or only [only]: reading storage and labels of every app costs time and battery. */
    suspend fun load(only: Set<String>? = null): List<AppRow> = withContext(Dispatchers.IO) {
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
        (if (only == null) pm.getInstalledPackages(PackageManager.MATCH_DISABLED_COMPONENTS)
            else only.mapNotNull { runCatching { pm.getPackageInfo(it, PackageManager.MATCH_DISABLED_COMPONENTS) }.getOrNull() }).mapNotNull { p ->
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
                launch, p.packageName in prot || (sys && (persistent || Debloat.known[p.packageName]?.never == true)),
                usage && !sys && launch && p.packageName != c.packageName && now - maxOf(last ?: 0, p.firstInstallTime) > limit,
                p.packageName in boot, ai.sourceDir.orEmpty(),
                sys && !persistent && p.packageName !in prot && allowed(p.packageName, ai.uid, launch),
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

    /** Removes a system app for this user only. The data is kept and [reinstall] brings it back. */
    suspend fun removeSystem(app: AppRow): Outcome {
        val title = tr(S.remove_system_app, app.label)
        if (!app.removable || app.protectedApp) return Outcome(title, Status.UNSUPPORTED, tr(S.essential_system_app_protected))
        val alive = vitals()
        // Remembered first, so it can always be found again.
        val r = shell(app, title) { Core.prefs.set(Prefs.REMOVED, Core.prefs.get(Prefs.REMOVED) + "${app.pkg}|${app.label}"); Shell.exec("pm", "uninstall", "-k", "--user", "0", app.pkg) }
        val gone = !installed(app.pkg)
        if (!gone) forget(app.pkg)
        else if (alive.isNotEmpty()) {
            // A part Android depends on makes these restart within moments. Then it goes back at once.
            kotlinx.coroutines.delay(2000)
            if (!vitals().containsAll(alive)) {
                Shell.exec("cmd", "package", "install-existing", "--user", "0", app.pkg)
                val back = installed(app.pkg)
                if (back) forget(app.pkg)
                return finish(Outcome(title, Status.FAILED, tr(if (back) S.broke_and_back else S.broke_not_back)), title, false)
            }
        }
        return finish(r, title, gone)
    }

    suspend fun reinstall(app: RemovedApp): Outcome {
        val title = tr(S.reinstall_app, app.label)
        if (!Shell.ready) return Outcome(title, Status.NEEDS_ACCESS, tr(S.requires, Access.SHELL.title), Access.SHELL)
        val x = Shell.exec("cmd", "package", "install-existing", "--user", "0", app.pkg)
        val back = installed(app.pkg)
        if (back) forget(app.pkg)
        return finish(Outcome(title, Status.FAILED, x.out.take(200)), title, back)
    }

    /** Process ids of the parts of Android that must never restart. */
    private suspend fun vitals(): Set<String> = if (!Shell.ready) emptySet()
        else listOf("system_server", "com.android.systemui", "com.android.phone").mapNotNull { p -> Shell.exec("pidof", p).out.trim().takeIf { it.isNotEmpty() && it.all { c -> c.isDigit() } } }.toSet()

    private suspend fun shell(app: AppRow, title: String, run: suspend () -> ShellResult): Outcome =
        if (!Shell.ready) Outcome(title, Status.NEEDS_ACCESS, tr(S.requires, Access.SHELL.title), Access.SHELL) else Outcome(title, Status.FAILED, run().out.take(200))

    /** What the package manager says afterwards decides, not the answer of the command. */
    private suspend fun finish(r: Outcome, title: String, ok: Boolean): Outcome {
        if (r.status == Status.NEEDS_ACCESS) return r
        val o = if (ok) Outcome(title, Status.DONE) else r
        Core.db.dao().add(Tx(time = System.currentTimeMillis(), source = tr(S.apps), knob = title, oldValue = null, newValue = 1, status = o.status.name, detail = o.detail, access = Access.SHELL.title))
        return o
    }

    private fun installed(pkg: String) = runCatching { pm.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_INSTALLED != 0 }.getOrDefault(false)

    private suspend fun forget(pkg: String) = Core.prefs.set(Prefs.REMOVED, Core.prefs.get(Prefs.REMOVED).filterNot { it.substringBefore('|') == pkg }.toSet())

    /** Removed system apps, also the ones another tool removed. */
    suspend fun removed(): List<RemovedApp> = withContext(Dispatchers.IO) {
        val found = runCatching { pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES) }.getOrDefault(emptyList())
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM != 0 && it.flags and ApplicationInfo.FLAG_INSTALLED == 0 }.map { RemovedApp(it.packageName, it.loadLabel(pm).toString()) }
        val own = Core.prefs.get(Prefs.REMOVED).map { RemovedApp(it.substringBefore('|'), it.substringAfter('|')) }.filter { !installed(it.pkg) }
        (own + found).distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
    }

    val isAtLeastR get() = Build.VERSION.SDK_INT >= 30
}
