package fr.salon.tv.core

import android.view.KeyEvent
import kotlin.math.abs

/**
 * A small movement on a trackpad, as Salon Remote on a Mac sends it. The TV's remote control service only passes on keys, so
 * F1 to F8, which no TV remote has, stand for 2 or 16 dp in a direction. What they do depends on what is on the screen.
 */
data class Nudge(val x: Int, val y: Int) {
    companion object {
        fun of(keyCode: Int): Nudge? {
            val index = keyCode - KeyEvent.KEYCODE_F1
            if (index !in 0..7) return null
            val way = if (index < 4) 2 else 16
            return when (index % 4) { 0 -> Nudge(0, -way); 1 -> Nudge(0, way); 2 -> Nudge(-way, 0); else -> Nudge(way, 0) }
        }
    }
}

/** Turns nudges into single arrow keys, for menus. */
class MenuSteps {
    private var x = 0f
    private var y = 0f
    private var last = -GAP
    /** The direction of this swipe. To change it needs a clear movement, so that a crooked swipe stays straight. */
    private var across: Boolean? = null

    /** Returns the arrow key to press now, if any. [now] is in milliseconds. */
    fun move(nudge: Nudge, now: Long): Int? {
        if (now - last >= GAP) { x = 0f; y = 0f; across = null }
        last = now
        if (x * nudge.x < 0) x = 0f
        if (y * nudge.y < 0) y = 0f
        x += nudge.x
        y += nudge.y
        val next = abs(x) > abs(y)
        val way = when (across) { null -> 24f; next -> 48f; else -> 64f }
        if (maxOf(abs(x), abs(y)) < way) return null
        across = next
        val key = when {
            next -> if (x > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            else -> if (y > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
        }
        x = 0f
        y = 0f
        return key
    }

    private companion object { const val GAP = 350L }
}
