package com.samsaeed.catbot.bot.core

enum class BotState {
    IDLE, CALIBRATING, SCANNING, CLOSING_POPUP, CLAIMING_ORDERS, COLLECTING_CATS,
    MERGING, SPAWNING, BOARD_FULL_RECOVERY, ENERGY_SLEEP, PAUSED_ANOMALY
}

class BotFsm(private val onChange: (BotState, BotState, String) -> Unit = { _, _, _ -> }) {
    @Volatile
    var state = BotState.IDLE
        private set

    private val actions = setOf(
        BotState.CLOSING_POPUP, BotState.CLAIMING_ORDERS, BotState.COLLECTING_CATS,
        BotState.MERGING, BotState.SPAWNING, BotState.BOARD_FULL_RECOVERY, BotState.ENERGY_SLEEP,
    )

    fun canMove(from: BotState, to: BotState): Boolean = when {
        to == from -> true
        to == BotState.IDLE -> true
        from == BotState.PAUSED_ANOMALY -> false // only an explicit stop leaves an anomaly
        to == BotState.PAUSED_ANOMALY -> from != BotState.IDLE && from != BotState.CALIBRATING
        from == BotState.IDLE -> to == BotState.CALIBRATING || to == BotState.SCANNING
        from == BotState.CALIBRATING -> false
        from == BotState.SCANNING -> to in actions
        else -> to == BotState.SCANNING // every action is followed by a fresh scan
    }

    /** Starts the next scan, atomically refusing if the bot has been stopped meanwhile. */
    @Synchronized
    fun rescan(): Boolean = state != BotState.IDLE && move(BotState.SCANNING)

    @Synchronized
    fun move(to: BotState, reason: String = ""): Boolean {
        val from = state
        if (!canMove(from, to)) return false
        if (from != to) { state = to; onChange(from, to, reason) }
        return true
    }
}
