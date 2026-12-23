package com.ultimate.phonecontrol.gaming

import com.ultimate.phonecontrol.core.R.string as S
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ultimate.phonecontrol.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class LiveSession(
    val pkg: String, val start: Long, val fps: FrameStats? = null, val tempC: Float = 0f, val ramPct: Int = 0, val level: Int = 0, val pingMs: Float? = null,
)

/**
 * Measures during a game. Works as little as possible: nothing at all while the display is off, a short check every few seconds while waiting for a game,
 * and once per second only if the overlay is visible.
 */
class GameService : Service() {
    companion object {
        private const val AWAY = 30_000L
        val live = MutableStateFlow<LiveSession?>(null)
        val watching = MutableStateFlow(false)
        private const val STOP = "stop"
        fun play(c: Context, pkg: String) = ContextCompat.startForegroundService(c, Intent(c, GameService::class.java).putExtra("pkg", pkg))
        fun watch(c: Context) = ContextCompat.startForegroundService(c, Intent(c, GameService::class.java).putExtra("watch", true))
        /** After a restart or update: only if the user turned detection on and usage access still exists. */
        suspend fun resume(c: Context) {
            if (!watching.value && Core.prefs.get(Prefs.GAME_WATCH) && Access.USAGE.granted())
                runCatching { watch(c) }.onFailure { Errors.log(tr(S.game_detection), it) }
        }
        fun stop(c: Context) { c.stopService(Intent(c, GameService::class.java)) }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var overlay: TextView? = null
    private var looping = false
    @Volatile private var requested: String? = null
    @Volatile private var watch = false

    // Current session
    private val frames = LinkedHashSet<Long>()
    private val ftimes = ArrayList<Float>()
    private val pings = ArrayList<Float>()
    private var startLevel = 0
    private var maxTemp = 0f
    private var maxRam = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == STOP) { Core.scope.launch { Core.prefs.set(Prefs.GAME_WATCH, false) }; stopSelf(); return START_NOT_STICKY }
        val shown = runCatching {
            ServiceCompat.startForeground(this, 1, note(tr(S.gaming_hub_is_active)),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        }.onFailure { Errors.log(tr(S.game_detection), it) }.isSuccess
        if (i == null || !shown) {
            // Android restarted the service after the app was killed: first put the settings of the interrupted game back.
            scope.launch {
                Recovery.await()
                if (shown && Core.prefs.get(Prefs.GAME_WATCH)) resumeWatching() else withContext(Dispatchers.Main) { if (!looping) stopSelf() }
            }
            return START_STICKY
        }
        i.getStringExtra("pkg")?.let { requested = it }
        if (i.getBooleanExtra("watch", false)) { watch = true; watching.value = true }
        startLoop()
        return START_STICKY
    }

    private fun startLoop() { if (!looping) { looping = true; scope.launch { loop() } } }

    private suspend fun resumeWatching() = withContext(Dispatchers.Main) { watch = true; watching.value = true; startLoop() }

    private fun note(text: String): Notification {
        val stop = PendingIntent.getService(this, 2, Intent(this, GameService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, Notify.SERVICE).setSmallIcon(com.ultimate.phonecontrol.core.R.drawable.ic_stat).setContentTitle(tr(S.gaming_hub))
            .setContentText(text).setOngoing(true).setContentIntent(Notify.open(this, "gaming")).addAction(0, tr(S.stop_2), stop).build()
    }

    private val screenOn = MutableStateFlow(true)
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { screenOn.value = i.action != Intent.ACTION_SCREEN_OFF }
    }

    override fun onCreate() {
        super.onCreate()
        screenOn.value = getSystemService(PowerManager::class.java).isInteractive
        ContextCompat.registerReceiver(this, screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private suspend fun loop() {
        var awaySince = 0L
        val power = getSystemService(PowerManager::class.java)
        while (scope.isActive) {
            val s = live.value
            if (s == null) {
                screenOn.first { it || requested != null } // no polling at all while the display is off
                val req = requested
                val found = req ?: if (watch) detect() else null
                requested = null
                if (found != null) { begin(found); awaySince = 0L; if (req != null) delay(1500) }
                else if (!watch) { stopSelf(); return }
                else delay(if (power.isPowerSaveMode) 10_000 else 5000)
                continue
            }
            // A session ends when another app is in front, or the display is off, for more than 30 seconds.
            if (!screenOn.value) {
                if (withTimeoutOrNull(AWAY) { screenOn.first { it } } == null) { finish(); if (!watch) { stopSelf(); return } }
                continue
            }
            measure(s)
            val now = SystemClock.elapsedRealtime()
            if (now - lastCheck >= 3000) {
                lastCheck = now
                val fg = lastForeground(s.start)
                awaySince = if (fg == null || fg == s.pkg || fg == packageName) 0L else if (awaySince == 0L) now else awaySince
                if (awaySince > 0 && now - awaySince > AWAY) { awaySince = 0L; finish(); if (!watch) { stopSelf(); return } }
            }
            delay(if (overlay != null) 1000 else 4000)
        }
    }
    private var lastCheck = 0L

    private var fgCache: String? = null
    private fun lastForeground(since: Long): String? {
        AppsRepo.foreground((System.currentTimeMillis() - since).coerceIn(5_000, 60_000))?.let { fgCache = it }
        return fgCache
    }

    private suspend fun detect(): String? {
        val fg = AppsRepo.foreground(15_000) ?: return null
        val e = Core.db.dao().games().first().find { it.pkg == fg }
        if (e != null) return fg.takeIf { !e.hidden }
        val ai = runCatching { packageManager.getApplicationInfo(fg, 0) }.getOrNull() ?: return null
        return fg.takeIf { ai.category == android.content.pm.ApplicationInfo.CATEGORY_GAME }
    }

    private suspend fun begin(pkg: String) {
        val e = Core.db.dao().games().first().find { it.pkg == pkg } ?: GameEntry(pkg)
        frames.clear(); ftimes.clear(); pings.clear(); maxTemp = 0f; maxRam = 0; lastPing = 0L
        fgCache = pkg; ping = e.ping
        startLevel = DeviceInfo.battery().level
        val extra = buildMap {
            if (e.dnd >= 0) put(Knob.DND, e.dnd)
            if (e.brightness > 0) { put(Knob.AUTO_BRIGHTNESS, 0); put(Knob.BRIGHTNESS, e.brightness) }
            if (e.timeoutSec > 0) put(Knob.TIMEOUT, e.timeoutSec)
        }
        // Saved as a layer: also restored after a crash, a killed service or a reboot.
        val p = if (e.presetId.isEmpty()) null else PresetEngine.find(e.presetId)
        if (p != null) PresetEngine.push(PresetEngine.GAME + pkg, p, extra)
        else if (extra.isNotEmpty()) PresetEngine.push(PresetEngine.GAME + pkg, "", tr(S.game_profile), extra)
        live.value = LiveSession(pkg, System.currentTimeMillis())
        if (e.overlay && Access.OVERLAY.granted()) withContext(Dispatchers.Main) { showOverlay() }
    }

    private var ping = false
    private var lastPing = 0L

    private suspend fun measure(s: LiveSession) {
        val b = DeviceInfo.battery()
        val ram = DeviceInfo.ramUsedPct()
        val new = Frames.sample(s.pkg).filter { frames.add(it) }
        val recent = frames.toList().takeLast(240)
        val st = if (new.isEmpty()) null else Frames.stats(recent.filter { it > recent.last() - 2_000_000_000L })
        if (new.size > 1 && ftimes.size < 400_000) new.sorted().zipWithNext { x, y -> (y - x) / 1e6f }.filterTo(ftimes) { it in 1f..500f }
        while (frames.size > 600) frames.remove(frames.first())
        // Network measurement keeps the radio awake, so only if the user wants it and at most every 30 seconds.
        val t = SystemClock.elapsedRealtime()
        val net = if (ping && (lastPing == 0L || t - lastPing > 30_000)) { lastPing = t; withContext(Dispatchers.IO) { NetProbe.rtt() }?.also { pings += it } } else s.pingMs
        maxTemp = maxOf(maxTemp, b.tempC); maxRam = maxOf(maxRam, ram)
        val now = s.copy(fps = st, tempC = b.tempC, ramPct = ram, level = b.level, pingMs = net)
        live.value = now
        if (overlay != null) withContext(Dispatchers.Main) {
            overlay?.text = listOfNotNull(st?.let { tr(S.fps_ms, it.avgMs, it.fps) }, "%.1f °C · %d%%".format(now.tempC, now.level),
                tr(S.ram, now.ramPct) + (net?.let { tr(S.ms_net, it) } ?: "")).joinToString("\n")
        }
    }

    /** Runs to the end even if the service is being stopped, so settings always go back. */
    private suspend fun finish() = withContext(NonCancellable) {
        val s = live.value ?: return@withContext
        live.value = null
        withContext(Dispatchers.Main) { hideOverlay() }
        val sorted = ftimes.sorted()
        val dur = System.currentTimeMillis() - s.start
        if (dur > 10_000) Core.db.dao().add(GameSession(pkg = s.pkg, start = s.start, durationMs = dur,
            batteryUsed = (startLevel - DeviceInfo.battery().level).coerceAtLeast(0), maxTempC = maxTemp,
            avgFps = if (sorted.size < 60) 0 else (1000 / sorted.average()).toInt(),
            low1Fps = if (sorted.size < 60) 0 else (1000 / sorted.takeLast((sorted.size / 100).coerceAtLeast(1)).average()).toInt(),
            p99Ms = if (sorted.size < 60) 0f else sorted[(sorted.size * .99f).toInt().coerceAtMost(sorted.lastIndex)],
            pingMs = if (pings.isEmpty()) 0f else pings.average().toFloat(), maxRamPct = maxRam))
        PresetEngine.pop(PresetEngine.GAME + s.pkg)
        Unit
    }

    private fun showOverlay() {
        if (overlay != null) return
        val wm = getSystemService(WindowManager::class.java)
        val dp = resources.displayMetrics.density
        val v = TextView(this).apply {
            setTextColor(Color.rgb(0, 255, 136)); textSize = 12f; typeface = Typeface.MONOSPACE; text = tr(S.measuring)
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            background = GradientDrawable().apply { setColor(Color.argb(185, 0, 0, 0)); cornerRadius = 12 * dp; setStroke(dp.toInt(), Color.argb(110, 0, 255, 136)) }
        }
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = (16 * dp).toInt(); y = (40 * dp).toInt() }
        var ox = 0f; var oy = 0f; var sx = 0; var sy = 0
        @Suppress("ClickableViewAccessibility")
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { ox = e.rawX; oy = e.rawY; sx = lp.x; sy = lp.y }
                MotionEvent.ACTION_MOVE -> { lp.x = sx + (e.rawX - ox).toInt(); lp.y = sy + (e.rawY - oy).toInt(); wm.updateViewLayout(v, lp) }
            }
            true
        }
        runCatching { wm.addView(v, lp); overlay = v }
    }

    private fun hideOverlay() { overlay?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }; overlay = null }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screen) }
        hideOverlay()
        scope.cancel()
        watching.value = false
        Core.scope.launch {
            finish()
            // Stopped while the game profile was still being applied: undo that too.
            if (live.value == null && !watching.value) PresetEngine.layerOwners().filter { it.startsWith(PresetEngine.GAME) }.forEach { PresetEngine.pop(it) }
        }
        super.onDestroy()
    }
}
