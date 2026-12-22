package com.ultimate.phonecontrol

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import com.ultimate.phonecontrol.core.Core
import com.ultimate.phonecontrol.core.DeviceInfo
import com.ultimate.phonecontrol.core.Notify
import com.ultimate.phonecontrol.core.OptimizeWorker
import com.ultimate.phonecontrol.gaming.GameService
import com.ultimate.phonecontrol.tools.Torch
import kotlinx.coroutines.launch

class StatusWidget : AppWidgetProvider() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == "optimize") OptimizeWorker.enqueue(c)
        super.onReceive(c, i)
    }

    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        Core.scope.launch { try { refresh(c) } finally { pending.finish() } }
    }

    companion object {
        suspend fun refresh(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val me = ComponentName(c, StatusWidget::class.java)
            if (m.getAppWidgetIds(me).isEmpty()) return
            val s = DeviceInfo.snapshot(false)
            m.updateAppWidget(me, RemoteViews(c.packageName, R.layout.widget).apply {
                setTextViewText(R.id.w_bat, "${s.battery.level}%"); setTextViewText(R.id.w_ram, "${s.ramUsedPct}%"); setTextViewText(R.id.w_disk, "${s.diskUsedPct}%")
                setOnClickPendingIntent(R.id.root, Notify.open(c, "home"))
                setOnClickPendingIntent(R.id.w_go, PendingIntent.getBroadcast(c, 5, Intent(c, StatusWidget::class.java).setAction("optimize"), PendingIntent.FLAG_IMMUTABLE))
            })
        }
    }
}

abstract class BaseTile : TileService() {
    protected abstract val active: Boolean
    protected fun show() { qsTile?.apply { state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; updateTile() } }
    override fun onStartListening() = show()
}

class OptimizeTile : BaseTile() {
    override val active = false
    override fun onClick() { OptimizeWorker.enqueue(this) }
}

class GamingTile : BaseTile() {
    override val active get() = GameService.watching.value
    override fun onClick() { if (active) GameService.stop(this) else runCatching { GameService.watch(this) }; qsTile?.apply { state = if (state == Tile.STATE_ACTIVE) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE; updateTile() } }
}

class TorchTile : BaseTile() {
    override val active get() = Torch.on.value
    override fun onClick() { Torch.toggle(this); show() }
}
