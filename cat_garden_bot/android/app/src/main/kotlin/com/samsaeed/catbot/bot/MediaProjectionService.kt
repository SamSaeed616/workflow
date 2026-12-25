package com.samsaeed.catbot.bot

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.samsaeed.catbot.bot.core.Frame

/** Foreground service owning the screen capture. Frames are pulled on demand at half resolution. */
class MediaProjectionService : Service() {
    companion object {
        @Volatile var instance: MediaProjectionService? = null
            private set
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
    }

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var last: Frame? = null
    private var sleeping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_DATA)
        if (data == null) { stopSelf(); return START_NOT_STICKY }
        BotController.init(this)
        // Android 14+: the service must be in the foreground before the projection is requested.
        startForeground(
            Notifications.ONGOING_ID, Notifications.ongoing(this),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
        release()
        val manager = getSystemService(MediaProjectionManager::class.java)
        val p = manager.getMediaProjection(intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED), data)
        if (p == null) { stopSelf(); return START_NOT_STICKY }
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (projection !== p) return
                BotController.onCaptureLost()
                stopSelf()
            }
        }, Handler(Looper.getMainLooper()))
        projection = p
        createSurface()
        instance = this
        BotController.publish()
        return START_NOT_STICKY
    }

    private fun size(): Pair<Int, Int> {
        val (w, h) = Screen.size(this)
        return w / 2 to h / 2
    }

    private fun createSurface() {
        val (w, h) = size()
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        val dpi = resources.displayMetrics.densityDpi / 2
        val d = display
        if (d == null) {
            // Only one virtual display may be created per projection token.
            display = projection?.createVirtualDisplay(
                "catbot", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null,
            )
        } else {
            d.resize(w, h, dpi)
            d.surface = r.surface
        }
        reader?.close()
        reader = r
        last = null
    }

    /** Newest frame, or the previous one if the screen has not changed since. */
    @Synchronized
    fun capture(): Frame? {
        if (sleeping || projection == null) return null
        val (w, h) = size()
        if (reader?.width != w || reader?.height != h) createSurface()
        val image = reader?.acquireLatestImage() ?: return last
        image.use {
            val plane = it.planes[0]
            val rowPixels = plane.rowStride / plane.pixelStride
            val bitmap = Bitmap.createBitmap(rowPixels, it.height, Bitmap.Config.ARGB_8888)
            try {
                bitmap.copyPixelsFromBuffer(plane.buffer)
                val pixels = IntArray(it.width * it.height)
                bitmap.getPixels(pixels, 0, it.width, 0, 0, it.width, it.height)
                last = Frame(it.width, it.height, pixels)
            } finally {
                bitmap.recycle()
            }
        }
        return last
    }

    @Synchronized
    fun setSleeping(value: Boolean) {
        if (sleeping == value) return
        sleeping = value
        if (value) { display?.surface = null; last = null } else createSurface()
    }

    @Synchronized
    private fun release() {
        display?.release(); display = null
        reader?.close(); reader = null
        val p = projection
        projection = null
        p?.stop()
        last = null
        sleeping = false
    }

    override fun onDestroy() {
        instance = null
        release()
        BotController.publish()
        super.onDestroy()
    }
}
