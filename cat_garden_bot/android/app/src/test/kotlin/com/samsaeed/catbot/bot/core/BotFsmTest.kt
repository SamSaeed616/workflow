package com.samsaeed.catbot.bot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BotFsmTest {
    @Test fun normalCycle() {
        val seen = mutableListOf<BotState>()
        val fsm = BotFsm { _, to, _ -> seen.add(to) }
        assertTrue(fsm.move(BotState.SCANNING))
        assertTrue(fsm.move(BotState.MERGING))
        assertFalse(fsm.move(BotState.SPAWNING))
        assertTrue(fsm.move(BotState.SCANNING))
        assertEquals(listOf(BotState.SCANNING, BotState.MERGING, BotState.SCANNING), seen)
    }

    @Test fun actionsNeedAScanFirst() {
        assertFalse(BotFsm().move(BotState.MERGING))
    }

    @Test fun calibratingNeverActs() {
        val fsm = BotFsm()
        fsm.move(BotState.CALIBRATING)
        BotState.entries.filter { it != BotState.IDLE && it != BotState.CALIBRATING }
            .forEach { assertFalse(it.name, fsm.move(it)) }
        assertTrue(fsm.move(BotState.IDLE))
    }

    @Test fun anomalyIsStickyUntilStop() {
        val fsm = BotFsm()
        fsm.move(BotState.SCANNING)
        fsm.move(BotState.PAUSED_ANOMALY)
        assertFalse(fsm.move(BotState.SCANNING))
        assertTrue(fsm.move(BotState.IDLE))
        assertTrue(fsm.move(BotState.SCANNING))
    }
}
