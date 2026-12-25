package com.samsaeed.catbot.bot.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BotEngineTest {
    private val clock = FakeClock()
    private val cal = Calibration(rows = 3, cols = 3)
    private val mapper = GridMapper(cal)
    private val registry = SelfLearningRegistry()

    private inner class FakeDevice : Device {
        var pkg = BotEngine.GAME
        var texts = emptyList<String>()
        var markerVisible = true
        var ad = false
        var items = mapOf<Int, Int>()
        var mergeWorks = true
        val drags = mutableListOf<Pair<PointN, PointN>>()
        val taps = mutableListOf<PointN>()
        var slept = 0L

        override fun foregroundPackage() = pkg
        override fun inKnownAd() = ad
        override fun screenTexts() = texts
        override fun closeControl(): PointN? = null
        override suspend fun capture() = screen()
        override suspend fun tap(at: PointN, recovery: Boolean) = true.also { taps.add(at) }
        override suspend fun drag(from: PointN, to: PointN, durationMs: Long): Boolean {
            drags.add(from to to)
            if (mergeWorks) {
                val a = mapper.cellAt(from)!!
                val b = mapper.cellAt(to)!!
                items = items - a + (b to items.getValue(b) + 1)
            }
            return true
        }
        var backs = 0
        override suspend fun back() { backs++ }
        override suspend fun pause(ms: Long) { clock.time += ms }
        override suspend fun energySleep(ms: Long) { slept += ms; clock.time += ms }

        fun screen(): Frame {
            val f = TestScreens.board(mapper, items)
            if (markerVisible) TestScreens.fill(f, Anchor.rect(MARKER, f.width, f.height), TestScreens.item(2))
            return f
        }
    }

    private val device = FakeDevice()

    private fun engine(vararg extra: AnchorKind): BotEngine {
        val frame = device.screen()
        val anchors = mutableListOf(Anchor.capture(AnchorKind.BOARD_MARKER, MARKER, frame))
        extra.forEach { anchors.add(Anchor.capture(it, mapper.centerN(8), frame)) }
        return BotEngine(device, registry, clock, { _, _ -> }).also {
            it.config = BotConfig(calibration = cal, anchors = anchors)
            it.start()
        }
    }

    @Test fun mergesAndConfirmsTheResult() = runBlocking {
        device.items = mapOf(0 to 0, 1 to 0)
        val e = engine()
        assertNull(e.step())
        assertEquals(1, device.drags.size)
        e.step()
        assertEquals(1, e.counters.merges)
    }

    @Test fun learnsUnmergeableAfterThreeFailures() = runBlocking {
        device.items = mapOf(0 to 0, 1 to 0)
        device.mergeWorks = false
        val e = engine()
        repeat(8) { e.step() }
        assertEquals(3, device.drags.size)
        assertFalse(registry.canMerge(1))
    }

    @Test fun neverGesturesOutsideTheGame() = runBlocking {
        device.items = mapOf(0 to 0, 1 to 0)
        val e = engine()
        device.pkg = "com.android.launcher"
        var halt: Halt? = null
        var steps = 0
        while (halt == null && steps++ < 30) halt = e.step()
        assertEquals(Anomaly.FOREGROUND_LOST, (halt as Halt.Anomalous).anomaly)
        assertTrue(device.drags.isEmpty() && device.taps.isEmpty())
        assertEquals(BotState.PAUSED_ANOMALY, e.fsm.state)
    }

    @Test fun errorTextPausesImmediately() = runBlocking {
        val e = engine()
        device.texts = listOf("Device time anomaly detected.")
        assertEquals(Anomaly.ERROR_TEXT, (e.step() as Halt.Anomalous).anomaly)
        assertNull(e.step())
        assertTrue(device.taps.isEmpty())
    }

    @Test fun depletedGeneratorLeadsToSleepNotStuck() = runBlocking {
        val e = engine(AnchorKind.GENERATOR)
        var steps = 0
        while (device.slept == 0L && steps++ < 20) assertNull(e.step())
        assertEquals(4, device.taps.size)
        assertEquals(90 * 60_000L, device.slept)
    }

    @Test fun fullBoardWithoutMergesAsksForHelp() = runBlocking {
        device.items = (0 until 9).associateWith { it % 3 }
        device.mergeWorks = false
        val e = engine()
        (0 until 3).forEach { registry.classify(TestScreens.features(it)) }
        // Make every learned item unmergeable so no pair remains.
        e.step()
        registry.all().forEach { item -> repeat(3) { registry.recordMerge(item.id, MergeOutcome.FAILED) } }
        var halt: Halt? = null
        var steps = 0
        while (halt == null && steps++ < 5) halt = e.step()
        assertEquals(Halt.BoardFull, halt)
    }

    @Test fun neverSendsBackWhileTheBoardIsVisible() = runBlocking {
        device.items = mapOf(0 to 0, 1 to 1)
        val e = engine(AnchorKind.ORDER_READY)
        // An order badge that never clears: the screen stays identical after every tap.
        var halt: Halt? = null
        var steps = 0
        while (halt == null && steps++ < 15) halt = e.step()
        assertEquals(Anomaly.STUCK_SCREEN, (halt as Halt.Anomalous).anomaly)
        assertEquals(0, device.backs)
    }

    @Test fun flatSavedMarkerNeverAllowsAScan() = runBlocking {
        val e = engine(AnchorKind.GENERATOR)
        device.markerVisible = false
        e.config = e.config.copy(anchors = listOf(Anchor.capture(AnchorKind.BOARD_MARKER, MARKER, device.screen())))
        e.debug = { error("invalid board was scanned") }
        assertNull(e.step())
        assertEquals(BotState.CLOSING_POPUP, e.fsm.state)
    }

    @Test fun calibratedBoxesAreOccupiedButNotMergeCandidates() = runBlocking {
        val e = engine()
        device.items = mapOf(0 to 0, 1 to 0)
        val frame = device.screen()
        val box = Anchor(AnchorKind.LOCKED_BOX, mapper.centerN(0), Features.of(frame, mapper.innerRect(0, frame.width, frame.height)))
        e.config = e.config.copy(anchors = e.config.anchors + box)
        assertNull(e.step())
        assertTrue(device.drags.isEmpty())
        assertEquals(0, registry.size)
    }

    @Test fun missingMarkerNeverScansAndRecoveryHasAFirmCap() = runBlocking {
        val e = engine(AnchorKind.GENERATOR)
        e.config = e.config.copy(pauseOnAnomaly = false)
        device.markerVisible = false
        var scans = 0
        e.debug = { scans++ }
        var halt: Halt? = null
        repeat(30) { if (halt == null) halt = e.step() }
        assertEquals(Anomaly.POPUP_LIMIT, (halt as Halt.Anomalous).anomaly)
        assertEquals(4, device.backs)
        assertEquals(0, scans)
        assertTrue(device.drags.isEmpty() && device.taps.isEmpty())
    }

    @Test fun knownAdWithAMatchingMarkerDoesNotSpawn() = runBlocking {
        val e = engine(AnchorKind.GENERATOR)
        device.ad = true
        assertNull(e.step())
        assertEquals(BotState.CLOSING_POPUP, e.fsm.state)
        assertTrue(device.taps.isEmpty())
    }

    @Test fun stoppedEngineStaysStopped() = runBlocking {
        val e = engine()
        e.stop()
        assertNull(e.step())
        assertEquals(BotState.IDLE, e.fsm.state)
    }

    @Test fun configRoundTrips() {
        val frame = device.screen()
        val config = BotConfig(calibration = cal, anchors = listOf(Anchor.capture(AnchorKind.CAT, MARKER, frame)))
        val back = BotConfig.fromJson(Json.encode(config.toMap()))
        assertEquals(cal, back.calibration)
        assertTrue(back.anchors.single().matches(frame))
    }

    private companion object { val MARKER = PointN(0.5f, 0.1f) }
}
