package com.ultimate.phonecontrol.gaming

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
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

data class LiveSession(
    val pkg: String, val start: Long, val fps: FrameStats? = null, val tempC: Float = 0f, val ramPct: Int = 0, val level: Int = 0, val pingMs: Float? = null,
)

/** Measures during a game. On standby it only checks which app is in the foreground. */
class GameService : Service() {
    companion object {
        val live = MutableStateFlow<LiveSession?>(null)
        val watching = MutableStateFlow(false)
        private const val STOP = "stop"
        fun play(c: Context, pkg: String) = ContextCompat.startForegroundService(c, Intent(c, GameService::class.java).putExtra("pkg", pkg))
        fun watch(c: Context) = ContextCompat.startForegroundService(c, Intent(c, GameService::class.java).putExtra("watch", true))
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
    private var applied = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        ServiceCompat.startForeground(this, 1, note("Gaming Hub is active"),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        i?.getStringExtra("pkg")?.let { requested = it }
        if (i?.getBooleanExtra("watch", false) == true) { watch = true; watching.value = true }
        if (!looping) { looping = true; scope.launch { loop() } }
        return START_NOT_STICKY
    }

    private fun note(text: String): Notification {
        val stop = PendingIntent.getService(this, 2, Intent(this, GameService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, Notify.SERVICE).setSmallIcon(com.ultimate.phonecontrol.core.R.drawable.ic_stat).setContentTitle("Gaming Hub")
            .setContentText(text).setOngoing(true).setContentIntent(Notify.open(this, "gaming")).addAction(0, "Stop", stop).build()
    }

    private suspend fun loop() {
        var tick = 0
        var awaySince = 0L
        val power = getSystemService(android.os.PowerManager::class.java)
        while (scope.isActive) {
            val s = live.value
            if (s == null) {
                val req = requested
                val found = req ?: if (watch) detect() else null
                requested = null
                if (found != null) { begin(found, launched = req != null); awaySince = 0L }
                else if (!watch) { stopSelf(); return }
                else { delay(if (power.isInteractive) 4000 else 20_000); continue }
            } else {
                measure(s, tick++)
                // A session ends when another app is in front, or the screen is off, for more than 30 seconds.
                val fg = lastForeground(s.start)
                val away = !power.isInteractive || (fg != null && fg != s.pkg && fg != packageName)
                val now = System.currentTimeMillis()
                awaySince = if (!away) 0L else if (awaySince == 0L) now else awaySince
                if (away && now - awaySince > 30_000) { end(); if (!watch) { stopSelf(); return } }
            }
            delay(1000)
        }
    }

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

    private suspend fun begin(pkg: String, launched: Boolean) {
        val e = Core.db.dao().games().first().find { it.pkg == pkg } ?: GameEntry(pkg)
        frames.clear(); ftimes.clear(); pings.clear(); maxTemp = 0f; maxRam = 0
        fgCache = pkg
        startLevel = DeviceInfo.battery().level
        applied = false
        if (e.presetId.isNotEmpty()) PresetEngine.find(e.presetId)?.let { PresetEngine.apply(it); applied = true }
        live.value = LiveSession(pkg, System.currentTimeMillis())
        if (e.overlay && Access.OVERLAY.granted()) withContext(Dispatchers.Main) { showOverlay() }
        if (launched) delay(1500)
    }

    private suspend fun measure(s: LiveSession, tick: Int) {
        val snap = DeviceInfo.snapshot(false)
        val new = Frames.sample(s.pkg).filter { frames.add(it) }
        val recent = frames.toList().takeLast(240)
        val st = if (new.isEmpty()) null else Frames.stats(recent.filter { it > recent.last() - 2_000_000_000L })
        if (new.size > 1 && ftimes.size < 400_000) new.sorted().zipWithNext { a, b -> (b - a) / 1e6f }.filterTo(ftimes) { it in 1f..500f }
        while (frames.size > 600) frames.remove(frames.first())
        val ping = if (tick % 5 == 0) withContext(Dispatchers.IO) { NetProbe.rtt() } else s.pingMs
        if (tick % 5 == 0) ping?.let { pings += it }
        maxTemp = maxOf(maxTemp, snap.battery.tempC); maxRam = maxOf(maxRam, snap.ramUsedPct)
        val now = s.copy(fps = st, tempC = snap.battery.tempC, ramPct = snap.ramUsedPct, level = snap.battery.level, pingMs = ping)
        live.value = now
        withContext(Dispatchers.Main) {
            overlay?.text = listOfNotNull(st?.let { "${it.fps} fps · %.1f ms".format(it.avgMs) }, "%.1f °C · %d%%".format(now.tempC, now.level),
                "RAM ${now.ramPct}%" + (ping?.let { " · %.0f ms net".format(it) } ?: "")).joinToString("\n")
        }
    }

    private suspend fun end() {
        val s = live.value ?: return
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
        if (applied) { PresetEngine.restore(); applied = false }
    }

    private fun showOverlay() {
        if (overlay != null) return
        val wm = getSystemService(WindowManager::class.java)
        val dp = resources.displayMetrics.density
        val v = TextView(this).apply {
            setTextColor(Color.rgb(0, 255, 136)); textSize = 12f; typeface = Typeface.MONOSPACE; text = "Measuring"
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
        hideOverlay()
        scope.cancel()
        watching.value = false
        Core.scope.launch { withContext(NonCancellable) { end() } }
        super.onDestroy()
    }
}
