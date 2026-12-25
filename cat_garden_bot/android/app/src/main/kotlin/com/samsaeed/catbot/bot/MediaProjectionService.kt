package com.samsaeed.catbot.bot

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.SystemClock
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
    private var held: Image? = null
    private var lastImageAt = 0L
    private val main = Handler(Looper.getMainLooper())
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
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        val dpi = resources.displayMetrics.densityDpi / 2
        // Keep only the newest image, so a capture never returns a frame queued long ago.
        r.setOnImageAvailableListener({ source -> keepNewest(source) }, main)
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
        dropHeld()
        reader?.close()
        reader = r
        last = null
    }

    @Synchronized
    private fun keepNewest(source: ImageReader) {
        if (source !== reader) return
        held?.close()
        held = null
        held = source.acquireLatestImage()
        if (held != null) lastImageAt = SystemClock.elapsedRealtime()
    }

    private fun dropHeld() { held?.close(); held = null }

    /** Use recent compositor frames only; never scan an indefinitely cached board. */
    @Synchronized
    fun capture(): Frame? {
        if (sleeping || projection == null) return null
        val (w, h) = size()
        if (reader?.width != w || reader?.height != h) createSurface()
        if (SystemClock.elapsedRealtime() - lastImageAt > 2500) { dropHeld(); return null }
        val image = held ?: return last
        held = null
        image.use { last = toFrame(it) }
        return last
    }

    /** Copies row by row: the final row of a padded buffer may be shorter than the stride. */
    private fun toFrame(image: Image): Frame {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val row = ByteArray(image.width * 4)
        val pixels = IntArray(image.width * image.height)
        for (y in 0 until image.height) {
            buffer.position(y * plane.rowStride)
            buffer.get(row)
            for (x in 0 until image.width) {
                val i = x * 4
                pixels[y * image.width + x] = (0xFF shl 24) or ((row[i].toInt() and 255) shl 16) or
                    ((row[i + 1].toInt() and 255) shl 8) or (row[i + 2].toInt() and 255)
            }
        }
        return Frame(image.width, image.height, pixels)
    }

    @Synchronized
    fun setSleeping(value: Boolean) {
        if (sleeping == value) return
        sleeping = value
        if (value) { display?.surface = null; dropHeld(); last = null } else createSurface()
    }

    @Synchronized
    private fun release() {
        display?.release(); display = null
        dropHeld()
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
