package com.samsaeed.catbot.bot.core

/** Synthetic screens: a textured background with simple, distinct "items" drawn on the grid. */
object TestScreens {
    const val W = 360
    const val H = 640
    private const val BACKGROUND = 0xFFE8D8B0.toInt()

    fun blank() = Frame(W, H, IntArray(W * H) { BACKGROUND })

    fun fill(frame: Frame, r: RectPx, color: (Int, Int) -> Int) {
        for (y in 0 until r.height) for (x in 0 until r.width) {
            val px = r.left + x
            val py = r.top + y
            if (px in 0 until frame.width && py in 0 until frame.height) {
                frame.pixels[py * frame.width + px] = color(x * 100 / r.width, y * 100 / r.height)
            }
        }
    }

    /** Pattern and colour both depend on [kind]; [glow] brightens it like a pulse animation. */
    fun item(kind: Int, glow: Int = 0): (Int, Int) -> Int = { x, y ->
        val base = intArrayOf(0xC03030, 0x3060C0, 0x30A040)[kind % 3]
        val on = when (kind % 3) {
            0 -> (x - 50) * (x - 50) + (y - 50) * (y - 50) < 900
            1 -> x in 30..70
            else -> y < x
        }
        val c = if (on) base else 0x303030
        fun ch(s: Int) = (((c shr s) and 255) + glow).coerceAtMost(255)
        (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    fun board(mapper: GridMapper, items: Map<Int, Int>, frame: Frame = blank()): Frame {
        for ((cell, kind) in items) fill(frame, mapper.innerRect(cell, W, H), item(kind))
        return frame
    }

    fun features(kind: Int, glow: Int = 0): Features {
        val f = blank()
        val r = RectPx(100, 100, 40, 40)
        fill(f, r, item(kind, glow))
        return Features.of(f, r)
    }
}

class FakeClock(var time: Long = 0) : Clock {
    override fun now() = time
}
