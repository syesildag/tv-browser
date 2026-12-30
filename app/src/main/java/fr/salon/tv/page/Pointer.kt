package fr.salon.tv.page

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import fr.salon.tv.core.Nudge
import kotlin.math.abs
import kotlin.math.min

/**
 * The arrow on the screen. It is moved with the remote's arrow keys and touches the view below it.
 */
class Pointer(context: Context, private val target: () -> View?) : View(context), Choreographer.FrameCallback {
    /** Called when Up is pressed while the pointer is already at the top edge. */
    var onTopEdge: (() -> Unit)? = null
    /** Called when the pointer stops, so that it can be drawn to a nearby button. */
    var onRest: ((x: Float, y: Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private var px = -1f
    private var py = -1f
    val position get() = px to py
    private var dx = 0
    private var dy = 0
    private var since = 0L
    private var lastFrame = 0L
    private var lastScroll = 0L
    private var pressedAt = 0L
    private var lastNudge = 0L
    /** How far the trackpad has pushed up since it began at the top edge, or -1 if it began elsewhere. */
    private var pushedUp = -1f
    private var overX = 0f
    private var overY = 0f

    private val shape = Path().apply {
        // A classic arrow, in dp from its tip.
        val points = listOf(0f to 0f, 0f to 22f, 5.2f to 17f, 8.6f to 25f, 12.4f to 23.4f, 9f to 15.6f, 16f to 15.6f)
        points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * density, y * density) else lineTo(x * density, y * density) }
        close()
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeJoin = Paint.Join.ROUND
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        if (px < 0) { px = w / 2f; py = h / 2f }
        px = px.coerceIn(0f, w - 1f)
        py = py.coerceIn(0f, h - 1f)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.translate(px, py)
        canvas.drawPath(shape, edge)
        canvas.drawPath(shape, fill)
    }

    /** Returns true if the key was for the pointer. */
    fun onKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> steer(-1, 0, event)
            KeyEvent.KEYCODE_DPAD_RIGHT -> steer(1, 0, event)
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (down && event.repeatCount == 0 && py <= 1f) onTopEdge?.invoke()
                steer(0, -1, event)
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> steer(0, 1, event)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> when {
                down && event.repeatCount == 0 -> { pressedAt = SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN) }
                !down && pressedAt > 0 -> { touch(MotionEvent.ACTION_UP); pressedAt = 0 }
            }
            else -> return false
        }
        return true
    }

    private fun steer(x: Int, y: Int, event: KeyEvent) {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount > 0) return
            val still = dx == 0 && dy == 0
            if (x != 0) dx = x else dy = y
            if (still) {
                since = SystemClock.uptimeMillis()
                lastFrame = 0
                Choreographer.getInstance().postFrameCallback(this)
            }
            // Even the shortest press moves a little.
            move(x * STEP * density, y * STEP * density)
        } else {
            if (x != 0) dx = 0 else dy = 0
            if (dx == 0 && dy == 0) onRest?.invoke(px, py)
        }
    }

    /** Follows the trackpad exactly. At the edge the rest of the way scrolls the page. */
    fun nudge(by: Nudge) {
        val now = SystemClock.uptimeMillis()
        if (now - lastNudge > 350) {
            overX = 0f
            overY = 0f
            pushedUp = if (py <= 1f) 0f else -1f
        }
        lastNudge = now
        val wantX = px + by.x * density
        val wantY = py + by.y * density
        moveTo(wantX, wantY)
        overX += wantX - px
        overY += wantY - py
        // Only a new push at the top opens the bar, not a swipe that happens to end there.
        if (by.y > 0) pushedUp = -1f
        if (pushedUp >= 0f && by.y < 0) {
            pushedUp -= by.y
            if (pushedUp >= 40f) { pushedUp = -1f; onTopEdge?.invoke() }
        }
        if (now - lastScroll < 30 || abs(overX) + abs(overY) < density) return
        lastScroll = now
        val one = 40 * density // A mouse wheel moves the page by 64 dp for 1, which feels slow under a finger.
        scrollBy(overX / one, overY / one)
        overX = 0f
        overY = 0f
    }

    /** To a button near [x], [y], but only if the pointer is still there when the page has answered. */
    fun snap(x: Float, y: Float, toX: Float, toY: Float) {
        if (px == x && py == y && dx == 0 && dy == 0) moveTo(toX, toY)
    }

    /** Lets go of all keys, for when something else takes them over. */
    fun release() {
        dx = 0
        dy = 0
        if (pressedAt > 0) touch(MotionEvent.ACTION_CANCEL)
        pressedAt = 0
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(nanos: Long) {
        if (dx == 0 && dy == 0 || !isAttachedToWindow) return
        val seconds = if (lastFrame == 0L) 0f else min((nanos - lastFrame) / 1e9f, 0.05f)
        lastFrame = nanos
        val held = (SystemClock.uptimeMillis() - since) / 1000f
        val speed = (SLOW + (FAST - SLOW) * min(held / 1.1f, 1f)) * density * seconds
        move(dx * speed, dy * speed)
        val bottom = dy > 0 && py >= height - 1f
        val top = dy < 0 && py <= 0f
        val side = dx < 0 && px <= 0f || dx > 0 && px >= width - 1f
        if ((bottom || top || side) && held > 0.12f) scroll(held)
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun move(byX: Float, byY: Float) = moveTo(px + byX, py + byY)

    fun moveTo(x: Float, y: Float) {
        val nx = x.coerceIn(0f, maxOf(width - 1f, 0f))
        val ny = y.coerceIn(0f, maxOf(height - 1f, 0f))
        if (abs(nx - px) < 0.01f && abs(ny - py) < 0.01f) return
        px = nx
        py = ny
        invalidate()
        if (pressedAt > 0) touch(MotionEvent.ACTION_MOVE) else hover()
    }

    private fun scroll(held: Float) {
        val now = SystemClock.uptimeMillis()
        if (now - lastScroll < 60) return
        lastScroll = now
        val amount = 0.5f + min(held, 2f) * 0.5f
        scrollBy(dx * amount, dy * amount)
    }

    private fun scrollBy(x: Float, y: Float) =
        send(MotionEvent.ACTION_SCROLL) { it.setAxisValue(MotionEvent.AXIS_VSCROLL, -y); it.setAxisValue(MotionEvent.AXIS_HSCROLL, x) }

    private fun hover() = send(MotionEvent.ACTION_HOVER_MOVE) {}

    private fun send(action: Int, fill: (MotionEvent.PointerCoords) -> Unit) {
        val view = target() ?: return
        val now = SystemClock.uptimeMillis()
        val kind = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
        // At the very edge there may be a border that does not scroll; aim slightly inside.
        val inset = 8 * density
        val at = arrayOf(MotionEvent.PointerCoords().apply {
            x = if (action == MotionEvent.ACTION_SCROLL) px.coerceIn(inset, maxOf(width - inset, inset)) else px
            y = if (action == MotionEvent.ACTION_SCROLL) py.coerceIn(inset, maxOf(height - inset, inset)) else py
            fill(this)
        })
        val event = MotionEvent.obtain(now, now, action, 1, kind, at, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        view.dispatchGenericMotionEvent(event)
        event.recycle()
    }

    private fun touch(action: Int) {
        val view = target() ?: return
        val event = MotionEvent.obtain(pressedAt, SystemClock.uptimeMillis(), action, px, py, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    private companion object {
        // In dp, or dp per second.
        const val STEP = 7f
        const val SLOW = 160f
        const val FAST = 820f
    }
}
