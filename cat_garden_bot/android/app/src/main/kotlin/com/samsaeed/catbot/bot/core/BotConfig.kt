package com.samsaeed.catbot.bot.core

enum class AnchorKind { BOARD_MARKER, ORDER_READY, GENERATOR, CLOSE_BUTTON, ERROR_SCREEN, NAV_ROOMS, NAV_BOARD, CAT, LOCKED_BOX }

/** A point the user marked on the game screen, with the image found there at that moment. */
class Anchor(val kind: AnchorKind, val at: PointN, val features: Features) {
    fun toMap(): Map<String, Any> =
        mapOf("kind" to kind.name, "x" to at.x, "y" to at.y, "f" to features.toMap())

    fun matches(frame: Frame, threshold: Double = 0.88): Boolean =
        Similarity.score(Features.of(frame, rect(at, frame.width, frame.height)), features) >= threshold

    companion object {
        fun rect(at: PointN, w: Int, h: Int): RectPx {
            val side = (w * 0.08f).toInt().coerceAtLeast(8)
            return RectPx((at.x * w).toInt() - side / 2, (at.y * h).toInt() - side / 2, side, side)
        }

        fun capture(kind: AnchorKind, at: PointN, frame: Frame) =
            Anchor(kind, at, Features.of(frame, rect(at, frame.width, frame.height)))

        fun fromMap(m: Map<*, *>): Anchor? {
            val kind = AnchorKind.entries.firstOrNull { it.name == m["kind"] } ?: return null
            val features = Features.fromMap(m["f"] as? Map<*, *> ?: return null) ?: return null
            return Anchor(kind, PointN(m.num("x", 0.0).toFloat(), m.num("y", 0.0).toFloat()), features)
        }
    }
}

data class BotConfig(
    val calibration: Calibration = Calibration(),
    val anchors: List<Anchor> = emptyList(),
    val dragMs: Long = 320,
    val similarity: Double = 0.90,
    val emptyContrast: Double = 12.0,
    val spawnThreshold: Int = 3,
    val sleepMinutes: Int = 90,
    val catIntervalMinutes: Int = 30,
    val allowPopupClose: Boolean = true,
    val pauseOnAnomaly: Boolean = true,
    val volumeKill: Boolean = false,
    val debugOverlay: Boolean = false,
    val wakeNotification: Boolean = true,
    val allowCornerClose: Boolean = false,
) {
    fun of(kind: AnchorKind) = anchors.filter { it.kind == kind }

    fun toMap(includeAnchorImages: Boolean = true): Map<String, Any> = mapOf(
        "rows" to calibration.rows, "cols" to calibration.cols,
        "left" to calibration.left, "top" to calibration.top,
        "right" to calibration.right, "bottom" to calibration.bottom,
        "dragMs" to dragMs, "similarity" to similarity, "emptyContrast" to emptyContrast,
        "spawnThreshold" to spawnThreshold, "sleepMinutes" to sleepMinutes,
        "catIntervalMinutes" to catIntervalMinutes, "allowPopupClose" to allowPopupClose,
        "pauseOnAnomaly" to pauseOnAnomaly, "volumeKill" to volumeKill,
        "allowCornerClose" to allowCornerClose, "debugOverlay" to debugOverlay, "wakeNotification" to wakeNotification,
        "anchors" to if (includeAnchorImages) anchors.map { it.toMap() }
        else anchors.map { mapOf("kind" to it.kind.name, "x" to it.at.x, "y" to it.at.y) },
    )

    /** Applies the settings present in [m]; anchors are managed separately. Throws on invalid bounds. */
    fun merged(m: Map<*, *>): BotConfig {
        val c = calibration
        return copy(
            calibration = Calibration(
                m.int("rows", c.rows), m.int("cols", c.cols),
                m.num("left", c.left.toDouble()).toFloat(), m.num("top", c.top.toDouble()).toFloat(),
                m.num("right", c.right.toDouble()).toFloat(), m.num("bottom", c.bottom.toDouble()).toFloat(),
            ),
            dragMs = m.num("dragMs", dragMs.toDouble()).toLong().coerceIn(260, 380),
            similarity = m.num("similarity", similarity).coerceIn(0.5, 0.999),
            emptyContrast = m.num("emptyContrast", emptyContrast).coerceIn(1.0, 80.0),
            spawnThreshold = m.int("spawnThreshold", spawnThreshold).coerceIn(2, 399),
            sleepMinutes = m.int("sleepMinutes", sleepMinutes).coerceIn(5, 480),
            catIntervalMinutes = m.int("catIntervalMinutes", catIntervalMinutes).coerceIn(5, 480),
            allowPopupClose = m.bool("allowPopupClose", allowPopupClose),
            pauseOnAnomaly = m.bool("pauseOnAnomaly", pauseOnAnomaly),
            volumeKill = m.bool("volumeKill", volumeKill),
            debugOverlay = m.bool("debugOverlay", debugOverlay),
            allowCornerClose = m.bool("allowCornerClose", allowCornerClose),
            wakeNotification = m.bool("wakeNotification", wakeNotification),
        )
    }

    companion object {
        fun fromJson(text: String?): BotConfig {
            if (text.isNullOrBlank()) return BotConfig()
            return try {
                val m = Json.decode(text) as Map<*, *>
                val anchors = (m["anchors"] as? List<*>).orEmpty()
                    .mapNotNull { (it as? Map<*, *>)?.let(Anchor::fromMap) }
                BotConfig().merged(m).copy(anchors = anchors)
            } catch (e: RuntimeException) {
                BotConfig()
            }
        }
    }
}
