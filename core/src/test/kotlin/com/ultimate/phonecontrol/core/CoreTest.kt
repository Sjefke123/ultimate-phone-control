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

    @Before fun setUp() { if (!ready) { Core.init(ApplicationProvider.getApplicationContext<Context>()); ready = true } else Core.init(ApplicationProvider.getApplicationContext()) }
    companion object { private var ready = false }

    private fun f(path: String, text: String = "x", age: Long = 0) = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText(text); setLastModified(now - age * day) }
    private fun scan() = runBlocking { Cleaner(tmp.root, now).scan(1) }

    @Test fun `persoonlijke bestanden worden nooit voorgeselecteerd`() {
        f("DCIM/foto.jpg", "a".repeat(70_000), 900); f("DCIM/kopie.jpg", "a".repeat(70_000), 10)
        f("Download/oud.pdf", age = 200); f("Download/app.apk"); f("Documents/groot.zip", "z".repeat(1_100_000))
        f("Muziek/cache/tmp.bin"); f("Download/half.crdownload", age = 30); f("Download/nieuw.tmp", age = 1)
        val r = scan()
        assertEquals(setOf("tmp.bin", "half.crdownload"), r.safeItems.map { it.file.name }.toSet())
        assertEquals(listOf("kopie.jpg"), r.items[Junk.DUPLICATE]!!.map { it.file.name })
        assertEquals("app.apk", r.items[Junk.APK]!!.single().file.name)
        assertEquals("groot.zip", r.items[Junk.LARGE]!!.single().file.name)
        assertTrue(r.items[Junk.OLD_DOWNLOAD]!!.any { it.file.name == "oud.pdf" })
        assertEquals("foto.jpg", r.items[Junk.OLD_MEDIA]!!.single().file.name)
    }

    @Test fun `appmappen en hoofdmappen blijven staan, geneste lege mappen gaan weg`() {
        f("Android/data/x/cache/a.tmp", age = 99); File(tmp.root, "Pictures").mkdirs(); File(tmp.root, "Oud/a/b").mkdirs()
        val r = scan()
        assertEquals(setOf("a", "b"), r.items[Junk.EMPTY]!!.map { it.file.name }.toSet())
        val d = runBlocking { Cleaner(tmp.root, now).delete(r.safeItems) }
        assertEquals(2, d.deleted)
        assertTrue(File(tmp.root, "Pictures").exists() && File(tmp.root, "Oud").exists() && File(tmp.root, "Android/data/x/cache/a.tmp").exists())
    }

    @Test fun `gewijzigde bestanden en paden buiten de opslag worden niet verwijderd`() {
        val a = f("x/cache/a"); val r = scan(); a.writeText("intussen veranderd")
        val outside = File.createTempFile("buiten", ".txt")
        val d = runBlocking { Cleaner(tmp.root, now).delete(r.safeItems + JunkItem(outside, outside.length(), outside.lastModified())) }
        assertEquals(0, d.deleted); assertTrue(a.exists() && outside.exists()); outside.delete()
    }

    @Test fun `symlinks worden niet gevolgd`() {
        val doel = File.createTempFile("doel", ".tmp").apply { setLastModified(now - 99 * day) }
        File(tmp.root, "cache").mkdirs(); java.nio.file.Files.createSymbolicLink(File(tmp.root, "cache/link.tmp").toPath(), doel.toPath())
        assertTrue(scan().safeItems.isEmpty()); doel.delete()
    }

    @Test fun `preset toepassen, transacties en herstel`() = runBlocking {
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
        assertEquals(old, SystemControl.read(Knob.SYNC)); assertEquals("{}", Core.prefs.get(Prefs.BASELINE))
    }

    @Test fun `alle presets zijn geldig en uniek`() {
        assertEquals(Presets.all.size, Presets.all.map { it.id }.toSet().size)
        for (p in Presets.all) for ((k, v) in p.values) assertTrue("${p.id} $k=$v", v in k.range)
        for (p in Presets.performance + Presets.redmagic.take(4)) assertNotEquals(p.id, 1, p.values[Knob.BATTERY_SAVER])
        assertTrue(Presets.battery.size >= 16)
    }

    @Test fun `import weigert onzin en onmogelijke waarden`() = runBlocking {
        assertTrue(runCatching { Backup.import("geen json") }.isFailure)
        assertTrue(runCatching { Backup.import("""{"app":"iets anders","format":1}""") }.isFailure)
        val p = Preset.fromJson("""{"id":"c","name":"n","values":{"BRIGHTNESS":900,"TIMEOUT":30,"BESTAAT_NIET":1}}""")
        assertEquals(mapOf(Knob.TIMEOUT to 30), p.values)
        Core.prefs.set(Prefs.ACTIONS, OneClick.defaults)
        Backup.import("""{"app":"ultimate-phone-control","format":1,"SETTINGS":{"one_click_actions":["CLEAN_JUNK","TIMEOUT"],"accent":"ICE"}}""")
        assertEquals(setOf("TIMEOUT"), Core.prefs.get(Prefs.ACTIONS)); assertEquals("ICE", Core.prefs.get(Prefs.ACCENT))
        Backup.undoImport(); assertEquals(OneClick.defaults, Core.prefs.get(Prefs.ACTIONS))
    }

    @Test fun `beeldtijden en lagen lezen`() {
        val vsync = 16_666_667L
        val out = "16666667\n" + (1..100L).joinToString("\n") { "${it * vsync}\t${it * vsync + if (it > 50) vsync else 0}\t${it * vsync}" } + "\n0\t${Long.MAX_VALUE}\t0"
        val s = Frames.stats(Frames.parse(out))!!
        assertEquals(59, s.fps); assertTrue(s.p99Ms > 16f)
        assertNull(Frames.stats(listOf(1, 2, 3)))
        assertEquals("SurfaceView[a.b/a.b.M](BLAST)#7", Frames.pickLayer("a.b/a.b.M#1\nRequestedLayerState{SurfaceView[a.b/a.b.M](BLAST)#7 parentId=5}\nc.d/x", "a.b"))
    }

    @Test fun `verbetering alleen bij gescheiden metingen`() {
        fun b(x: Float) = Bench(x, x, x, x, x)
        assertTrue(Benchmark.compare(listOf(b(100f), b(104f), b(102f)), listOf(b(103f), b(105f), b(101f))).all { it.verdict == Verdict.NONE })
        assertTrue(Benchmark.compare(listOf(b(100f), b(101f), b(102f)), listOf(b(120f), b(121f), b(119f))).all { it.verdict == Verdict.BETTER })
    }

    @Test fun `profielen en tijdvensters`() {
        assertEquals("redmagic", DeviceProfiles.match("nubia", "nubia", "NX799J").id); assertEquals("pixel", DeviceProfiles.match("Google", "google", "Pixel 9").id)
        assertEquals("poco", DeviceProfiles.match("Xiaomi", "POCO", "x").id); assertEquals("generic", DeviceProfiles.match("Nokia", "nokia", "x").id)
        assertTrue(Automation.inWindow(1400, 1320, 420) && Automation.inWindow(10, 1320, 420)); assertFalse(Automation.inWindow(600, 1320, 420))
        assertEquals(75, DeviceInfo.loadPercent(0, 0, 100, 25)); assertEquals("'a'\\''b'", Shell.quote("a'b"))
    }

    @Test fun `rapport overleeft opslaan`() {
        val r = Report(1, 80, 90, 1, 2, 3, 4, listOf(Finding("a", "b", "c", 2)), listOf(Outcome("x", Status.NEEDS_ACCESS, "y", Access.SHELL)))
        assertEquals(r, Report.fromJson(r.toJson()))
    }
}
