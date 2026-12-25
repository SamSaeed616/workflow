package com.samsaeed.catbot.bot.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** An ARGB screenshot held as plain ints (no Android Bitmap, so nothing to leak). */
class Frame(val width: Int, val height: Int, val pixels: IntArray) {
    init { require(width > 0 && height > 0 && pixels.size == width * height) }

    fun pixel(x: Int, y: Int) = pixels[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)]

    /** Box-averaged RGB thumbnail of a region, sampling at most 4x4 pixels per output pixel. */
    fun thumb(r: RectPx, outW: Int, outH: Int): IntArray = IntArray(outW * outH) { i ->
        val ox = i % outW
        val oy = i / outW
        val x0 = r.left + ox * r.width / outW
        val y0 = r.top + oy * r.height / outH
        val x1 = max(x0 + 1, r.left + (ox + 1) * r.width / outW)
        val y1 = max(y0 + 1, r.top + (oy + 1) * r.height / outH)
        val sx = max(1, (x1 - x0) / 4)
        val sy = max(1, (y1 - y0) / 4)
        var red = 0; var green = 0; var blue = 0; var n = 0
        for (y in y0 until y1 step sy) for (x in x0 until x1 step sx) {
            val p = pixel(x, y)
            red += (p shr 16) and 255; green += (p shr 8) and 255; blue += p and 255; n++
        }
        (red / n shl 16) or (green / n shl 8) or (blue / n)
    }
}

fun luma(rgb: Int): Int = (((rgb shr 16) and 255) * 299 + ((rgb shr 8) and 255) * 587 + (rgb and 255) * 114) / 1000

/** Compact signature of an image patch. */
class Features(val r: Int, val g: Int, val b: Int, val hash: Long, val thumb: IntArray) {
    /** Standard deviation of brightness; flat (empty) cells score low. */
    val contrast: Double
        get() {
            val mean = thumb.average()
            return sqrt(thumb.sumOf { (it - mean) * (it - mean) } / thumb.size)
        }

    fun toMap(): Map<String, Any> =
        mapOf("r" to r, "g" to g, "b" to b, "hash" to java.lang.Long.toHexString(hash), "thumb" to thumb.toList())

    companion object {
        const val SIDE = 16

        fun of(frame: Frame, rect: RectPx): Features {
            val rgb = frame.thumb(rect, SIDE, SIDE)
            var r = 0; var g = 0; var b = 0
            for (p in rgb) { r += (p shr 16) and 255; g += (p shr 8) and 255; b += p and 255 }
            val gray = IntArray(rgb.size) { luma(rgb[it]) }
            return Features(r / rgb.size, g / rgb.size, b / rgb.size, dHash(frame, rect), gray)
        }

        /** 8x8 difference hash: one bit per horizontal brightness step. */
        fun dHash(frame: Frame, rect: RectPx): Long {
            val t = frame.thumb(rect, 9, 8)
            var h = 0L
            for (y in 0 until 8) for (x in 0 until 8) {
                if (luma(t[y * 9 + x]) > luma(t[y * 9 + x + 1]) + 2) h = h or (1L shl (y * 8 + x))
            }
            return h
        }

        fun fromMap(m: Map<*, *>): Features? {
            val thumb = (m["thumb"] as? List<*>)?.map { (it as? Number)?.toInt() ?: return null } ?: return null
            if (thumb.size != SIDE * SIDE) return null
            val hash = (m["hash"] as? String)?.let { runCatching { java.lang.Long.parseUnsignedLong(it, 16) }.getOrNull() }
                ?: return null
            return Features(m.int("r", 0), m.int("g", 0), m.int("b", 0), hash, thumb.toIntArray())
        }
    }
}

object Similarity {
    fun color(a: Features, b: Features): Double =
        1.0 - (abs(a.r - b.r) + abs(a.g - b.g) + abs(a.b - b.b)) / (3 * 255.0)

    fun hash(a: Features, b: Features): Double = 1.0 - java.lang.Long.bitCount(a.hash xor b.hash) / 64.0

    fun mse(a: Features, b: Features): Double =
        a.thumb.indices.sumOf { val d = (a.thumb[it] - b.thumb[it]).toDouble(); d * d } / a.thumb.size

    /** Normalised cross-correlation mapped to [0,1]; unaffected by a uniform glow. */
    fun correlation(a: Features, b: Features): Double {
        val ma = a.thumb.average()
        val mb = b.thumb.average()
        var num = 0.0; var da = 0.0; var db = 0.0
        for (i in a.thumb.indices) {
            val x = a.thumb[i] - ma
            val y = b.thumb[i] - mb
            num += x * y; da += x * x; db += y * y
        }
        if (da < 1e-6 || db < 1e-6) return if (da < 1e-6 && db < 1e-6) 1.0 - abs(ma - mb) / 255.0 else 0.0
        return max(0.0, num / sqrt(da * db))
    }

    /** Weighted score in [0,1]. A clear colour difference vetoes a match: merge tiers often share a shape. */
    fun score(a: Features, b: Features): Double {
        val c = color(a, b)
        val s = 0.3 * c + 0.2 * hash(a, b) + 0.5 * correlation(a, b)
        return if (c < 0.92) s * c * c else s
    }
}
