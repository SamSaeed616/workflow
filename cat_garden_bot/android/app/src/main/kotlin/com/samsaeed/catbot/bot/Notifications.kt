package com.samsaeed.catbot.bot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.samsaeed.catbot.MainActivity
import com.samsaeed.catbot.R

object Notifications {
    const val ONGOING_ID = 1
    private const val ALERT_ID = 2

    private fun manager(c: Context): NotificationManager =
        c.getSystemService(NotificationManager::class.java).also {
            it.createNotificationChannel(NotificationChannel("bot", "Bot running", NotificationManager.IMPORTANCE_LOW))
            it.createNotificationChannel(NotificationChannel("alerts", "Bot alerts", NotificationManager.IMPORTANCE_HIGH))
        }

    private fun build(c: Context, channel: String, title: String, text: String): Notification {
        val open = PendingIntent.getActivity(
            c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(c, channel)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .build()
    }

    fun ongoing(c: Context): Notification {
        manager(c)
        return build(c, "bot", "Cat Garden Bot", "Screen capture is active")
    }

    fun alert(c: Context, title: String, text: String) {
        manager(c).notify(ALERT_ID, build(c, "alerts", title, text))
    }
}

/** Fires at the end of an energy sleep, even if the phone is dozing. */
class WakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Notifications.alert(context, "Energy should be back", "Open Cat Garden Merge to continue")
    }
}
