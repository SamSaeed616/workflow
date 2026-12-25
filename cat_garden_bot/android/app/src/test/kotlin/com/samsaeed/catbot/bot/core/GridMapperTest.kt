package com.samsaeed.catbot.bot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class GridMapperTest {
    private val mapper = GridMapper(Calibration(4, 5, 0.1f, 0.2f, 0.9f, 0.6f))

    @Test fun centreOfFirstAndLastCell() {
        val first = mapper.center(0, 1000, 2000)
        assertEquals(180f, first.x, 0.01f)
        assertEquals(500f, first.y, 0.01f)
        val last = mapper.center(19, 1000, 2000)
        assertEquals(820f, last.x, 0.01f)
        assertEquals(1100f, last.y, 0.01f)
    }

    @Test fun innerRectIsSeventyPercentAndCentred() {
        assertEquals(RectPx(124, 430, 112, 140), mapper.innerRect(0, 1000, 2000))
    }

    @Test fun normalisedCentresScaleWithResolution() {
        assertEquals(mapper.center(7, 1080, 2400).x / 1080, mapper.center(7, 720, 1600).x / 720, 0.0001f)
    }

    @Test fun cellAtInvertsCentre() {
        for (i in 0 until mapper.cellCount) assertEquals(i, mapper.cellAt(mapper.centerN(i)))
        assertNull(mapper.cellAt(PointN(0.05f, 0.3f)))
    }

    @Test fun invalidInputIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { Calibration(left = 0.9f, right = 0.1f) }
        assertThrows(IllegalArgumentException::class.java) { mapper.centerN(20) }
    }
}
