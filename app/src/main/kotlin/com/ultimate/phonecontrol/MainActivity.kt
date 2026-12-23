package com.ultimate.phonecontrol

import com.ultimate.phonecontrol.core.R.string as S
import com.ultimate.phonecontrol.core.tr
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.ultimate.phonecontrol.apps.DebloatScreen
import com.ultimate.phonecontrol.apps.AppDetailScreen
import com.ultimate.phonecontrol.apps.AppsScreen
import com.ultimate.phonecontrol.automation.AutomationScreen
import com.ultimate.phonecontrol.backup.BackupScreen
import com.ultimate.phonecontrol.battery.*
import com.ultimate.phonecontrol.cleaner.CleanerScreen
import com.ultimate.phonecontrol.cleaner.CleanupsScreen
import com.ultimate.phonecontrol.core.Automation
import com.ultimate.phonecontrol.core.Core
import com.ultimate.phonecontrol.core.Errors
import com.ultimate.phonecontrol.core.Prefs
import com.ultimate.phonecontrol.core.PresetGroup
import com.ultimate.phonecontrol.dashboard.HomeScreen
import com.ultimate.phonecontrol.dashboard.MoreScreen
import com.ultimate.phonecontrol.design.*
import com.ultimate.phonecontrol.diagnostics.*
import com.ultimate.phonecontrol.gaming.GameService
import com.ultimate.phonecontrol.gaming.GamingScreen
import com.ultimate.phonecontrol.gaming.LatencyScreen
import com.ultimate.phonecontrol.optimizer.OptimizeHero
import com.ultimate.phonecontrol.optimizer.ReportsScreen
import com.ultimate.phonecontrol.optimizer.ResultScreen
import com.ultimate.phonecontrol.performance.*
import com.ultimate.phonecontrol.settings.SettingsScreen
import com.ultimate.phonecontrol.themes.ThemesScreen
import com.ultimate.phonecontrol.tools.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class App : Application() {
    /** The user left the app: hand memory back, so game detection stays small in the background. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) { android.database.sqlite.SQLiteDatabase.releaseMemory(); Runtime.getRuntime().gc() }
    }

    override fun onCreate() {
        super.onCreate()
        // The Shizuku helper process loads this class too; nothing needs to start there.
        val crash = getSharedPreferences("crash", Context.MODE_PRIVATE)
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            crash.edit().putInt("n", crash.getInt("n", 0) + 1).commit()
            runCatching { Errors.log(tr(S.crash), e) }
            old?.uncaughtException(t, e)
        }
        Core.init(this)
        Automation.widgetInUse = { StatusWidget.inUse(this) }
        Automation.refreshWidget = { StatusWidget.refresh(this) }
        Core.scope.launch { Automation.schedule(this@App, now = false) }
    }
}

/** All decorative motion rests when nobody touches the display. */
private const val IDLE_MS = 15_000L

class MainActivity : ComponentActivity() {
    private val route = MutableStateFlow<String?>(null)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        if (b == null) route.value = intent.getStringExtra("route")
        val crash = getSharedPreferences("crash", MODE_PRIVATE)
        // After two crashes in a row the app starts without animations and custom background.
        val safe = crash.getInt("n", 0) >= 2
        setContent {
            LaunchedEffect(Unit) { GameService.resume(this@MainActivity); StatusWidget.refresh(this@MainActivity); delay(8000); crash.edit().putInt("n", 0).apply() }
            val bg by Core.prefs.flow(Prefs.BACKGROUND).collectAsStateWithLifecycle("AMOLED")
            val accent by Core.prefs.flow(Prefs.ACCENT).collectAsStateWithLifecycle("EMERALD")
            val motion by Core.prefs.flow(Prefs.MOTION).collectAsStateWithLifecycle(true)
            val wall by Core.prefs.flow(Prefs.WALLPAPER).collectAsStateWithLifecycle("")
            val go by route.collectAsStateWithLifecycle()
            val saver = remember(rememberResumeTick()) { getSystemService(PowerManager::class.java).isPowerSaveMode }
            UpcTheme(Accent.entries.find { it.name == accent } ?: Accent.EMERALD) {
                var touched by remember { mutableIntStateOf(0) }
                val idle by produceState(false, touched, go) { value = false; delay(IDLE_MS); value = true }
                Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); if (idle || touched == 0) touched++ } } }) {
                    val moving = motion && !saver && !safe && !idle
                    AnimatedBackdrop(if (safe) Backdrop.MINIMAL else Backdrop.entries.find { it.name == bg } ?: Backdrop.AMOLED, moving, wall)
                    CompositionLocalProvider(LocalMotion provides moving) { Root(go) { route.compareAndSet(go, null) } }
                }
            }
        }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); route.value = i.getStringExtra("route") }
}

private val tabs = listOf(Triple("home", tr(S.home), Icons.Rounded.Home), Triple("cleaner", tr(S.cleaner), Icons.Rounded.CleaningServices), Triple("apps", tr(S.apps), Icons.Rounded.Apps),
    Triple("gaming", tr(S.gaming), Icons.Rounded.SportsEsports), Triple("more", tr(S.all), Icons.Rounded.GridView))
private val routes = tabs.map { it.first }.toSet() + setOf("result", "reports", "presets", "performance", "redmagic", "benchmark", "latency", "battery", "savings", "drain", "debloat", "cleanups", "settings", "automation", "history", "advanced",
    "permissions", "backup", "themes", "diagnostics", "hardware", "privacy", "network", "files", "screenshots", "clipboard", "qr", "quick")

@Composable
private fun Root(go: String?, consumed: () -> Unit) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val here = entry?.destination?.route
    fun open(r: String) {
        if (tabs.any { it.first == r }) nav.navigate(r) { popUpTo(nav.graph.findStartDestination().id); launchSingleTop = true }
        else nav.navigate(r) { launchSingleTop = true }
    }
    // Other apps can open this activity: only allow known screens.
    // The navigation graph only exists after the first layout, so wait for the start screen.
    LaunchedEffect(go, here != null) { if (go != null && here != null) { if (go in routes) open(go); consumed() } }
    CompositionLocalProvider(LocalNav provides { open(it) }, LocalBack provides { nav.popBackStack() }) {
        Scaffold(containerColor = Color.Transparent, contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0), bottomBar = {
            NavigationBar(containerColor = Color(0xF2050807)) {
                tabs.forEach { (r, t, i) ->
                    val on = here == r || (r == "more" && tabs.none { it.first == here } && here != null)
                    NavigationBarItem(on, { open(r) }, { Icon(i, null) }, label = { Text(t, maxLines = 1) }, colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = LocalAccent.current.main, selectedTextColor = LocalAccent.current.main, indicatorColor = LocalAccent.current.main.copy(alpha = .14f), unselectedIconColor = Neon.dim, unselectedTextColor = Neon.dim))
                }
            }
        }) { p ->
            NavHost(nav, "home", Modifier.padding(p), enterTransition = { fadeIn() + slideInVertically { it / 24 } }, exitTransition = { fadeOut() }) {
                composable("home") { HomeScreen { OptimizeHero() } }
                composable("cleaner") { CleanerScreen() }
                composable("apps") { AppsScreen() }
                composable("app/{pkg}") { AppDetailScreen(it.arguments?.getString("pkg").orEmpty()) }
                composable("gaming") { GamingScreen() }
                composable("more") { MoreScreen() }
                composable("result") { ResultScreen() }
                composable("reports") { ReportsScreen() }
                composable("presets") { PresetsScreen() }
                composable("presets/{g}") { e -> PresetsScreen(PresetGroup.entries.find { it.name == e.arguments?.getString("g") }) }
                composable("performance") { PerformanceScreen() }
                composable("redmagic") { RedMagicScreen() }
                composable("benchmark") { BenchmarkScreen() }
                composable("latency") { LatencyScreen() }
                composable("battery") { BatteryScreen() }
                composable("savings") { SavingsScreen() }
                composable("debloat") { DebloatScreen() }
                composable("drain") { DrainScreen() }
                composable("settings") { SettingsScreen() }
                composable("automation") { AutomationScreen() }
                composable("history") { HistoryScreen() }
                composable("advanced") { AdvancedScreen() }
                composable("permissions") { PermissionsScreen() }
                composable("backup") { BackupScreen() }
                composable("themes") { ThemesScreen() }
                composable("diagnostics") { val on by GameService.watching.collectAsStateWithLifecycle(); DiagnosticsScreen(on) }
                composable("cleanups") { CleanupsScreen() }
                composable("hardware") { HardwareScreen() }
                composable("privacy") { PrivacyScreen() }
                composable("network") { NetworkScreen() }
                composable("files") { FilesScreen() }
                composable("screenshots") { ScreenshotsScreen() }
                composable("clipboard") { ClipboardScreen() }
                composable("qr") { QrScreen() }
                composable("quick") { QuickScreen() }
            }
        }
    }
}
