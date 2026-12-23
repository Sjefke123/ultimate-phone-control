package com.ultimate.phonecontrol.core

import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Runs on a real Android system and changes real settings. Shell commands run as uid 2000, the same user as Shizuku,
 * so everything that needs Shizuku is really executed. Every test compares the full state before and after.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class DeviceTest {
    private val ui get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val c: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val n = java.util.concurrent.atomic.AtomicInteger()

    private fun sh(cmd: String): Pair<Int, String> {
        val f = java.io.File(c.getExternalFilesDir(null), "cmd${n.incrementAndGet() % 20}.sh").apply { writeText("$cmd\necho \"\n__rc\$?\"\n") }
        val out = ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("sh ${f.path}")).bufferedReader().readText()
        if ("__rc0" !in out) say("SHELL $cmd -> $out")
        return (out.substringAfterLast("__rc", "-1").trim().toIntOrNull() ?: -1) to out.substringBeforeLast("__rc").trim()
    }

    private var dieAfter: String? = null
        set(v) { field = v; if (v == null) dead = false }
    private var dead = false

    private val shell = object : IShellService.Stub() {
        override fun destroy() = Unit
        override fun exec(cmd: Array<String>): String = if (dead) "-1\ngone" else sh(cmd.joinToString(" ") { Shell.quote(it) } + " 2>&1").let {
            // Simulates Shizuku stopping right after a command ran, before its answer arrived.
            if (dieAfter != null && dieAfter in cmd) dead = true
            if (dead) "-1\ngone" else "${it.first}\n${it.second}"
        }
    }

    private fun useShell(on: Boolean) {
        Shell::class.java.getDeclaredField("service").apply { isAccessible = true }.set(null, if (on) shell else null)
        @Suppress("UNCHECKED_CAST")
        (Shell::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(null) as MutableStateFlow<ShellState>).value =
            ShellState(shizukuInstalled = on, shizukuRunning = on, shizukuGranted = on)
    }

    private fun state(): Map<Knob, Int?> = runBlocking { Knob.entries.filter { SystemControl.unsupported(it) == null }.associateWith { SystemControl.read(it) } }
    private fun say(s: String) { Log.i("DeviceTest", s) }

    @Before fun setUp() {
        val p = c.packageName
        listOf("pm grant $p android.permission.WRITE_SECURE_SETTINGS", "appops set $p WRITE_SETTINGS allow", "appops set $p GET_USAGE_STATS allow",
            "appops set $p MANAGE_EXTERNAL_STORAGE allow", "cmd notification allow_dnd $p", "cmd battery unplug", "dumpsys battery unplug").forEach { sh(it) }
        if (runCatching { Core.app }.isFailure) Core.init(c)
        useShell(true)
        runBlocking { Recovery.await(); PresetEngine.restore() }
    }

    @After fun tearDown() { useShell(true); runBlocking { PresetEngine.restore() } }

    /** Optional: -e knobs A,B limits the test to these settings. */
    private val only = InstrumentationRegistry.getArguments().getString("knobs")?.split(',')

    @Test fun a_readsEverySetting() {
        val with = state()
        useShell(false)
        val without = state()
        with.forEach { (k, v) -> say("READ ${k.name} shell=${v?.let { k.format(it) }} app=${without[k]?.let { x -> k.format(x) }}") }
        // Without the shell a value is either right or unknown, never made up.
        without.forEach { (k, v) -> if (v != null) assertEquals(k.name, with[k], v) }
    }

    @Test fun b_unreadableIsNeverChanged() = runBlocking {
        useShell(false)
        val hidden = Knob.entries.filter { SystemControl.unsupported(it) == null && it != Knob.FIXED_PERFORMANCE && SystemControl.read(it) == null }
        hidden.forEach { k -> assertEquals(k.name, Status.NEEDS_ACCESS, PresetEngine.applyOne(k, k.range.last()).status) }
    }

    @Test fun c_everySettingGoesBackExactly() = runBlocking {
        val bad = mutableListOf<String>()
        for (k in Knob.entries.filter { SystemControl.unsupported(it) == null && it != Knob.RESTRICT_UNUSED && (only == null || it.name in only) }) {
            val before = SystemControl.read(k)
            val v = k.range.firstOrNull { before == null || !SystemControl.same(k, before, it) } ?: continue
            val r = PresetEngine.applyOne(k, v)
            val mid = SystemControl.read(k)
            PresetEngine.restore()
            val after = SystemControl.read(k)
            say("SET ${k.name} $before -> $v: ${r.status} ${r.detail} | now $mid | back $after")
            if (r.status == Status.DONE && k != Knob.FIXED_PERFORMANCE && (mid == null || !SystemControl.same(k, mid, v))) bad += "${k.name} says done but is $mid"
            if (after != before) bad += "${k.name} was $before, is $after"
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun d_everyPresetGoesBackExactly() = runBlocking {
        val before = state()
        val bad = mutableListOf<String>()
        for (p in Presets.all.filter { it.group == PresetGroup.PROFILE || it.group == PresetGroup.BATTERY }) {
            val r = PresetEngine.apply(p)
            say("PRESET ${p.name}: " + r.groupingBy { it.status }.eachCount() + r.filter { it.status == Status.FAILED }.joinToString { " FAILED ${it.label}: ${it.detail}" })
            PresetEngine.restore()
            val after = state()
            before.forEach { (k, v) -> if (after[k] != v) bad += "${p.name}: ${k.name} was $v, is ${after[k]}" }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun e_gameOnTopOfPreset() = runBlocking {
        val before = state()
        PresetEngine.apply(PresetEngine.find("p_saver")!!)
        val saver = state()
        PresetEngine.push(PresetEngine.GAME + "x", PresetEngine.find("p_gaming")!!)
        assertTrue(PresetEngine.layerOwners().any { it.startsWith(PresetEngine.GAME) })
        PresetEngine.pop(PresetEngine.GAME + "x")
        assertEquals(saver, state())
        PresetEngine.restore()
        assertEquals(before, state())
    }

    @Test fun f_crashDuringGameIsRolledBack() = runBlocking {
        val before = state()
        PresetEngine.push(PresetEngine.GAME + "x", PresetEngine.find("p_gaming")!!)
        // What the app does at its next start.
        PresetEngine.recover()
        assertEquals(before, state())
        assertEquals(emptySet<String>(), PresetEngine.layerOwners())
    }

    @Test fun g_restartWithoutShizukuRestoresLater() = runBlocking {
        val before = state()
        PresetEngine.push(PresetEngine.GAME + "x", PresetEngine.find("p_ultra")!!)
        useShell(false)
        PresetEngine.recover()
        say("WAITING ${Core.prefs.get(Prefs.RETRY)}")
        useShell(true)
        PresetEngine.retry()
        assertEquals(before, state())
        assertEquals(emptySet<String>(), Core.prefs.get(Prefs.RETRY))
    }

    @Test fun g2_shizukuStopsHalfway() = runBlocking {
        val before = state()
        dieAfter = "yes"
        val r = PresetEngine.applyOne(Knob.DARK, if (before[Knob.DARK] == 2) 1 else 2)
        assertEquals(Status.FAILED, r.status)
        dieAfter = null
        PresetEngine.restore()
        assertEquals(before, state())
    }

    @Test fun h_usagePerApp() = runBlocking {
        val apps = Drain.apps()
        apps.take(5).forEach { say("DRAIN $it") }
        say("POWER ${Shell.exec("sh", "-c", if (Build.VERSION.SDK_INT >= 31) "dumpsys batterystats --usage | head -30" else "dumpsys batterystats --charged | grep -A 20 'Estimated power use'").out}")
        say("WAKE ${Shell.exec("sh", "-c", "dumpsys alarm | grep ' wakeups' | head -8").out}")
        // The formats of this Android version are understood.
        assertTrue("power", Drain.parsePower(Shell.exec("sh", "-c", if (Build.VERSION.SDK_INT >= 31) "dumpsys batterystats --usage" else "dumpsys batterystats --charged").out).isNotEmpty())
        assertTrue("wakeups", Drain.parseWakeups(Shell.exec("sh", "-c", "dumpsys alarm | grep ' wakeups'").out).isNotEmpty())
        assertTrue(apps.none { it.pkg == "com.android.settings" })
    }

    @Test fun i_limitOneApp() = runBlocking {
        val pkg = AppsRepo.load().first { !it.system && it.pkg != c.packageName && !it.protectedApp }.pkg
        val before = sh("cmd appops get $pkg RUN_ANY_IN_BACKGROUND; am get-standby-bucket $pkg").second
        assertEquals(Status.DONE, Drain.limit(pkg, pkg, true).status)
        say("LIMIT $pkg $before => ${sh("cmd appops get $pkg RUN_ANY_IN_BACKGROUND; am get-standby-bucket $pkg").second}")
        assertEquals(Status.DONE, Drain.limit(pkg, pkg, false).status)
        val after = sh("cmd appops get $pkg RUN_ANY_IN_BACKGROUND; am get-standby-bucket $pkg").second
        assertTrue(after, "ignore" !in after)
    }

    @Test fun l_memoryAndSuggestions() = runBlocking {
        val m = Memory.apps()!!
        say("MEMORY " + m.take(8).joinToString { "${it.label} ${it.bytes.asBytes()}" })
        assertTrue(m.size > 3 && m.all { it.bytes > 0 })
        val o = Memory.closeBackground()
        say("CLOSE $o"); assertEquals(Status.DONE, o.status)
        val s = Debloat.suggestions()
        say("SUGGEST " + s.joinToString { "${it.app.pkg}=${it.known.level}" })
        assertTrue(s.none { it.known.level < 9 && (it.app.protectedApp || !it.app.removable) })
        DebloatProfile.entries.forEach { p -> val x = s.filter { p.takes(it.known) }; say("PROFILE ${p.name} ${x.size}: ${x.joinToString { it.app.label }} | ${Debloat.check(x.map { it.app.pkg }.toSet(), s.map { it.app })}") }
        say("ALARM CHECK ${Debloat.check(setOf("com.android.deskclock"), s.map { it.app })}")
    }

    @Test fun k_removeAndReinstallSystemApp() = runBlocking {
        val all = AppsRepo.load()
        say("REMOVABLE " + all.filter { it.removable }.joinToString { it.pkg })
        say("KEPT " + all.filter { it.system && !it.removable }.joinToString { it.pkg })
        assertTrue(all.none { it.removable && (it.protectedApp || it.pkg == "com.android.systemui" || it.pkg == "com.android.settings" || it.pkg == "com.android.phone") })
        assertTrue(all.none { it.removable && !it.launchable && it.pkg !in Debloat.known })
        val blocked = AppsRepo.removeSystem(all.first { it.pkg == "com.android.settings" })
        assertEquals(Status.UNSUPPORTED, blocked.status)
        val app = all.first { it.pkg == "com.android.deskclock" || it.pkg == "com.android.calendar" }
        assertEquals(Status.DONE, AppsRepo.removeSystem(app).status)
        assertTrue(AppsRepo.load().none { it.pkg == app.pkg })
        val gone = AppsRepo.removed().first { it.pkg == app.pkg }
        // Also found without our own list.
        Core.prefs.set(Prefs.REMOVED, emptySet())
        say("FOUND WITHOUT LIST ${AppsRepo.removed().any { it.pkg == app.pkg }}")
        assertEquals(Status.DONE, AppsRepo.reinstall(gone).status)
        assertTrue(AppsRepo.load().any { it.pkg == app.pkg && it.enabled })
        assertTrue(AppsRepo.removed().none { it.pkg == app.pkg })
    }

    @Test fun j_everyChangeIsLogged() = runBlocking {
        PresetEngine.applyOne(Knob.TIMEOUT, 60)
        assertNotNull(Core.db.dao().transactions().first().firstOrNull { it.knob == Knob.TIMEOUT.name })
    }
}
