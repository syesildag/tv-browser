package fr.salon.tv

import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import fr.salon.tv.core.MenuSteps
import fr.salon.tv.core.Nudge
import fr.salon.tv.page.Pointer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The trackpad of a Mac, through Salon Remote. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-xhdpi", application = android.app.Application::class)
class TrackpadTest {
    private val up = KeyEvent.KEYCODE_F1
    private val down = KeyEvent.KEYCODE_F2
    private val left = KeyEvent.KEYCODE_F3
    private val right = KeyEvent.KEYCODE_F4
    private val wide = 4

    private var atX = 0f
    private var atY = 0f
    private var scrolledX = 0f
    private var scrolledY = 0f
    private var opened = 0
    private var rests = 0

    private fun pointer(): Pointer {
        val context = RuntimeEnvironment.getApplication()
        val page = object : View(context) {
            override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
                if (event.action == MotionEvent.ACTION_HOVER_MOVE) { atX = event.x; atY = event.y }
                scrolledX += event.getAxisValue(MotionEvent.AXIS_HSCROLL)
                scrolledY -= event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                return true
            }
        }
        val pointer = Pointer(context) { page }
        pointer.onTopEdge = { opened++ }
        pointer.onRest = { _, _ -> rests++ }
        FrameLayout(context).apply { addView(pointer); measure(1920 or (1 shl 30), 1080 or (1 shl 30)); layout(0, 0, 1920, 1080) }
        pointer.moveTo(960f, 540f)
        atX = 960f
        atY = 540f
        return pointer
    }

    private fun Pointer.nudge(code: Int, times: Int) = repeat(times) { nudge(Nudge.of(code)!!); SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + 6) }
    private fun pause() = SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + 1000)

    @Test fun `the pointer moves exactly as far as it is told, and is not pulled to buttons`() {
        val pointer = pointer()
        pointer.nudge(right + wide, 10)
        pointer.nudge(down, 7)
        assertEquals(960f + 2 * 160, atX, 0.1f)
        assertEquals(540f + 2 * 14, atY, 0.1f)
        assertEquals(0, rests)
        assertEquals(0f, scrolledY, 0f)
    }

    @Test fun `pushing at the edge scrolls the page`() {
        val pointer = pointer()
        pointer.nudge(down + wide, 40)
        assertEquals(1079f, atY, 0.1f)
        assertTrue("$scrolledY", scrolledY in 6f..10f) // 640 dp, less the 270 to the edge, at 40 dp for 1
        assertEquals(0f, scrolledX, 0f)
        pointer.nudge(up + wide, 1)
        assertEquals(1079f - 32, atY, 0.1f)
    }

    @Test fun `only a new push at the top opens the bar`() {
        val pointer = pointer()
        pointer.nudge(up + wide, 40)
        assertEquals("a swipe that ends at the top", 0, opened)
        pause()
        pointer.nudge(up + wide, 2)
        assertEquals("too short", 0, opened)
        pointer.nudge(up + wide, 10)
        assertEquals(1, opened)
    }

    @Test fun `a late answer does not pull the pointer back`() {
        val pointer = pointer()
        pointer.nudge(right, 1)
        pointer.snap(960f, 540f, 900f, 500f)
        assertEquals(964f, atX, 0.1f)
        pointer.snap(964f, 540f, 970f, 541f)
        assertEquals(970f, atX, 0.1f)
    }

    @Test fun `other keys are no nudges`() {
        assertNull(Nudge.of(KeyEvent.KEYCODE_DPAD_UP))
        assertNull(Nudge.of(KeyEvent.KEYCODE_F9))
        assertEquals(Nudge(0, -2), Nudge.of(KeyEvent.KEYCODE_F1))
        assertEquals(Nudge(16, 0), Nudge.of(KeyEvent.KEYCODE_F8))
    }

    @Test fun `menus get calm single steps`() {
        val steps = MenuSteps()
        var now = 0L
        fun swipe(vararg codes: Int) = codes.toList().mapNotNull { now += 8; steps.move(Nudge.of(it)!!, now) }
        assertEquals(listOf(KeyEvent.KEYCODE_DPAD_RIGHT), swipe(*IntArray(14) { right }))
        now += 1000
        assertEquals("a crooked swipe stays straight", List(4) { KeyEvent.KEYCODE_DPAD_DOWN },
            swipe(*IntArray(16) { if (it % 4 == 3) left + wide else down + wide }))
        now += 1000
        assertEquals("a finger that only trembles", emptyList<Int>(), swipe(left, right, left, up, down, right, left))
    }

    /** The arrow itself goes through Android's own way for keys, which only a real TV has. */
    @Test fun `in the start screen the trackpad moves no pointer`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup().get()
        val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
        fun pointers(view: View): List<Pointer> =
            if (view is Pointer) listOf(view) else if (view is ViewGroup) (0 until view.childCount).flatMap { pointers(view.getChildAt(it)) } else emptyList()
        val pointer = pointers(root).single()
        val before = pointer.position
        repeat(40) {
            assertTrue(activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, right)))
            assertTrue(activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, right)))
        }
        assertEquals(before, pointer.position)
    }
}
