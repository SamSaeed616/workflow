package com.samsaeed.catbot.bot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class SafetyWatchdogTest {
    private val clock = FakeClock()
    private val dog = SafetyWatchdog(clock)
    private val mapper = GridMapper(Calibration())

    @Test fun identicalFramesDismissAtFiveThenStuckAtEight() {
        val print = ScreenPrint.of(TestScreens.blank())
        val verdicts = (0..8).map { dog.afterAction(print) }
        assertEquals(StuckVerdict.TRY_DISMISS, verdicts[5])
        assertEquals(StuckVerdict.STUCK, verdicts[8])
        assertEquals(7, verdicts.count { it == StuckVerdict.OK })
    }

    @Test fun oneChangedCellCountsAsProgress() {
        val a = ScreenPrint.of(TestScreens.blank())
        val b = ScreenPrint.of(TestScreens.board(mapper, mapOf(10 to 0)))
        assertFalse(a.sameAs(b))
        repeat(20) { assertEquals(StuckVerdict.OK, dog.afterAction(if (it % 2 == 0) a else b)) }
    }

    @Test fun fatalStringsMatchIgnoringCaseAndSpacing() {
        assertEquals("device time anomaly", dog.matchError(listOf("Device  time\nAnomaly detected.")))
        assertNotNull(dog.matchError(listOf("Energy recovery is temporarily affected.")))
        assertNull(dog.matchError(listOf("Serve", "Level 3")))
    }

    @Test fun foregroundLostOnlyAfterFifteenSecondsOutsideAds() {
        assertEquals(Foreground.AWAY, dog.foreground(isGame = false, inAd = false))
        clock.time = 15_000
        assertEquals(Foreground.AWAY, dog.foreground(isGame = false, inAd = false))
        clock.time = 15_001
        assertEquals(Foreground.LOST, dog.foreground(isGame = false, inAd = false))
        assertEquals(Foreground.AWAY, dog.foreground(isGame = false, inAd = true))
        assertEquals(Foreground.GAME, dog.foreground(isGame = true, inAd = false))
    }

    @Test fun missingBoardTimesOut() {
        assertFalse(dog.offBoard(true))
        clock.time = 90_001
        assertTrue(dog.offBoard(true))
        assertFalse(dog.offBoard(false))
    }

    @Test fun limiterSpacesGesturesAndCapsPerMinute() {
        val limiter = RateLimiter(clock, maxPerMinute = 40, random = Random(1))
        var sent = 0
        while (clock.time < 180_000) {
            val wait = limiter.waitMs()
            if (wait == 0L) {
                limiter.record(); sent++
                val pause = limiter.waitMs()
                assertTrue(pause >= 400)
            } else clock.time += wait
        }
        assertTrue("sent $sent", sent in 80..120)
    }

    @Test fun jitterAndDurationStayHumanLike() {
        val random = Random(7)
        repeat(500) {
            assertTrue(abs(GestureMath.jitter(500f, random) - 500f) in 3.999f..8.001f)
            assertTrue(GestureMath.tapDurationMs(random) in 45..95)
        }
    }
}
