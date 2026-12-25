package com.samsaeed.catbot.bot

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.samsaeed.catbot.bot.core.Anchor
import com.samsaeed.catbot.bot.core.AnchorKind
import com.samsaeed.catbot.bot.core.BotConfig
import com.samsaeed.catbot.bot.core.BotEngine
import com.samsaeed.catbot.bot.core.BotFsm
import com.samsaeed.catbot.bot.core.BotState
import com.samsaeed.catbot.bot.core.Clock
import com.samsaeed.catbot.bot.core.Features
import com.samsaeed.catbot.bot.core.GridMapper
import com.samsaeed.catbot.bot.core.Halt
import com.samsaeed.catbot.bot.core.Json
import com.samsaeed.catbot.bot.core.PointN
import com.samsaeed.catbot.bot.core.RollingLog
import com.samsaeed.catbot.bot.core.SelfLearningRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.random.Random

/** Process-wide owner of the engine; every UI (Flutter, overlay, volume key) goes through here. */
@SuppressLint("StaticFieldLeak") // holds the application context only
object BotController {
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    lateinit var registry: SelfLearningRegistry
        private set
    lateinit var log: RollingLog
        private set
    private lateinit var engine: BotEngine

    @Volatile var config = BotConfig()
        private set
    @Volatile var paused = false
        private set
    @Volatile private var running = false

    /** Event sink for the Flutter side; invoked on the main thread. */
    var listener: ((Map<String, Any?>) -> Unit)? = null

    val gesturesAllowed get() = running && !paused
    val volumeKillArmed get() = running && config.volumeKill

    private fun prefs() = app.getSharedPreferences("cat_bot", Context.MODE_PRIVATE)

    @Synchronized
    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        config = BotConfig.fromJson(prefs().getString("config", null))
        registry = SelfLearningRegistry(File(app.filesDir, "learned.json"), config.similarity)
        log = RollingLog(File(app.filesDir, "bot.log"))
        log.listener = { line -> emit(mapOf("type" to "log", "line" to line)) }
        val fsm = BotFsm { from, to, reason ->
            if (to != BotState.SCANNING && from != BotState.SCANNING || reason.isNotEmpty()) {
                log.add("state", "$from -> $to $reason")
            }
            publish()
        }
        engine = BotEngine(AndroidDevice(app), registry, Clock { android.os.SystemClock.elapsedRealtime() },
            { tag, msg -> log.add(tag, msg) }, fsm)
        engine.config = config
        engine.debug = { info ->
            main.post {
                val overlay = BotAccessibilityService.instance?.overlay ?: return@post
                if (!gesturesAllowed) return@post
                overlay.setStatus("${engine.fsm.state}\n${info.latencyMs} ms")
                if (config.debugOverlay) overlay.showGrid(info)
            }
        }
    }

    fun status(): Map<String, Any?> = mapOf(
        "type" to "status",
        "state" to engine.fsm.state.name,
        "paused" to paused,
        "running" to running,
        "counters" to engine.counters.toMap(registry.size),
    )

    fun publish() {
        if (::engine.isInitialized) emit(status())
    }

    private fun emit(event: Map<String, Any?>) {
        main.post { listener?.invoke(event) }
    }

    @Synchronized
    fun update(changes: Map<*, *>) {
        store(config.merged(changes))
    }

    private fun store(next: BotConfig) {
        config = next
        engine.config = next
        registry.threshold = next.similarity
        prefs().edit().putString("config", Json.encode(next.toMap())).apply()
        main.post {
            val overlay = BotAccessibilityService.instance?.overlay ?: return@post
            if (engine.fsm.state == BotState.CALIBRATING) overlay.showGrid()
            else if (!next.debugOverlay) overlay.hideGrid()
        }
    }

    fun clearAnchors(kind: AnchorKind?) {
        synchronized(this) {
            store(config.copy(anchors = config.anchors.filter { kind != null && it.kind != kind }))
        }
        log.add("calibration", "cleared ${kind?.name ?: "all points"}")
    }

    fun addAnchor(kind: AnchorKind, at: PointN) {
        scope.launch {
            delay(500) // the picker window must be gone from the screenshot
            val frame = AndroidDevice(app).capture()
            if (frame == null) {
                log.add("calibration", "no screen capture, point not saved")
            } else if (AndroidDevice(app).foregroundPackage() != BotEngine.GAME) {
                log.add("calibration", "game not in front, point not saved")
            } else {
                val current = config
                val anchor = if (kind == AnchorKind.LOCKED_BOX) {
                    val mapper = GridMapper(current.calibration)
                    val cell = mapper.cellAt(at) ?: return@launch
                    Anchor(kind, mapper.centerN(cell), Features.of(frame, mapper.innerRect(cell, frame.width, frame.height)))
                } else Anchor.capture(kind, at, frame)
                if (kind == AnchorKind.BOARD_MARKER && anchor.features.contrast < BotEngine.MIN_MARKER_CONTRAST) {
                    log.add("calibration", "board marker too flat, choose a distinct board-only icon")
                    return@launch
                }
                synchronized(this@BotController) {
                    store(config.copy(anchors = config.anchors + anchor))
                }
                log.add("calibration", "saved $kind at %.3f, %.3f".format(at.x, at.y))
            }
            main.post {
                BotAccessibilityService.instance?.overlay?.let {
                    it.setStatus("${config.of(kind).size} ${kind.name.lowercase()} saved")
                    it.showGrid()
                }
            }
        }
    }

    /** Returns an error message, or null when the bot started. Must run on the main thread. */
    fun start(): String? {
        val service = BotAccessibilityService.instance ?: return "Enable the accessibility service first"
        if (MediaProjectionService.instance == null) return "Allow screen capture first"
        if (running && paused) { togglePause(); return null }
        if (running) return null
        if (config.of(AnchorKind.BOARD_MARKER).none { it.features.contrast >= BotEngine.MIN_MARKER_CONTRAST }) return "Calibrate at least one board marker first"

        running = true
        paused = false
        service.overlay?.removeAll()
        service.overlay?.showPanel(calibrating = false)
        val previous = job
        job = scope.launch {
            previous?.join()
            // stop() holds the same lock, so a cancelled run can never restart the engine.
            synchronized(this@BotController) {
                if (!isActive) return@launch
                engine.start()
            }
            try {
                while (isActive) {
                    if (paused) { delay(500); continue }
                    when (val halt = engine.step()) {
                        null -> delay(Random.nextLong(1200, 2501))
                        Halt.BoardFull -> {
                            paused = true
                            alert("Board is full", "No merge or delivery possible. Free a cell, then resume.")
                        }
                        is Halt.Anomalous -> {
                            alert("Bot paused: ${halt.anomaly}", halt.detail)
                            running = false
                            registry.save()
                            publish()
                            break
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.add("anomaly", "ENGINE_ERROR: $e")
                running = false
                engine.stop("engine error")
                alert("Bot stopped", e.message ?: e.javaClass.simpleName)
            }
        }
        publish()
        return null
    }

    private fun alert(title: String, text: String) {
        Notifications.alert(app, title, text)
        emit(mapOf("type" to "alert", "title" to title, "message" to text))
        publish()
        main.post { BotAccessibilityService.instance?.overlay?.setStatus(title) }
    }

    fun togglePause() {
        if (!running) return
        if (paused) engine.requestReset()
        paused = !paused
        log.add("control", if (paused) "paused" else "resumed")
        publish()
    }

    fun calibrate(): String? {
        val overlay = BotAccessibilityService.instance?.overlay ?: return "Enable the accessibility service first"
        if (MediaProjectionService.instance == null) return "Allow screen capture first"
        stop("calibrating")
        engine.fsm.move(BotState.CALIBRATING, "calibration")
        overlay.showPanel(calibrating = true)
        overlay.showGrid()
        return null
    }

    @Synchronized
    fun stop(reason: String) {
        if (!::engine.isInitialized) return
        val wasActive = running || engine.fsm.state != BotState.IDLE
        running = false
        paused = false
        job?.cancel()
        engine.stop(reason)
        if (wasActive) log.add("control", "stopped: $reason")
        val remove = Runnable { BotAccessibilityService.instance?.overlay?.removeAll() }
        // Removing inline keeps a panel shown right afterwards (calibration) from being deleted.
        if (Looper.myLooper() == Looper.getMainLooper()) remove.run() else main.post(remove)
        publish()
    }

    fun onCaptureLost() {
        if (running) alert("Screen capture ended", "Open the app and allow capture again")
        stop("screen capture ended")
    }

    fun resetLearned() {
        stop("learned memory reset")
        registry.reset()
        log.add("learn", "learned memory cleared")
        publish()
    }
}
