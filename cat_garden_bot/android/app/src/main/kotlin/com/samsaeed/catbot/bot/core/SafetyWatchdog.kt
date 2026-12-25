package com.samsaeed.catbot.bot.core

import kotlin.math.abs
import kotlin.random.Random

fun interface Clock { fun now(): Long }

enum class Anomaly { ERROR_TEXT, ERROR_SCREEN, STUCK_SCREEN, FOREGROUND_LOST, OFF_BOARD, POPUP_LIMIT, CAPTURE_FAILED, ENGINE_ERROR }

enum class StuckVerdict { OK, TRY_DISMISS, STUCK }

enum class Foreground { GAME, AWAY, LOST }

/** Coarse whole-screen signature, fine enough that a single merged cell registers as a change. */
class ScreenPrint private constructor(private val gray: IntArray) {
    fun sameAs(other: ScreenPrint): Boolean {
        var changed = 0
        for (i in gray.indices) if (abs(gray[i] - other.gray[i]) > 14) changed++
        return changed <= gray.size / 400
    }

    companion object {
        private const val W = 36
        private const val H = 72

        fun of(f: Frame): ScreenPrint {
            // Skip the status bar, whose clock and icons change on their own.
            val top = f.height / 25
            val t = f.thumb(RectPx(0, top, f.width, f.height - top), W, H)
            return ScreenPrint(IntArray(t.size) { luma(t[it]) })
        }
    }
}

class SafetyWatchdog(
    private val clock: Clock,
    private val dismissAfter: Int = 5,
    private val stuckAfter: Int = 8,
    private val foregroundTimeoutMs: Long = 15_000,
    private val offBoardTimeoutMs: Long = 90_000,
) {
    private var last: ScreenPrint? = null
    private var unchanged = 0
    private var awaySince: Long? = null
    private var offBoardSince: Long? = null
    var popupAttempts = 0
        private set
    private var nextPopupAt: Long? = null

    fun popupReady(): Boolean {
        val now = clock.now()
        return now >= (nextPopupAt ?: (now + 1800).also { nextPopupAt = it })
    }

    fun recordPopupAttempt() { popupAttempts++; nextPopupAt = clock.now() + 3000 }
    fun resetPopup() { popupAttempts = 0; nextPopupAt = null }
    fun resetActionHistory() { last = null; unchanged = 0 }

    /** Call once for each frame that follows a gesture. */
    fun afterAction(print: ScreenPrint): StuckVerdict {
        val previous = last
        if (previous != null && print.sameAs(previous)) unchanged++ else { unchanged = 0; last = print }
        return when {
            unchanged >= stuckAfter -> StuckVerdict.STUCK
            unchanged == dismissAfter -> StuckVerdict.TRY_DISMISS
            else -> StuckVerdict.OK
        }
    }

    fun foreground(isGame: Boolean, inAd: Boolean): Foreground {
        if (isGame) { awaySince = null; return Foreground.GAME }
        val now = clock.now()
        // Time inside a known ad does not count towards the timeout; gestures stay blocked regardless.
        if (inAd) { awaySince = null; return Foreground.AWAY }
        val since = awaySince ?: now.also { awaySince = it }
        return if (now - since > foregroundTimeoutMs) Foreground.LOST else Foreground.AWAY
    }

    /** True once the merge board has been missing for too long (crash, black screen, loading hang). */
    fun offBoard(missing: Boolean): Boolean {
        if (!missing) { offBoardSince = null; return false }
        val now = clock.now()
        val since = offBoardSince ?: now.also { offBoardSince = it }
        return now - since > offBoardTimeoutMs
    }

    fun matchError(texts: List<String>): String? {
        val haystack = texts.joinToString(" ").lowercase().replace(Regex("\\s+"), " ")
        return FATAL.firstOrNull { it in haystack }
    }

    fun reset() {
        resetActionHistory(); resetPopup(); awaySince = null; offBoardSince = null
    }

    companion object {
        val FATAL = listOf("device time anomaly", "network error", "update required", "energy recovery")
    }
}

/** Sliding one-minute window plus a random human-like pause between gestures. */
class RateLimiter(
    private val clock: Clock,
    private val maxPerMinute: Int = 40,
    private val random: Random = Random.Default,
) {
    private val stamps = ArrayDeque<Long>()
    private var nextAllowed = 0L

    /** Milliseconds to wait before the next gesture; 0 means it may run now. */
    fun waitMs(): Long {
        val now = clock.now()
        while (stamps.isNotEmpty() && now - stamps.first() >= 60_000) stamps.removeFirst()
        val window = if (stamps.size >= maxPerMinute) stamps.first() + 60_000 - now else 0
        return maxOf(window, nextAllowed - now, 0)
    }

    fun record() {
        val now = clock.now()
        stamps.addLast(now)
        nextAllowed = now + random.nextLong(900, 2201)
    }
}

object GestureMath {
    /** Offsets a coordinate by 4 to 8 px in a random direction. */
    fun jitter(v: Float, random: Random = Random.Default): Float {
        val d = 4f + random.nextFloat() * 4f
        return (v + if (random.nextBoolean()) d else -d).coerceAtLeast(0f)
    }

    fun tapDurationMs(random: Random = Random.Default): Long = random.nextLong(45, 96)
}
