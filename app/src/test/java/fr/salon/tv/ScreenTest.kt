package fr.salon.tv

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import fr.salon.tv.home.HomeView
import fr.salon.tv.page.PageView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

/** The screen without a web page: the test computer has no web engine. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-xhdpi", application = android.app.Application::class)
class ScreenTest {
    private val link = Intent(Intent.ACTION_VIEW, Uri.parse("https://films.test/a"))
    private fun start(intent: Intent) = Robolectric.buildActivity(MainActivity::class.java, intent)
    private inline fun <reified T : View> MainActivity.find(): T {
        val root = findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
        return (0 until root.childCount).map(root::getChildAt).filterIsInstance<T>().single()
    }
    private val MainActivity.onHome get() = find<HomeView>().visibility == View.VISIBLE

    @Test fun `an old link is not opened again`() {
        assertTrue("restored", start(link).create(Bundle()).get().onHome)
        val recent = Intent(link).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        assertTrue("from the recent apps", start(recent).create().get().onHome)
    }

    @Test fun `nothing loads while the app is not on the screen`() {
        val screen = start(Intent(Intent.ACTION_MAIN)).setup().pause().stop()
        val activity = screen.get()
        activity.openPage("https://films.test/a")
        assertFalse(activity.onHome)
        assertEquals("no web view yet", null, activity.find<PageView>().content as WebView?)
        activity.home()
        screen.start().resume()
        assertTrue(activity.onHome)
        assertEquals("the user left it", null, activity.find<PageView>().content as WebView?)
        screen.pause().stop().destroy()
    }

    @Test fun `questions of a page do not pile up`() {
        val activity = start(Intent(Intent.ACTION_MAIN)).setup().get()
        val answers = mutableListOf<Boolean?>()
        activity.askProtectedVideo("films.test", answers::add)
        val question = ShadowAlertDialog.getLatestAlertDialog()
        activity.askProtectedVideo("other.test", answers::add)
        activity.askNewPage("https://other.test/") { throw AssertionError() }
        activity.onInsecure("https://other.test/")
        assertEquals(question, ShadowAlertDialog.getLatestAlertDialog())
        assertEquals(listOf<Boolean?>(null), answers)
        question.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        activity.askProtectedVideo("films.test", answers::add)
        assertEquals("allowed for this site from now on", listOf(null, true, true), answers)
    }
}
