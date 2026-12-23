package com.ultimate.phonecontrol.core

import android.app.Application
import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule as JRule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 30, 34], application = Application::class)
class CoreTest {
    @get:JRule val tmp = TemporaryFolder()
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    @Before fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        if (!androidx.work.WorkManager.isInitialized()) androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
        if (!ready) { Core.init(ApplicationProvider.getApplicationContext<Context>()); ready = true } else Core.init(ApplicationProvider.getApplicationContext()) }
    companion object { private var ready = false }

    private fun f(path: String, text: String = "x", age: Long = 0) = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText(text); setLastModified(now - age * day) }
    private fun scan() = runBlocking { Cleaner(tmp.root, now).scan(1) }

    @Test fun `personal files are never preselected`() {
        f("DCIM/photo.jpg", "a".repeat(70_000), 900); f("DCIM/copy.jpg", "a".repeat(70_000), 10)
        f("Download/old.pdf", age = 200); f("Download/app.apk"); f("Documents/large.zip", "z".repeat(1_100_000))
        f("Muziek/cache/tmp.bin"); f("Download/half.crdownload", age = 30); f("Download/nieuw.tmp", age = 1)
        val r = scan()
        assertEquals(setOf("tmp.bin", "half.crdownload"), r.safeItems.map { it.file.name }.toSet())
        assertEquals(listOf("copy.jpg"), r.items[Junk.DUPLICATE]!!.map { it.file.name })
        assertEquals("app.apk", r.items[Junk.APK]!!.single().file.name)
        assertEquals("large.zip", r.items[Junk.LARGE]!!.single().file.name)
        assertTrue(r.items[Junk.OLD_DOWNLOAD]!!.any { it.file.name == "old.pdf" })
        assertEquals("photo.jpg", r.items[Junk.OLD_MEDIA]!!.single().file.name)
    }

    @Test fun `app and top-level folders stay, nested empty folders go`() {
        f("Android/data/x/cache/a.tmp", age = 99); File(tmp.root, "Pictures").mkdirs(); File(tmp.root, "Old/a/b").mkdirs()
        val r = scan()
        assertEquals(setOf("a", "b"), r.items[Junk.EMPTY]!!.map { it.file.name }.toSet())
        val d = runBlocking { Cleaner(tmp.root, now).delete(r.safeItems) }
        assertEquals(2, d.deleted)
        assertTrue(File(tmp.root, "Pictures").exists() && File(tmp.root, "Old").exists() && File(tmp.root, "Android/data/x/cache/a.tmp").exists())
    }

    @Test fun `changed files and paths outside storage are not deleted`() {
        val a = f("x/cache/a"); val r = scan(); a.writeText("intussen veranderd")
        val outside = File.createTempFile("buiten", ".txt")
        val d = runBlocking { Cleaner(tmp.root, now).delete(r.safeItems + JunkItem(outside, outside.length(), outside.lastModified())) }
        assertEquals(0, d.deleted); assertTrue(a.exists() && outside.exists()); outside.delete()
    }

    @Test fun `symlinks are not followed`() {
        val doel = File.createTempFile("doel", ".tmp").apply { setLastModified(now - 99 * day) }
        File(tmp.root, "cache").mkdirs(); java.nio.file.Files.createSymbolicLink(File(tmp.root, "cache/link.tmp").toPath(), doel.toPath())
        assertTrue(scan().safeItems.isEmpty()); doel.delete()
    }

    @Test fun `preset apply, transactions and restore`() = runBlocking {
        ShadowSettings.setCanDrawOverlays(false)
        org.robolectric.Shadows.shadowOf(Core.app as Application)
        ShadowSettings.ShadowSystem.reset()
        val cr = Core.app.contentResolver
        Settings.System.putInt(cr, Settings.System.SCREEN_OFF_TIMEOUT, 120_000)
        assertEquals(120, SystemControl.read(Knob.TIMEOUT))
        val p = Preset("t", "Test", "", PresetGroup.CUSTOM, mapOf(Knob.SYNC to (1 - SystemControl.read(Knob.SYNC)!!), Knob.REFRESH to 144))
        val old = SystemControl.read(Knob.SYNC)!!
        val r = PresetEngine.apply(p)
        assertEquals(Status.DONE, r[0].status); assertNotEquals(Status.DONE, r[1].status)
        val tx = Core.db.dao().transactions().first().first { it.knob == "SYNC" }
        assertEquals(old, tx.oldValue)
        PresetEngine.restore()
        assertEquals(old, SystemControl.read(Knob.SYNC)); assertEquals("{}", Core.prefs.get(Prefs.BASELINE)); assertEquals("[]", Core.prefs.get(Prefs.LAYERS))
    }

    private fun secure() {
        org.robolectric.Shadows.shadowOf(Core.app as Application).grantPermissions(android.Manifest.permission.WRITE_SECURE_SETTINGS)
        val cr = Core.app.contentResolver
        for (k in listOf("wifi_scan_always_enabled", "ble_scan_always_enabled", "mobile_data_always_on")) Settings.Global.putString(cr, k, "1")
        Settings.Secure.putString(cr, "doze_always_on", "1")
        runBlocking { PresetEngine.restore(); Core.prefs.set(Prefs.BASELINE, "{}") }
        for (k in listOf("wifi_scan_always_enabled", "ble_scan_always_enabled", "mobile_data_always_on")) Settings.Global.putString(cr, k, "1")
        Settings.Secure.putString(cr, "doze_always_on", "1")
    }
    private fun v(k: Knob) = runBlocking { SystemControl.read(k) }
    private fun p(id: String, vararg v: Pair<Knob, Int>) = Preset(id, id, "", PresetGroup.CUSTOM, mapOf(*v))

    @Test fun `another preset puts back what the previous one changed`() = runBlocking {
        secure()
        PresetEngine.apply(p("a", Knob.WIFI_SCAN to 0, Knob.AOD to 0)); assertEquals(0, v(Knob.WIFI_SCAN)); assertEquals(0, v(Knob.AOD))
        PresetEngine.apply(p("b", Knob.AOD to 0, Knob.BLE_SCAN to 0))
        assertEquals(1, v(Knob.WIFI_SCAN)); assertEquals(0, v(Knob.AOD)); assertEquals(0, v(Knob.BLE_SCAN))
        assertEquals(setOf(Knob.AOD, Knob.BLE_SCAN), PresetEngine.changed.first().keys)
        PresetEngine.restore(); assertEquals(1, v(Knob.AOD)); assertEquals(1, v(Knob.BLE_SCAN)); assertTrue(PresetEngine.changed.first().isEmpty())
    }

    @Test fun `a game gives back exactly the preset that was active`() = runBlocking {
        secure()
        PresetEngine.apply(p("saver", Knob.WIFI_SCAN to 0, Knob.AOD to 0))
        PresetEngine.push("game:x", p("g", Knob.WIFI_SCAN to 1, Knob.BLE_SCAN to 0))
        assertEquals(1, v(Knob.WIFI_SCAN)); assertEquals("g", Core.prefs.get(Prefs.ACTIVE_PRESET).ifEmpty { "g" })
        PresetEngine.pop("game:x")
        assertEquals(0, v(Knob.WIFI_SCAN)); assertEquals(1, v(Knob.BLE_SCAN)); assertEquals(0, v(Knob.AOD)); assertEquals("saver", Core.prefs.get(Prefs.ACTIVE_PRESET))
        PresetEngine.restore(); assertEquals(1, v(Knob.WIFI_SCAN)); assertEquals(1, v(Knob.AOD))
    }

    @Test fun `layers may end in any order`() = runBlocking {
        secure()
        PresetEngine.push("auto", p("low", Knob.WIFI_SCAN to 0, Knob.AOD to 0))
        PresetEngine.push("game:x", p("g", Knob.WIFI_SCAN to 1, Knob.AOD to 1, Knob.BLE_SCAN to 0))
        PresetEngine.pop("auto") // the game still holds these settings
        assertEquals(1, v(Knob.WIFI_SCAN)); assertEquals(0, v(Knob.BLE_SCAN))
        PresetEngine.pop("game:x")
        assertEquals(1, v(Knob.WIFI_SCAN)); assertEquals(1, v(Knob.AOD)); assertEquals(1, v(Knob.BLE_SCAN)); assertEquals("", Core.prefs.get(Prefs.ACTIVE_PRESET))
    }

    @Test fun `interrupted change and dead game session are undone after a restart`() = runBlocking {
        secure()
        PresetEngine.push("game:x", p("g", Knob.BLE_SCAN to 0))
        // The process died after the first write of a preset, before the result was stored.
        Core.prefs.set(Prefs.JOURNAL, """{"source":"x","old":{"WIFI_SCAN":1,"AOD":1}}""")
        SystemControl.apply(Knob.WIFI_SCAN, 0)
        assertEquals(2, PresetEngine.recover())
        assertEquals(1, v(Knob.WIFI_SCAN)); assertEquals(1, v(Knob.BLE_SCAN)); assertEquals("", Core.prefs.get(Prefs.JOURNAL)); assertEquals("[]", Core.prefs.get(Prefs.LAYERS))
    }

    @Test fun `battery profiles never raise what was already lower`() {
        val s = Presets.profiles[1]
        assertEquals(30, PresetEngine.tighten(s, emptyMap(), mapOf(Knob.TIMEOUT to 120, Knob.AUTO_BRIGHTNESS to 1, Knob.BRIGHTNESS to 10))[Knob.TIMEOUT])
        val t = PresetEngine.tighten(s, emptyMap(), mapOf(Knob.TIMEOUT to 15, Knob.AUTO_BRIGHTNESS to 0, Knob.BRIGHTNESS to 10))
        assertEquals(15, t[Knob.TIMEOUT]); assertEquals(10, t[Knob.BRIGHTNESS])
        assertEquals(100, PresetEngine.tighten(Presets.profiles[4], emptyMap(), mapOf(Knob.BRIGHTNESS to 10, Knob.AUTO_BRIGHTNESS to 0))[Knob.BRIGHTNESS])
    }

    @Test fun `checks are planned only when they can matter`() {
        fun n(r: Set<RuleType>, level: Int = 80, temp: Float = 30f, charging: Boolean = false, min: Int = 600, owner: String = "", hist: Boolean = false, night: Pair<Int, Int>? = null, due: Int? = null) =
            Automation.nextCheck(r, level, temp, charging, min, owner, hist, night = night, dueMin = due)
        assertNull(n(emptySet())); assertNull(n(setOf(RuleType.CHARGE_LIMIT)))
        assertEquals(90, n(setOf(RuleType.LOW_BATTERY))); assertEquals(15, n(setOf(RuleType.LOW_BATTERY), level = 25)); assertEquals(120, n(setOf(RuleType.LOW_BATTERY), charging = true))
        assertEquals(720, n(emptySet(), night = 1320 to 420)); assertEquals(30, n(emptySet(), min = 390, night = 1320 to 420)); assertEquals(900, n(emptySet(), min = 420, night = 1320 to 420))
        assertEquals(30, n(setOf(RuleType.BATTERY_HOT))); assertEquals(15, n(setOf(RuleType.BATTERY_HOT), temp = 38f)); assertEquals(60, n(emptySet(), hist = true)); assertEquals(5000, n(emptySet(), due = 5000))
        assertEquals(15, Automation.chargeCheck(20, 80, false)); assertEquals(3, Automation.chargeCheck(78, 80, false)); assertEquals(30, Automation.chargeCheck(85, 80, false))
    }

    @Test fun `drain per profile ignores charging and gaps`() {
        val h = 3_600_000L
        fun s(t: Long, l: Int, p: String, c: Boolean = false, u: Long = l * 70_000L) = BatterySample(t * h, l, 30f, -300, c, p, u)
        val d = Drain.perProfile(listOf(s(1, 90, "a"), s(2, 80, "a"), s(3, 70, "b"), s(4, 68, "b"), s(5, 90, "b", true), s(6, 88, "b"), s(7, 86, ""), s(20, 40, "")))
        assertEquals(listOf("b", "a"), d.map { it.preset }); assertEquals(2f, d[0].pctPerHour, .01f); assertEquals(10f, d[1].pctPerHour, .01f); assertEquals(700, d[1].mA)
        assertNull(Drain.saved(DrainRun(500f, 40f, 60), DrainRun(480f, 40f, 60))); assertEquals(30, Drain.saved(DrainRun(500f, 40f, 60), DrainRun(350f, 40f, 60)))
    }

    @Test fun `reads battery use, wakeups and network types`() {
        val out = "Battery Usage:\n  Estimated power use (mAh):\n    Capacity: 7000, Computed drain: 90\n    Global\n      screen: 40\n    UID u0a148: 12.5 fg: 3 ( cpu=1 )\n    UID 1000: 4.2 ( cpu=4 )\n\n  UID u0a148: 99"
        assertEquals(mapOf(10148 to 12.5f, 1000 to 4.2f), Drain.parsePower(out)); assertEquals(mapOf(10085 to 1.5f), Drain.parsePower("Estimated power use (mAh):\n    Uid u0a85: 1.5 ( cpu=1 )"))
        assertEquals(mapOf("com.a" to 7), Drain.parseWakeups("  u0a1:com.a +1m0s675ms running, 7 wakeups:\n    +54s349ms running, 0 wakeups, 7 alarms: 1000:android"))
        assertEquals((1L shl 12) or (1L shl 19), SystemControl.parseNetworks("LTE|NR")); assertNull(SystemControl.parseNetworks("LTE|7G")); assertNull(SystemControl.parseNetworks(""))
    }

    @Test fun `error history hides personal data and stays small`() {
        Errors.clear(); repeat(60) { Errors.add("T", "open /storage/emulated/0/My/secret.pdf by a@b.nl failed $it") }
        val l = Errors.list(); assertEquals(40, l.size); assertTrue(l.none { "secret" in it.message || "@" in it.message }); assertTrue(l.first().message.endsWith("59")); Errors.clear()
    }

    @Test fun `cleanup report lists what was deleted`() = runBlocking {
        f("x/cache/a", "abc"); val d = Cleaner(tmp.root, now).delete(scan().safeItems); d.save("T")
        val row = Core.db.dao().cleanups().first().first(); assertTrue(DeleteResult.items(row.json).any { it.first.endsWith("x/cache/a") && it.second == 3L }); assertEquals(d.deleted, row.deleted)
    }

    @Test fun `all presets are valid and unique`() {
        assertEquals(Presets.all.size, Presets.all.map { it.id }.toSet().size)
        for (p in Presets.all) for ((k, v) in p.values) assertTrue("${p.id} $k=$v", v in k.range)
        for (p in Presets.performance + Presets.redmagic.take(4) + Presets.profiles.takeLast(2)) assertNotEquals(p.id, 1, p.values[Knob.BATTERY_SAVER])
        assertTrue(Presets.battery.size >= 16)
        assertEquals(5, Presets.profiles.size); assertTrue(Presets.profiles.all { it.cost.isNotEmpty() }); assertEquals(Presets.all.size, Presets.all.map { it.name }.toSet().size)
    }

    @Test fun `import rejects nonsense and impossible values`() = runBlocking {
        assertTrue(runCatching { Backup.import("not json") }.isFailure)
        assertTrue(runCatching { Backup.import("""{"app":"something else","format":1}""") }.isFailure)
        val p = Preset.fromJson("""{"id":"c","name":"n","values":{"BRIGHTNESS":900,"TIMEOUT":30,"BESTAAT_NIET":1}}""")
        assertEquals(mapOf(Knob.TIMEOUT to 30), p.values)
        Core.prefs.set(Prefs.ACTIONS, OneClick.defaults)
        Backup.import("""{"app":"ultimate-phone-control","format":1,"SETTINGS":{"one_click_actions":["CLEAN_JUNK","TIMEOUT"],"accent":"ICE"}}""")
        assertEquals(setOf("TIMEOUT"), Core.prefs.get(Prefs.ACTIONS)); assertEquals("ICE", Core.prefs.get(Prefs.ACCENT))
        Backup.undoImport(); assertEquals(OneClick.defaults, Core.prefs.get(Prefs.ACTIONS))
    }

    @Test fun `reads frame times and layers`() {
        val vsync = 16_666_667L
        val out = "16666667\n" + (1..100L).joinToString("\n") { "${it * vsync}\t${it * vsync + if (it > 50) vsync else 0}\t${it * vsync}" } + "\n0\t${Long.MAX_VALUE}\t0"
        val s = Frames.stats(Frames.parse(out))!!
        assertEquals(59, s.fps); assertTrue(s.p99Ms > 16f)
        assertNull(Frames.stats(listOf(1, 2, 3)))
        assertEquals("SurfaceView[a.b/a.b.M](BLAST)#7", Frames.pickLayer("a.b/a.b.M#1\nRequestedLayerState{SurfaceView[a.b/a.b.M](BLAST)#7 parentId=5}\nc.d/x", "a.b"))
    }

    @Test fun `improvement only with separated measurements`() {
        fun b(x: Float) = Bench(x, x, x, x, x)
        assertTrue(Benchmark.compare(listOf(b(100f), b(104f), b(102f)), listOf(b(103f), b(105f), b(101f))).all { it.verdict == Verdict.NONE })
        assertTrue(Benchmark.compare(listOf(b(100f), b(101f), b(102f)), listOf(b(120f), b(121f), b(119f))).all { it.verdict == Verdict.BETTER })
    }

    @Test fun `profiles and time windows`() {
        assertEquals("redmagic", DeviceProfiles.match("nubia", "nubia", "NX799J").id); assertEquals("pixel", DeviceProfiles.match("Google", "google", "Pixel 9").id)
        assertEquals("poco", DeviceProfiles.match("Xiaomi", "POCO", "x").id); assertEquals("generic", DeviceProfiles.match("Nokia", "nokia", "x").id)
        assertTrue(Automation.inWindow(1400, 1320, 420) && Automation.inWindow(10, 1320, 420)); assertFalse(Automation.inWindow(600, 1320, 420))
        assertEquals(75, DeviceInfo.loadPercent(0, 0, 100, 25)); assertEquals("'a'\\''b'", Shell.quote("a'b"))
    }

    @Test fun `report survives saving`() {
        val r = Report(1, 80, 90, 1, 2, 3, 4, listOf(Finding("a", "b", "c", 2)), listOf(Outcome("x", Status.NEEDS_ACCESS, "y", Access.SHELL)))
        assertEquals(r, Report.fromJson(r.toJson()))
    }

    @Test fun memoryOutputIsParsed() {
        val m = Memory.parse("  RSS NAME\n 1000 com.a.b\n  500 com.a.b:push\n 9000 system_server\n  70 /vendor/bin/hw/android.hw\n")
        assertEquals(mapOf("com.a.b" to 1500L * 1024), m)
    }

    @Test fun vitalSystemAppsAreNeverRemovable() {
        listOf("com.android.systemui", "com.android.providers.media.module", "com.google.android.networkstack", "com.qualcomm.qti.ims", "com.android.wifi.resources", "com.android.se", "com.google.android.ext.services")
            .forEach { assertFalse(it, AppsRepo.removable(it, 10_050)) }
        assertFalse(AppsRepo.removable("com.example.sys", 1000))
        listOf("com.facebook.appmanager", "com.android.egg", "com.android.deskclock", "com.google.android.youtube").forEach { assertTrue(it, AppsRepo.removable(it, 10_050)) }
    }

    @Test fun systemAppListIsValid() {
        val k = Debloat.known
        assertTrue(k.size > 150)
        k.forEach { (p, v) -> assertTrue(p, v.level in setOf(0, 1, 2, 3, 8, 9) && v.what.isNotBlank() && v.lose.isNotBlank() && v.flags.all { it in "bgo" }) }
        // No profile ever takes something risky, the fan, Game Space or updates.
        DebloatProfile.entries.forEach { d -> k.filter { d.takes(it.value) }.forEach { (p, v) -> assertTrue(p, v.level in 1..3) } }
        listOf("cn.nubia.fan", "com.zte.linkspeedup", "androidzte", "cn.nubia.gamelauncher", "cn.nubia.systemupdate", "com.android.printspooler").forEach { assertTrue(it, k.getValue(it).level >= 8) }
        assertTrue(k.none { DebloatProfile.GAMING.takes(it.value) && 'g' in it.value.flags })
    }
}
