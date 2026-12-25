package com.samsaeed.catbot.bot

import android.accessibilityservice.AccessibilityService
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.samsaeed.catbot.bot.core.BotEngine
import com.samsaeed.catbot.bot.core.Device
import com.samsaeed.catbot.bot.core.Frame
import com.samsaeed.catbot.bot.core.PointN
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class AndroidDevice(private val context: Context) : Device {
    private val service get() = BotAccessibilityService.instance

    override fun foregroundPackage() = service?.foreground()
    override fun inKnownAd() = service?.inKnownAd() == true
    override fun screenTexts() = service?.screenTexts().orEmpty()
    override fun closeControl() = service?.closeControl()

    override suspend fun capture(): Frame? {
        withContext(Dispatchers.Main) { service?.overlay?.setHidden(true) }
        try {
            delay(120) // let the compositor drop the overlay before reading the frame
            return MediaProjectionService.instance?.capture()
        } finally {
            service?.let { s -> s.mainExecutor.execute { s.overlay?.setHidden(false) } }
        }
    }

    override suspend fun tap(at: PointN, recovery: Boolean) = service?.tap(at, recovery) == true

    override suspend fun drag(from: PointN, to: PointN, durationMs: Long) =
        service?.drag(from, to, durationMs) == true

    override suspend fun back() = withContext(Dispatchers.Main) {
        val s = service
        if (BotController.gesturesAllowed && s?.rootInActiveWindow?.packageName?.toString() == BotEngine.GAME) {
            s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }
        Unit
    }

    override suspend fun pause(ms: Long) = delay(ms)

    override suspend fun energySleep(ms: Long) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        val wake = PendingIntent.getBroadcast(
            context, 0, Intent(context, WakeReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val end = SystemClock.elapsedRealtime() + ms
        if (BotController.config.wakeNotification) {
            alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, end, wake)
        }
        MediaProjectionService.instance?.setSleeping(true)
        try {
            while (SystemClock.elapsedRealtime() < end) delay(minOf(30_000L, end - SystemClock.elapsedRealtime()))
            // Resume only once the player has the game in front again.
            while (foregroundPackage() != BotEngine.GAME) delay(5_000)
        } catch (e: kotlinx.coroutines.CancellationException) {
            alarm.cancel(wake)
            throw e
        } finally {
            MediaProjectionService.instance?.setSleeping(false)
        }
        delay(3_000)
    }
}
