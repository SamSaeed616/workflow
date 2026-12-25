package com.samsaeed.catbot.bot

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display

object Screen {
    /** Full physical size in the current rotation; usable from services. */
    @Suppress("DEPRECATION")
    fun size(context: Context): Pair<Int, Int> {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = DisplayMetrics().also { display.getRealMetrics(it) }
        return metrics.widthPixels to metrics.heightPixels
    }
}
