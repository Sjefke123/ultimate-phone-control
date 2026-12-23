package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat

object Notify {
    const val ALERTS = "alerts"
    const val SERVICE = "service"

    fun createChannels(c: Context) {
        c.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel(ALERTS, tr(S.warnings_and_reminders), NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(SERVICE, tr(S.active_services), NotificationManager.IMPORTANCE_LOW),
        ))
    }

    /** Opens the app on a given screen. */
    fun open(c: Context, route: String): PendingIntent {
        val i = c.packageManager.getLaunchIntentForPackage(c.packageName)!!.putExtra("route", route)
        return PendingIntent.getActivity(c, route.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun show(id: Int, title: String, text: String, route: String) {
        val c = Core.app
        if (!Access.NOTIFICATIONS.granted(c)) return
        val n = NotificationCompat.Builder(c, ALERTS).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open(c, route)).setAutoCancel(true).build()
        c.getSystemService(NotificationManager::class.java).notify(id, n)
    }
}
