package fr.salon.tv

import fr.salon.tv.blocker.ListCheck
import fr.salon.tv.blocker.RequestTypes
import fr.salon.tv.core.Address
import fr.salon.tv.core.BackAction
import fr.salon.tv.core.BackRules
import fr.salon.tv.core.DialogAnswer
import fr.salon.tv.core.DialogLimit
import fr.salon.tv.core.PopupAction
import fr.salon.tv.core.Popups
import fr.salon.tv.core.Presses
import fr.salon.tv.player.VideoRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private fun open(text: String) = Address.resolve(text, "https://s.test/?q=")

    @Test fun `typed addresses are opened`() {
        assertEquals("https://arte.tv/", open("arte.tv"))
        assertEquals("https://www.arte.tv/fr/videos/?a=1#x", open(" www.arte.tv/fr/videos/?a=1#x "))
        assertEquals("http://192.168.1.10:8080/", open("192.168.1.10:8080"))
        assertEquals("http://localhost:8099/a", open("localhost:8099/a"))
        assertEquals("https://a.b/c%20d", open("  https://a.b/c d "))
        assertEquals("http://a.b/", open("HTTP://A.b"))
        assertEquals("https://éducation.fr/", open("éducation.fr"))
    }

    @Test fun `other text is searched`() {
        assertEquals("https://s.test/?q=film+fran%C3%A7ais", open("film français"))
        assertEquals("https://s.test/?q=arte", open("arte"))
        assertEquals("https://s.test/?q=c%26a+%3F", open("c&a ?"))
        assertNull(open("   "))
    }

    @Test fun `dangerous schemes are never opened`() {
        for (bad in listOf("javascript:alert(1)", "file:///x", "intent://x#Intent;end", "data:text/html,x", "content://a.b/c")) {
            assertTrue(bad, open(bad)!!.startsWith("https://s.test/?q="))
            assertFalse(bad, Address.isWeb(bad))
        }
        assertFalse(Address.isWeb(null))
        assertFalse(Address.isWeb("https://"))
        assertTrue(Address.isWeb("https://a.b"))
    }

    @Test fun `hosts and sites`() {
        assertEquals("www.arte.tv", Address.host("https://user@WWW.arte.tv:443/x?y"))
        assertEquals("evil.test", Address.host("https://arte.tv@evil.test/"))
        assertEquals("arte.tv", Address.site("https://api.www.arte.tv/"))
        assertEquals("bbc.co.uk", Address.site("https://www.bbc.co.uk/"))
        assertEquals("192.168.1.10", Address.site("http://192.168.1.10/"))
        assertEquals("arte.tv", Address.label("https://www.arte.tv/fr"))
        assertEquals("", Address.host("nonsense"))
    }

    @Test fun `one spelling per address`() {
        for (same in listOf("https://arte.tv", "https://arte.tv/", "HTTPS://Arte.TV")) assertEquals("https://arte.tv/", Address.normal(same))
        assertEquals("https://arte.tv/?a=B#C", Address.normal("https://ARTE.tv?a=B#C"))
        assertEquals("https://arte.tv:8443/Films/X", Address.normal("https://ARTE.tv:8443/Films/X"))
        assertEquals("https://Me:Pw@arte.tv/", Address.normal("https://Me:Pw@ARTE.tv"))
        assertEquals("about:blank", Address.normal("about:blank"))
        assertTrue(Address.samePage("https://arte.tv", "https://arte.tv/#top"))
        assertFalse(Address.samePage("https://arte.tv/a.js", "https://arte.tv/"))
        assertFalse(Address.samePage("https://arte.tv/", "http://arte.tv/"))
    }

    @Test fun `back goes one step outwards`() {
        fun next(home: Boolean = false, full: Boolean = false, pointer: Boolean = false, bar: Boolean = false, back: Boolean = false) =
            BackRules.next(home, full, pointer, bar, back)
        assertEquals(BackAction.LEAVE_APP, next(home = true, back = true))
        assertEquals(BackAction.HIDE_POINTER, next(full = true, pointer = true, bar = true, back = true))
        assertEquals(BackAction.EXIT_FULLSCREEN, next(full = true, bar = true, back = true))
        assertEquals(BackAction.CLOSE_BAR, next(bar = true, back = true))
        assertEquals(BackAction.PAGE_BACK, next(back = true))
        assertEquals(BackAction.GO_HOME, next())
    }

    @Test fun `new windows`() {
        val page = "https://www.films.test/a"
        assertEquals(PopupAction.BLOCK, Popups.decide(page, "https://www.films.test/b", userClick = false, isAd = false))
        assertEquals(PopupAction.SAME_VIEW, Popups.decide(page, "https://player.films.test/b", userClick = true, isAd = false))
        assertEquals(PopupAction.ASK, Popups.decide(page, "https://other.test/", userClick = true, isAd = false))
        assertEquals(PopupAction.BLOCK, Popups.decide(page, "https://ads.test/", userClick = true, isAd = true))
        assertEquals(PopupAction.BLOCK, Popups.decide(page, "intent://x", userClick = true, isAd = false))
        assertEquals(PopupAction.BLOCK, Popups.decide(page, null, userClick = true, isAd = false))
    }

    @Test fun `the app's own key press is not a click`() {
        val presses = Presses()
        assertTrue(presses.clicked(true, 100_000))
        assertFalse("the engine saw nothing", presses.clicked(false, 100_000))
        presses.pressed(100_000)
        assertTrue(presses.justPressed(100_500))
        assertFalse(presses.justPressed(101_000))
        presses.sentOwnKey(102_000)
        assertFalse(presses.clicked(true, 102_100))
        assertFalse(presses.clicked(true, 106_900))
        assertTrue("its effect is over", presses.clicked(true, 107_100))
        presses.sentOwnKey(110_000)
        presses.pressed(111_000)
        assertTrue("the user pressed OK on a link after it", presses.clicked(true, 111_050))
    }

    @Test fun `a page may show two dialogs`() {
        val dialogs = DialogLimit()
        fun next(now: Long) = dialogs.next(now)
        assertEquals(listOf(DialogAnswer.SHOW, DialogAnswer.SHOW, DialogAnswer.SILENT), List(3) { next(1_000) })
        dialogs.newPage(2_000)
        assertEquals("a page that keeps loading itself", DialogAnswer.SILENT, next(2_000))
        dialogs.newPage(40_000)
        assertEquals(DialogAnswer.SHOW, next(40_000))
        val many = List(100) { next(41_000) }
        assertEquals("a page that never stops is closed, once", 1, many.count { it == DialogAnswer.GIVE_UP })
    }

    @Test fun `request types`() {
        fun type(url: String, vararg headers: Pair<String, String>) = RequestTypes.guess(false, mapOf(*headers), url)
        assertEquals(listOf("document"), RequestTypes.guess(true, emptyMap(), "https://a.b/x.js"))
        assertEquals(listOf("stylesheet"), type("https://a.b/x", "Accept" to "text/css,*/*;q=0.1"))
        assertEquals(listOf("image"), type("https://a.b/x", "accept" to "image/avif,image/webp,*/*"))
        assertEquals(listOf("subdocument"), type("https://a.b/x", "Accept" to "text/html,application/xhtml+xml"))
        assertEquals(listOf("script"), type("https://a.b/x.js?v=1.css", "Accept" to "*/*"))
        assertEquals(listOf("media"), type("https://a.b/seg.TS?x=/a.js"))
        assertEquals(listOf("media"), type("https://a.b/live.m3u8#t"))
        assertEquals(listOf("script"), type("https://a.b/x.png", "Sec-Fetch-Dest" to "script"))
        assertEquals(listOf("script", "xmlhttprequest"), type("https://a.b/collect"))
        assertEquals(listOf("script", "xmlhttprequest"), type("https://site.js"))
    }

    @Test fun `filter lists are checked`() {
        val good = "[Adblock Plus 2.0]\n" + "||a.b^\n".repeat(200)
        assertTrue(ListCheck.accept(good, 0))
        assertTrue(ListCheck.accept("! Title: Liste FR\n" + "x\n".repeat(200), 300))
        assertFalse("too short", ListCheck.accept(good, 1_000))
        assertFalse("web page", ListCheck.accept("<!DOCTYPE html>\n! Title: x\n" + "x\n".repeat(200), 0))
        assertFalse("no header", ListCheck.accept("x\n".repeat(200), 0))
        assertFalse("almost empty", ListCheck.accept("[Adblock Plus 2.0]\n", 0))
        assertFalse(ListCheck.accept("", 0))
    }

    @Test fun `automatic full screen`() {
        fun auto(allowed: Boolean = true, muted: Boolean = false, width: Int = 640, frame: Int = 960) =
            VideoRules.autoFullscreen(allowed, muted, width, frame)
        assertTrue(auto())
        assertTrue("small player that fills its own frame", auto(width = 400, frame = 400))
        assertFalse(auto(allowed = false))
        assertFalse(auto(muted = true))
        assertFalse("thumbnail", auto(width = 300, frame = 300))
        assertFalse("side video", auto(width = 330))
    }

    @Test fun `skipping and remembering`() {
        assertEquals(listOf(10, 30, 60), listOf(0L, 2_000L, 5_000L).map(VideoRules::step))
        assertTrue(VideoRules.keep(600.0, 3_600.0))
        assertFalse("barely started", VideoRules.keep(20.0, 3_600.0))
        assertFalse("finished", VideoRules.keep(3_500.0, 3_600.0))
        assertFalse("live", VideoRules.keep(600.0, Double.POSITIVE_INFINITY))
        assertFalse("advert", VideoRules.keep(31.0, 40.0))
        assertFalse(VideoRules.keep(Double.NaN, Double.NaN))
        assertTrue(VideoRules.sameFilm(3_601.0, 3_600.0))
        assertFalse("another video", VideoRules.sameFilm(30.0, 3_600.0))
        assertFalse(VideoRules.sameFilm(0.0, 0.0))
        assertEquals("01:05", VideoRules.clock(65.4))
        assertEquals("1:00:00", VideoRules.clock(3_600.0))
        assertEquals("00:00", VideoRules.clock(Double.NaN))
    }
}
