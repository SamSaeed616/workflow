package com.samsaeed.catbot.bot

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.samsaeed.catbot.bot.core.AnchorKind
import com.samsaeed.catbot.bot.core.DebugInfo
import com.samsaeed.catbot.bot.core.GridMapper
import com.samsaeed.catbot.bot.core.PointN
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Floating windows drawn by the accessibility service (no "draw over apps" grant needed).
 * All methods must be called on the main thread.
 */
class OverlayController(private val service: BotAccessibilityService) {
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var panel: LinearLayout? = null
    private var status: TextView? = null
    private var drawing: GridView? = null
    private var picker: View? = null
    private var calibratingPanel = false

    private fun params(width: Int, height: Int, touchable: Boolean) = WindowManager.LayoutParams(
        width, height, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private fun button(text: String, onClick: () -> Unit) = Button(service).apply {
        this.text = text
        textSize = 11f
        setOnClickListener { onClick() }
    }

    fun showPanel(calibrating: Boolean) {
        if (panel != null && calibratingPanel == calibrating) return
        removePanel()
        calibratingPanel = calibrating
        val box = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC000000.toInt())
        }
        status = TextView(service).apply { setTextColor(Color.WHITE); textSize = 11f }
        box.addView(status)
        if (calibrating) {
            for (kind in AnchorKind.entries) {
                box.addView(button("+ " + kind.name.lowercase().replace('_', ' ')) { pick(kind) })
            }
            box.addView(button("Done") { BotController.stop("calibration done") })
        } else {
            box.addView(button("Pause / Resume") { BotController.togglePause() })
            box.addView(button("STOP") { BotController.stop("overlay button") })
        }
        if (calibrating) box.addView(button("Move panel") { movePanel() })
        // Bottom left while running (below the board); centred while calibrating, where it can be moved.
        val vertical = if (calibrating) Gravity.CENTER_VERTICAL else Gravity.BOTTOM
        wm.addView(box, params(-2, -2, true).apply { gravity = vertical or Gravity.LEFT })
        panel = box
    }

    private fun movePanel() {
        val box = panel ?: return
        val p = box.layoutParams as WindowManager.LayoutParams
        val side = if (p.gravity and Gravity.RIGHT == Gravity.RIGHT) Gravity.LEFT else Gravity.RIGHT
        p.gravity = Gravity.CENTER_VERTICAL or side
        wm.updateViewLayout(box, p)
    }

    fun setStatus(text: String) { status?.text = text }

    fun showGrid(info: DebugInfo? = null) {
        val view = drawing ?: GridView(service).also {
            wm.addView(it, params(-1, -1, false))
            drawing = it
        }
        view.info = info
        view.invalidate()
    }

    fun hideGrid() {
        drawing?.let { wm.removeView(it) }
        drawing = null
    }

    /** Hidden overlays stay out of screenshots and never swallow the bot's own touches. */
    fun setHidden(hidden: Boolean) {
        for (view in listOfNotNull(panel, drawing)) {
            val p = view.layoutParams as WindowManager.LayoutParams
            p.alpha = if (hidden) 0f else if (view === drawing) 0.75f else 1f
            if (view === panel) {
                p.flags = if (hidden) p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                else p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            }
            wm.updateViewLayout(view, p)
        }
    }

    private fun pick(kind: AnchorKind) {
        if (picker != null) return
        val view = View(service).apply { setBackgroundColor(0x33FFEB3B) }
        var pressed = false
        view.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) pressed = true
            if (e.action == MotionEvent.ACTION_CANCEL) pressed = false
            if (e.action == MotionEvent.ACTION_UP && pressed) {
                val (w, h) = Screen.size(service)
                removePicker()
                BotController.addAnchor(kind, PointN(e.rawX / w, e.rawY / h))
            }
            true
        }
        wm.addView(view, params(-1, -1, true))
        picker = view
        setStatus("Tap the ${kind.name.lowercase().replace('_', ' ')} on the game")
    }

    private fun removePicker() { picker?.let { wm.removeView(it) }; picker = null }
    private fun removePanel() { panel?.let { wm.removeView(it) }; panel = null; status = null }
    fun removeAll() { removePicker(); removePanel(); hideGrid() }

    private class GridView(context: Context) : View(context) {
        var info: DebugInfo? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 24f; strokeWidth = 3f }

        override fun onDraw(canvas: Canvas) {
            val config = BotController.config
            val mapper = GridMapper(config.calibration)
            val (w, h) = Screen.size(context)
            val offset = IntArray(2).also { getLocationOnScreen(it) }
            canvas.translate(-offset[0].toFloat(), -offset[1].toFloat())

            paint.style = Paint.Style.STROKE
            paint.color = Color.GREEN
            for (i in 0 until mapper.cellCount) {
                val r = mapper.innerRect(i, w, h)
                canvas.drawRect(r.left.toFloat(), r.top.toFloat(), (r.left + r.width).toFloat(), (r.top + r.height).toFloat(), paint)
                info?.cells?.getOrNull(i)?.let { id ->
                    paint.style = Paint.Style.FILL
                    canvas.drawText("$id", r.left.toFloat(), r.top + 24f, paint)
                    paint.style = Paint.Style.STROKE
                }
            }
            paint.color = Color.CYAN
            for (a in config.anchors) canvas.drawCircle(a.at.x * w, a.at.y * h, 18f, paint)

            val pair = info?.pair ?: return
            val a = mapper.center(pair.from, w, h)
            val b = mapper.center(pair.to, w, h)
            paint.color = Color.RED
            canvas.drawLine(a.x, a.y, b.x, b.y, paint)
            val angle = atan2(b.y - a.y, b.x - a.x)
            for (side in listOf(-0.5f, 0.5f)) {
                canvas.drawLine(b.x, b.y, b.x - 30 * cos(angle + side), b.y - 30 * sin(angle + side), paint)
            }
        }
    }
}
