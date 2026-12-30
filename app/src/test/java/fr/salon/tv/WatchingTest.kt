package fr.salon.tv

import fr.salon.tv.player.VideoReport
import fr.salon.tv.player.VideoReport.State
import fr.salon.tv.player.Watching
import fr.salon.tv.store.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchingTest {
    private val stored = linkedMapOf<String, Video>()
    private var writes = 0
    private val watching = Watching({ stored[it] }) { stored[it.url] = it; writes++ }
    private var now = 1_000_000L
    private val top = "top frame"
    private val inner = "embedded frame"

    private fun report(
        position: Double, at: String? = null, state: State = State.PLAYING, film: Int = 1, muted: Boolean = false,
        width: Int = 640, byUser: Boolean = false, full: Boolean = false, duration: Double = 3_600.0,
    ) = VideoReport(state, position, duration, muted, width, 960, true, film, at, byUser, full)

    private fun tell(from: Any, report: VideoReport, fullscreen: Boolean = false) = watching.accept(from, report, fullscreen, now)

    /** Plays for some seconds, with a report and a chance to save every second, as the app does. */
    private fun play(from: Any, seconds: Int, start: Double, at: String? = null, film: Int = 1) {
        for (s in 0..seconds) {
            tell(from, report(start + s, at, film = film))
            watching.remember(now, 10_000)
            now += 1_000
        }
    }

    private fun open(url: String) { watching.opened(url, now); watching.page(url, now) }
    private fun film(url: String, position: Double) = Video(url, "t", "", position, 3_600.0).also { stored[url] = it }

    @Test fun `a film goes on where it was left, once`() {
        film(A, 600.0)
        open(A)
        tell(top, report(0.2, A, duration = 20.0))
        assertNull("an advert before the film", watching.resumeAt())
        tell(top, report(0.4, A))
        assertEquals(600.0, watching.resumeAt()!!, 0.0)
        tell(top, report(0.0, A))
        assertNull("the user went back to the beginning", watching.resumeAt())
    }

    @Test fun `a site that remembers the place itself is left alone`() {
        film(A, 600.0)
        open(A)
        tell(top, report(598.0, A))
        assertNull(watching.resumeAt())
        tell(top, report(0.0, A))
        assertNull("the user went back to the beginning", watching.resumeAt())
    }

    @Test fun `the place survives a reload and a crash`() {
        open(A)
        play(top, 20, 100.0, A)
        tell(top, report(500.0, A))
        watching.page(A, now)
        assertEquals("saved before the page goes", 500.0, stored[A]!!.position, 0.0)
        tell(top, report(0.0, A))
        assertEquals(500.0, watching.resumeAt()!!, 0.0)
        tell(top, report(700.0, A))
        watching.close(now)
        watching.page(A, now)
        tell(top, report(0.0, A))
        assertEquals(700.0, watching.resumeAt()!!, 0.0)
    }

    @Test fun `redirects keep the place, other pages do not get it`() {
        film("http://films.test/1", 600.0)
        open("http://films.test/1")
        watching.page("https://films.test/1", now)
        watching.moved("https://films.test/fr/1", now)
        tell(top, report(0.0, "https://films.test/fr/1"))
        assertEquals(600.0, watching.resumeAt()!!, 0.0)

        open("http://films.test/1")
        watching.pressed()
        watching.page(B, now)
        tell(top, report(0.0, B))
        assertNull("the user went elsewhere", watching.resumeAt())
        assertEquals("", watching.opened)
    }

    @Test fun `the page that is still on the screen does not get the place of the next one`() {
        open(A)
        film(B, 600.0)
        watching.opened(B, now)
        assertEquals("", watching.opened)
        tell(top, report(0.0, A))
        assertNull(watching.resumeAt())
        watching.moved("https://films.test/a2", now)
        tell(top, report(0.0, "https://films.test/a2"))
        assertNull("the old page changes its address meanwhile", watching.resumeAt())
        watching.page(B, now)
        assertEquals(B, watching.opened)
        tell(top, report(0.0, B))
        assertEquals(600.0, watching.resumeAt()!!, 0.0)
    }

    @Test fun `the old place is kept until the film has jumped to it`() {
        film(A, 600.0)
        open(A)
        play(top, 15, 2.0, A)
        watching.remember(now, 0)
        assertEquals(600.0, stored[A]!!.position, 0.0)
    }

    @Test fun `a film stays with its address when the site changes the address`() {
        open(A)
        watching.title = "Film A"
        watching.picture(A, "https://films.test/a.jpg")
        play(top, 15, 100.0, A)
        watching.moved(B, now)
        watching.title = "Film B"
        play(top, 15, 116.0, A)
        watching.remember(now, 0)
        assertEquals(setOf(A), stored.keys)
        assertEquals("Film A", stored[A]!!.title)
        assertEquals("https://films.test/a.jpg", stored[A]!!.image)
        assertEquals(131.0, stored[A]!!.position, 0.0)

        play(top, 15, 40.0, B, film = 2)
        assertEquals("Film B", stored[B]!!.title)
        assertEquals(131.0, stored[A]!!.position, 0.0)
    }

    @Test fun `an embedded film stays with the address where it started`() {
        open(A)
        play(inner, 15, 100.0)
        watching.moved(B, now)
        play(inner, 15, 116.0)
        watching.remember(now, 0)
        assertEquals(setOf(A), stored.keys)
        play(inner, 15, 40.0, film = 2)
        watching.remember(now, 0)
        assertEquals(55.0, stored[B]!!.position, 0.0)
    }

    @Test fun `also when another video was the main one before`() {
        open(A)
        tell(top, report(10.0, A, width = 900))
        assertFalse(tell(inner, report(100.0)))
        watching.moved(B, now)
        tell(top, report(12.0, A, State.ENDED, width = 900))
        play(inner, 15, 101.0)
        watching.remember(now, 0)
        assertEquals(setOf(A), stored.keys)
    }

    @Test fun `an address that this page never had is not saved`() {
        open(A)
        play(top, 30, 100.0, "https://bank.test/")
        watching.remember(now, 0)
        assertTrue(stored.isEmpty())
    }

    @Test fun `a page cannot fill the list or keep the database busy`() {
        open(A)
        repeat(1_000) { tell(top, report(100.0 + it, A)); watching.remember(now, 2_000) }
        now += 100
        watching.remember(now, 0)
        assertTrue("no real playing time", stored.isEmpty())
        play(top, 12, 100.0, A)
        watching.remember(now, 0)
        writes = 0
        repeat(1_000) {
            tell(top, report(200.0 + it, A, if (it % 2 == 0) State.PAUSED else State.ENDED))
            watching.remember(now, 2_000)
            now += 2
        }
        assertTrue("$writes writes in 2 seconds", writes <= 1)
        repeat(500) { watching.moved("https://films.test/n$it", now) }
        tell(top, report(300.0, A))
        assertTrue("only the last addresses are kept", writes <= 1)
    }

    @Test fun `a long silence is not playing time`() {
        open(A)
        tell(top, report(100.0, A))
        now += 60_000
        tell(top, report(160.0, A))
        watching.remember(now, 0)
        assertTrue(stored.isEmpty())
    }

    @Test fun `live video is not saved`() {
        open(A)
        for (s in 0..20) { tell(top, report(100.0 + s, A, duration = 0.0)); now += 1_000 }
        watching.remember(now, 0)
        assertTrue(stored.isEmpty())
    }

    @Test fun `after full screen was left it does not come back for the same film`() {
        open(A)
        tell(top, report(100.0, A), fullscreen = true)
        assertTrue(watching.mayFill())
        watching.leftFullscreen()
        assertFalse(watching.mayFill())
        watching.moved(B, now)
        tell(top, report(101.0, A))
        assertFalse("the same film under a new address", watching.mayFill())
        tell(top, report(1.0, B, film = 2))
        assertTrue("the next film", watching.mayFill())

        watching.leftFullscreen()
        watching.page(B, now)
        tell(top, report(1.0, B))
        assertFalse("the page loaded again by itself", watching.mayFill())
        open(B)
        tell(top, report(1.0, B))
        assertTrue("the user opened it again", watching.mayFill())
    }

    @Test fun `the same for an embedded film`() {
        open(A)
        tell(inner, report(100.0), fullscreen = true)
        watching.leftFullscreen()
        watching.moved(B, now)
        tell(inner, report(101.0))
        assertFalse(watching.mayFill())
        tell(inner, report(1.0, film = 2))
        assertTrue(watching.mayFill())
    }

    @Test fun `the site's own exit button counts, the end of a film does not`() {
        open(A)
        tell(top, report(100.0, A), fullscreen = true)
        watching.pageLeftFullscreen(now)
        assertFalse(watching.mayFill())

        open(A)
        tell(top, report(3_598.5, A), fullscreen = true)
        watching.pageLeftFullscreen(now)
        tell(top, report(1.0, A, film = 2))
        assertTrue("the next episode", watching.mayFill())

        open(A)
        tell(top, report(500.0, A), fullscreen = true)
        tell(top, report(0.0, A, State.ENDED), fullscreen = true)
        watching.pageLeftFullscreen(now)
        tell(top, report(1.0, A, film = 2))
        assertTrue("the player loads the next episode", watching.mayFill())
    }

    @Test fun `a crash of the web engine is not the exit button`() {
        open(A)
        tell(top, report(100.0, A), fullscreen = true)
        watching.pageLeftFullscreen(now)
        watching.engineStopped(now + 50)
        watching.close(now + 50)
        open(A)
        tell(top, report(100.0, A))
        assertTrue(watching.mayFill())

        // The user had left it before; then a crash changes nothing.
        watching.leftFullscreen()
        watching.engineStopped(now + 60_000)
        assertFalse(watching.mayFill())
    }

    @Test fun `another video does not take over`() {
        open(A)
        assertFalse("a stopped video of a page that is gone", tell(inner, report(5.0, state = State.PAUSED)))
        assertTrue(tell(top, report(5.0, A)))
        assertFalse("muted", tell(inner, report(5.0, muted = true, width = 900)))
        assertFalse("smaller", tell(inner, report(5.0, width = 400)))
        assertTrue("larger", tell(inner, report(5.0, width = 900)))
        assertTrue("same frame", tell(inner, report(6.0, film = 2, width = 300)))

        assertFalse("full screen", tell(top, report(5.0, A, width = 900), fullscreen = true))
        assertFalse("not by hand", tell(top, report(5.0, A, State.PAUSED), fullscreen = true))
        assertTrue("the site filled the screen with this one", tell(top, report(5.0, A, width = 300, full = true), fullscreen = true))
    }

    @Test fun `a video that the user paused stays the main one`() {
        open(A)
        tell(top, report(5.0, A))
        tell(top, report(5.0, A, State.PAUSED, byUser = true))
        now += 60_000
        assertFalse(tell(inner, report(5.0, width = 900)))
        assertFalse(tell(inner, report(5.0, width = 900, muted = true, byUser = true)))
        assertTrue("the user started another one", tell(inner, report(5.0, width = 400, byUser = true)))
    }

    @Test fun `a video that is gone or paused by the page makes room`() {
        open(A)
        tell(top, report(5.0, A))
        tell(top, report(5.0, A, State.PAUSED))
        assertFalse("muted", tell(inner, report(5.0, muted = true)))
        assertTrue("an advert in the middle of the film", tell(inner, report(5.0, width = 400)))
        tell(inner, report(5.0, state = State.ENDED))
        assertTrue(tell(top, report(6.0, A)))
        now += 6_000
        assertTrue("nothing heard for a while", tell(inner, report(5.0, muted = true), fullscreen = true))
    }

    private companion object {
        const val A = "https://films.test/a"
        const val B = "https://films.test/b"
    }
}
