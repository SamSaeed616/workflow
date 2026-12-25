package com.samsaeed.catbot.bot.core

import kotlin.random.Random

/** Everything the engine needs from the phone. Faked in unit tests. */
interface Device {
    /** Package of the window that would receive a touch right now. */
    fun foregroundPackage(): String?
    fun inKnownAd(): Boolean
    fun screenTexts(): List<String>
    /** Centre of an accessible "close"/"skip" control, if the current window exposes one. */
    fun closeControl(): PointN?
    suspend fun capture(): Frame?
    suspend fun tap(at: PointN, recovery: Boolean = false): Boolean
    suspend fun drag(from: PointN, to: PointN, durationMs: Long): Boolean
    suspend fun back()
    suspend fun pause(ms: Long)
    /** Suspends for the energy recovery period with capture switched off. */
    suspend fun energySleep(ms: Long)
}

data class Counters(
    var merges: Int = 0, var spawns: Int = 0, var orders: Int = 0,
    var popups: Int = 0, var sleeps: Int = 0, var anomalies: Int = 0,
) {
    fun toMap(learned: Int) = mapOf(
        "merges" to merges, "spawns" to spawns, "orders" to orders, "popups" to popups,
        "sleeps" to sleeps, "anomalies" to anomalies, "learned" to learned,
    )
}

data class DebugInfo(val cells: List<Int?>, val pair: MergePair?, val latencyMs: Long)

/** Why the engine stopped asking to be stepped. */
sealed interface Halt {
    data class Anomalous(val anomaly: Anomaly, val detail: String) : Halt
    data object BoardFull : Halt
}

class BotEngine(
    private val device: Device,
    private val registry: SelfLearningRegistry,
    private val clock: Clock,
    private val log: (String, String) -> Unit,
    val fsm: BotFsm = BotFsm(),
    private val watchdog: SafetyWatchdog = SafetyWatchdog(clock),
    private val limiter: RateLimiter = RateLimiter(clock),
    var config: BotConfig = BotConfig(),
) {
    val counters = Counters()
    var debug: ((DebugInfo) -> Unit)? = null

    private class Pending(val pair: MergePair, val fromBefore: Features, val toBefore: Features)

    private var pending: Pending? = null
    private var acted = false
    private var emptiesBeforeSpawn: Int? = null
    private var spawnFails = 0
    private var generatorIndex = 0
    private var lastCats = clock.now()

    @Volatile private var resetRequested = false
    private var inRooms = false

    /** Forget timers and half-finished actions, e.g. after the user paused. Safe from any thread. */
    fun requestReset() { resetRequested = true }

    fun start() {
        pending = null; acted = false; emptiesBeforeSpawn = null; spawnFails = 0
        inRooms = false; resetRequested = false
        registry.clearTemporaryBlocks()
        watchdog.reset()
        fsm.move(BotState.IDLE)
        fsm.move(BotState.SCANNING, "start")
    }

    fun stop(reason: String = "stopped") {
        pending = null
        fsm.move(BotState.IDLE, reason)
        registry.save()
    }

    /** One scan and at most one action (the cat round is several taps). */
    suspend fun step(): Halt? {
        if (!fsm.rescan()) return null
        if (resetRequested) {
            resetRequested = false
            discardObservation()
            watchdog.reset()
        }
        registry.threshold = config.similarity

        // Wait before sampling, not between verifying the board and using its coordinates.
        pace()
        if (!active()) return null
        val pkg = device.foregroundPackage()
        when (watchdog.foreground(pkg == GAME, inAd = false)) {
            Foreground.LOST -> return anomaly(Anomaly.FOREGROUND_LOST, "game not in front for over 15 s", force = true)
            Foreground.AWAY -> { discardObservation(); device.pause(1500); return null }
            Foreground.GAME -> {}
        }
        watchdog.matchError(device.screenTexts())?.let {
            discardObservation()
            return anomaly(Anomaly.ERROR_TEXT, it)
        }

        val started = clock.now()
        val frame = device.capture() ?: run {
            discardObservation()
            device.pause(1500)
            return if (watchdog.offBoard(true)) anomaly(Anomaly.CAPTURE_FAILED, "no frames", force = true) else null
        }
        if (config.of(AnchorKind.ERROR_SCREEN).any { it.matches(frame) }) {
            discardObservation()
            return anomaly(Anomaly.ERROR_SCREEN, "matched a saved error popup")
        }

        if (device.foregroundPackage() != GAME || !active()) {
            discardObservation()
            return null
        }
        val boardVisible = !device.inKnownAd() && config.of(AnchorKind.BOARD_MARKER).any { it.features.contrast >= MIN_MARKER_CONTRAST && it.matches(frame) }
        val close = config.of(AnchorKind.CLOSE_BUTTON).firstOrNull { it.matches(frame) }
        if (!boardVisible || close != null) {
            discardObservation()
            fsm.move(BotState.CLOSING_POPUP, "board obscured")
            if (watchdog.offBoard(true)) return anomaly(Anomaly.OFF_BOARD, "board not recognised", force = true)
            if (watchdog.popupReady() && watchdog.popupAttempts >= POPUP_LIMIT) {
                return anomaly(Anomaly.POPUP_LIMIT, "popup recovery exhausted", force = true)
            }
            val home = if (inRooms && !device.inKnownAd()) {
                config.of(AnchorKind.NAV_BOARD).firstOrNull { it.matches(frame) }
            } else null
            if (watchdog.popupReady() && (config.allowPopupClose || home != null)) {
                watchdog.recordPopupAttempt()
                val target = if (config.allowPopupClose) close?.at else null
                val corner = if (target == null && home == null && config.allowCornerClose && device.inKnownAd()) {
                    device.closeControl()
                } else null
                when {
                    target != null -> if (tap(target, recovery = true)) counters.popups++
                    home != null -> tap(home.at, recovery = true)
                    corner != null -> if (tap(corner, recovery = true)) counters.popups++
                    !boardVisible && active() && device.foregroundPackage() == GAME -> {
                        device.back()
                        limiter.record()
                    }
                }
            }
            device.pause(900)
            return null
        }
        inRooms = false
        watchdog.offBoard(false)
        watchdog.resetPopup()
        if (acted) {
            acted = false
            if (watchdog.afterAction(ScreenPrint.of(frame)) == StuckVerdict.STUCK) {
                return anomaly(Anomaly.STUCK_SCREEN, "screen unchanged after repeated actions")
            }
        }

        val mapper = GridMapper(config.calibration)
        val features = List(mapper.cellCount) { Features.of(frame, mapper.innerRect(it, frame.width, frame.height)) }
        val generators = config.of(AnchorKind.GENERATOR).mapNotNull { mapper.cellAt(it.at) }.toSet()
        val occupied = features.indices.filterNot { mapper.isEmpty(frame, it, features[it], config.emptyContrast) }.toSet()
        verifyMerge(features, occupied)
        val empties = mapper.cellCount - (occupied + generators).size
        val boxes = config.of(AnchorKind.LOCKED_BOX).map { it.features }
        val cells = features.indices.map { index ->
            if (index !in occupied || index in generators) null else {
                val item = features[index]
                if (boxes.any { Similarity.score(item, it) >= config.similarity }) null else registry.classify(item)
            }
        }
        registry.save()

        emptiesBeforeSpawn?.let {
            if (empties < it) {
                counters.spawns++; spawnFails = 0
                log("spawn", "confirmed: $it -> $empties empty cells")
            } else spawnFails++
            emptiesBeforeSpawn = null
        }

        val pair = MergeSolver.best(cells, mapper, registry)
        debug?.invoke(DebugInfo(cells, pair, clock.now() - started))

        config.of(AnchorKind.ORDER_READY).firstOrNull { it.matches(frame) }?.let {
            fsm.move(BotState.CLAIMING_ORDERS, "order ready")
            if (tap(it.at)) counters.orders++
            return null
        }
        if (catRound(frame)) return null

        if (pair != null) {
            fsm.move(BotState.MERGING, "item ${pair.itemId}: ${pair.from} -> ${pair.to}")
            val dragMs = (config.dragMs + Random.nextLong(-30, 31)).coerceIn(260, 380)
            if (canAct()) {
                val sent = device.drag(mapper.centerN(pair.from), mapper.centerN(pair.to), dragMs)
                limiter.record()
                if (!sent) { discardObservation(); return null }
                acted = true
                pending = Pending(pair, features[pair.from], features[pair.to])
            }
            return null
        }

        val spawners = config.of(AnchorKind.GENERATOR)
        if (empties > maxOf(2, config.spawnThreshold) && spawners.isNotEmpty() && spawnFails < SPAWN_FAIL_LIMIT) {
            fsm.move(BotState.SPAWNING, "$empties empty cells")
            if (tap(spawners[generatorIndex++ % spawners.size].at)) emptiesBeforeSpawn = empties
            return null
        }
        if (empties == 0) {
            fsm.move(BotState.BOARD_FULL_RECOVERY, "no empty cell, no order ready, no merge")
            registry.save()
            return Halt.BoardFull
        }

        fsm.move(BotState.ENERGY_SLEEP, "$empties empty cells; no safe action")
        counters.sleeps++
        device.energySleep(config.sleepMinutes * 60_000L)
        spawnFails = 0
        watchdog.reset()
        return null
    }

    private fun verifyMerge(now: List<Features>, occupied: Set<Int>) {
        val p = pending ?: return
        pending = null
        val from = now.getOrNull(p.pair.from) ?: return
        val to = now.getOrNull(p.pair.to) ?: return
        fun same(a: Features, b: Features) = Similarity.score(a, b) >= config.similarity
        val outcome = when {
            p.pair.from !in occupied && p.pair.to in occupied && !same(to, p.toBefore) -> MergeOutcome.SUCCESS
            p.pair.from in occupied && p.pair.to in occupied && same(from, p.fromBefore) && same(to, p.toBefore) -> MergeOutcome.FAILED
            else -> MergeOutcome.AMBIGUOUS
        }
        if (outcome == MergeOutcome.SUCCESS) counters.merges++
        log("merge", "item ${p.pair.itemId}: $outcome")
        if (registry.recordMerge(p.pair.itemId, outcome)) {
            log("learn", "item ${p.pair.itemId} blocked for this session")
            // The unchanged screen is now explained, so it is not evidence of a freeze.
            watchdog.resetActionHistory()
        }
    }

    private fun discardObservation() {
        pending = null; acted = false; emptiesBeforeSpawn = null
        registry.clearFailures()
        watchdog.resetActionHistory()
    }

    /** Cats have no "claim all": open the rooms, tap each marked spot, return to the board. */
    private suspend fun catRound(board: Frame): Boolean {
        val cats = config.of(AnchorKind.CAT)
        if (cats.isEmpty() || clock.now() - lastCats < config.catIntervalMinutes * 60_000L) return false
        val open = config.of(AnchorKind.NAV_ROOMS).firstOrNull { it.matches(board) } ?: return false
        val back = config.of(AnchorKind.NAV_BOARD)
        if (back.isEmpty()) return false
        fsm.move(BotState.COLLECTING_CATS, "cat round")
        lastCats = clock.now()
        if (!tap(open.at)) return true
        inRooms = true
        device.pause(2000)
        val rooms = device.capture() ?: return true
        // Only tap cats once the rooms screen is positively recognised.
        val home = back.firstOrNull { it.matches(rooms) } ?: return true
        for (cat in cats) {
            pace()
            val current = device.capture() ?: return true
            if (!home.matches(current) || !tap(cat.at)) return true
        }
        pace()
        val current = device.capture() ?: return true
        if (home.matches(current)) tap(home.at)
        return true
    }

    private suspend fun pace() {
        var wait = limiter.waitMs()
        while (wait > 0 && active()) { device.pause(wait); wait = limiter.waitMs() }
    }

    private fun active() = !resetRequested && fsm.state != BotState.IDLE && fsm.state != BotState.PAUSED_ANOMALY

    private fun canAct(recovery: Boolean = false) = active() && limiter.waitMs() == 0L &&
        device.foregroundPackage() == GAME && (recovery || !device.inKnownAd())

    private suspend fun tap(at: PointN, recovery: Boolean = false): Boolean {
        if (!canAct(recovery)) return false
        val sent = device.tap(at, recovery)
        limiter.record()
        acted = sent
        return sent
    }

    private fun anomaly(kind: Anomaly, detail: String, force: Boolean = false): Halt? {
        counters.anomalies++
        log("anomaly", "$kind: $detail (state=${fsm.state}, learned=${registry.size})")
        if (!force && !config.pauseOnAnomaly) {
            watchdog.reset()
            return null
        }
        pending = null
        fsm.move(BotState.PAUSED_ANOMALY, kind.name)
        registry.save()
        return Halt.Anomalous(kind, detail)
    }

    companion object {
        const val MIN_MARKER_CONTRAST = 8.0
        const val GAME = "com.and.cgm.imi"
        private const val SPAWN_FAIL_LIMIT = 4
        private const val POPUP_LIMIT = 4
    }
}
