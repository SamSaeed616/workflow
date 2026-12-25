package com.samsaeed.catbot.bot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.samsaeed.catbot.bot.core.BotEngine
import com.samsaeed.catbot.bot.core.GestureMath
import com.samsaeed.catbot.bot.core.PointN
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.random.Random

class BotAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: BotAccessibilityService? = null
            private set

        private val AD_CLASSES = listOf(
            "com.google.android.gms.ads.", "com.applovin.", "com.unity3d.ads.", "com.unity3d.services.ads.",
            "com.ironsource.", "com.vungle.", "com.facebook.ads.", "com.bytedance.sdk.openadsdk.", "com.mbridge.",
        )
        private val CLOSE_LABELS = setOf("x", "×", "✕", "close", "close ad", "skip", "skip ad", "dismiss")
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var lastPackage: String? = null
    @Volatile private var adShowing = false
    var overlay: OverlayController? = null
        private set

    override fun onServiceConnected() {
        BotController.init(this)
        overlay = OverlayController(this)
        instance = this
        BotController.publish()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) return
        lastPackage = pkg
        val cls = e.className?.toString() ?: return
        if (pkg != BotEngine.GAME) adShowing = false
        else if (cls.endsWith("Activity") || AD_CLASSES.any { cls.startsWith(it) }) {
            adShowing = AD_CLASSES.any { cls.startsWith(it) }
        }
    }

    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN || !BotController.volumeKillArmed) return false
        if (event.action == KeyEvent.ACTION_DOWN) BotController.stop("volume-down key")
        return true
    }

    override fun onDestroy() {
        instance = null
        BotController.stop("accessibility service stopped")
        overlay?.removeAll()
        overlay = null
        super.onDestroy()
    }

    fun foreground(): String? = rootInActiveWindow?.packageName?.toString() ?: lastPackage

    fun inKnownAd(): Boolean = adShowing || nodes().any { it.className?.toString() == "android.webkit.WebView" && it.isVisibleToUser }

    private fun nodes(): Sequence<AccessibilityNodeInfo> = sequence {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { queue.add(it) }
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 400) {
            val node = queue.removeFirst()
            yield(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
    }

    fun screenTexts(): List<String> =
        nodes().flatMap { sequenceOf(it.text, it.contentDescription) }.mapNotNull { it?.toString() }.toList()

    fun closeControl(): PointN? {
        if (foreground() != BotEngine.GAME) return null
        val (w, h) = Screen.size(this)
        for (node in nodes()) {
            val label = (node.text ?: node.contentDescription)?.toString()?.trim()?.lowercase() ?: continue
            if (label !in CLOSE_LABELS || !node.isVisibleToUser) continue
            val r = Rect().also { node.getBoundsInScreen(it) }
            if (r.isEmpty || r.width() > w / 3) continue
            val x = r.exactCenterX() / w
            val y = r.exactCenterY() / h
            if (y in 0.0f..0.20f && (x in 0.0f..0.24f || x in 0.76f..1.0f)) return PointN(x, y)
        }
        return null
    }

    private fun pixels(at: PointN): Pair<Float, Float> {
        val (w, h) = Screen.size(this)
        return GestureMath.jitter(at.x * w) to GestureMath.jitter(at.y * h)
    }

    suspend fun tap(at: PointN, recovery: Boolean): Boolean {
        val (w, h) = Screen.size(this)
        val (x, y) = if (recovery) at.x * w to at.y * h else pixels(at)
        return dispatch(Path().apply { moveTo(x, y) }, GestureMath.tapDurationMs(), listOf(x to y), recovery)
    }

    suspend fun drag(from: PointN, to: PointN, durationMs: Long): Boolean {
        val (x0, y0) = pixels(from)
        val (x1, y1) = pixels(to)
        fun bend() = Random.nextInt(-12, 13).toFloat()
        val path = Path().apply {
            moveTo(x0, y0)
            cubicTo(
                x0 + (x1 - x0) / 3 + bend(), y0 + (y1 - y0) / 3 + bend(),
                x0 + (x1 - x0) * 2 / 3 + bend(), y0 + (y1 - y0) * 2 / 3 + bend(),
                x1, y1,
            )
        }
        return dispatch(path, durationMs, listOf(x0 to y0, (x0 + x1) / 2 to (y0 + y1) / 2, x1 to y1))
    }

    /** True if the topmost window under every point belongs to the game (not a notification, dialog or split app). */
    private fun gameOwns(points: List<Pair<Float, Float>>): Boolean {
        val stack = windows
            .filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
            .sortedByDescending { it.layer }
        if (stack.isEmpty()) return false
        val bounds = Rect()
        return points.all { (x, y) ->
            val top = stack.firstOrNull { it.getBoundsInScreen(bounds); bounds.contains(x.toInt(), y.toInt()) }
            top?.root?.packageName?.toString() == BotEngine.GAME
        }
    }

    /** Overlays are hidden first; every check then runs on the main thread immediately before the touch. */
    private suspend fun dispatch(path: Path, durationMs: Long, points: List<Pair<Float, Float>>, recovery: Boolean = false): Boolean {
        withContext(Dispatchers.Main) { overlay?.setHidden(true) }
        try {
            delay(80) // let the "not touchable" flag take effect
            return suspendCancellableCoroutine { cont ->
                main.post {
                    fun done(ok: Boolean) { if (cont.isActive) cont.resume(ok) }
                    if (!cont.isActive || !BotController.gesturesAllowed || foreground() != BotEngine.GAME ||
                        (!recovery && inKnownAd()) || !gameOwns(points)
                    ) {
                        done(false)
                        return@post
                    }
                    val gesture = GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
                        .build()
                    val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
                        override fun onCompleted(g: GestureDescription?) = done(true)
                        override fun onCancelled(g: GestureDescription?) = done(false)
                    }, main)
                    if (!accepted) done(false)
                }
            }
        } finally {
            main.post { overlay?.setHidden(false) }
        }
    }
}
