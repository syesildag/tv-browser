package fr.salon.tv

import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import fr.salon.tv.blocker.ListUpdater
import fr.salon.tv.blocker.UpdateResult
import fr.salon.tv.store.Store
import fr.salon.tv.store.Video
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = android.app.Application::class)
class StoreTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val store = Store(context, null)
    private var server: HttpServer? = null

    @After fun close() { store.close(); server?.stop(0) }

    @Test fun `bookmarks keep one entry per address, and their order`() {
        for (n in listOf("a", "b", "c")) store.saveBookmark("https://$n.test/", n, "")
        store.saveBookmark("https://a.test/", "new title", "https://a.test/i.png")
        assertEquals(listOf("new title", "b", "c"), store.bookmarks().map { it.title })
        assertEquals("https://a.test/i.png", store.bookmarks()[0].image)

        val (a, b, c) = store.bookmarks().map { it.id }
        store.moveBookmark(c, -1)
        assertEquals(listOf(a, c, b), store.bookmarks().map { it.id })
        store.moveBookmark(a, -1)
        store.moveBookmark(a, 99)
        assertEquals(listOf(c, b, a), store.bookmarks().map { it.id })

        store.addPicture("https://a.test/", "https://a.test/other.png")
        store.addPicture("https://b.test/", "https://b.test/b.png")
        assertEquals(listOf("", "https://b.test/b.png", "https://a.test/i.png"), store.bookmarks().map { it.image })

        store.renameBookmark(b, "B")
        assertFalse("address already used", store.changeBookmarkAddress(b, "https://a.test/"))
        assertTrue(store.changeBookmarkAddress(b, "https://b2.test/"))
        assertTrue(store.isBookmarked("https://b2.test/"))
        store.deleteBookmark(b)
        store.deleteBookmark("https://a.test/")
        assertEquals(listOf("c"), store.bookmarks().map { it.title })
    }

    @Test fun `two spellings of an address are one bookmark`() {
        store.saveBookmark("https://arte.tv", "typed", "")
        assertTrue(store.isBookmarked("https://arte.tv/"))
        assertTrue(store.isBookmarked("HTTPS://ARTE.tv"))
        store.saveBookmark("https://arte.tv/", "from the page", "")
        assertEquals(listOf("from the page"), store.bookmarks().map { it.title })
        store.saveBookmark("https://b.test/", "b", "")
        assertFalse(store.changeBookmarkAddress(store.bookmarks()[1].id, "https://Arte.tv"))
        store.addPicture("https://arte.tv", "https://arte.tv/i.png")
        assertEquals("https://arte.tv/i.png", store.bookmarks()[0].image)
        store.deleteBookmark("https://arte.tv")
        assertEquals(listOf("b"), store.bookmarks().map { it.title })
    }

    @Test fun `endless addresses are ignored`() {
        val long = "https://a.test/" + "x".repeat(8_000)
        assertFalse(store.saveBookmark(long, "a", ""))
        assertTrue(store.bookmarks().isEmpty())
        assertTrue(store.saveBookmark("https://a.test/", "a", ""))
        store.changeBookmarkAddress(store.bookmarks()[0].id, long)
        assertEquals("https://a.test/", store.bookmarks()[0].url)
        store.saveVideo(Video(long, "a", "", 100.0, 1_000.0))
        assertTrue(store.videos().isEmpty())
    }

    @Test fun `continue watching keeps the last twelve`() {
        fun video(n: Int, position: Double = 100.0) = Video("https://v.test/$n", "v$n", "", position, 1_000.0)
        for (n in 1..13) store.saveVideo(video(n), now = n.toLong())
        assertEquals((13 downTo 2).map { "v$it" }, store.videos().map { it.title })
        store.saveVideo(video(5, 200.0), now = 50)
        assertEquals("v5", store.videos().first().title)
        assertEquals(200.0, store.video("https://v.test/5")!!.position, 0.0)
        store.saveVideo(video(5, 960.0), now = 51)
        assertNull("finished", store.video("https://v.test/5"))
        store.saveVideo(video(6, 5.0), now = 52)
        assertEquals("a restart does not lose the old position", 100.0, store.video("https://v.test/6")!!.position, 0.0)
        store.deleteVideos()
        assertTrue(store.videos().isEmpty())
    }

    @Test fun `settings and site choices`() {
        assertTrue(store.autoFullscreen)
        store.autoFullscreen = false
        assertFalse(store.autoFullscreen)
        assertTrue(store.searchPrefix.contains("duckduckgo"))
        store.setSite("a.test", Store.BLOCKER_OFF, true)
        store.setSite("a.test", Store.BLOCKER_OFF, true)
        store.setSite("b.test", Store.PROTECTED_VIDEO, true)
        assertEquals(listOf("a.test"), store.sites(Store.BLOCKER_OFF))
        store.setSite("a.test", Store.BLOCKER_OFF, false)
        assertTrue(store.sites(Store.BLOCKER_OFF).isEmpty())
    }

    @Test fun `daily update keeps the old lists unless the new ones are good`() {
        val good = "[Adblock Plus 2.0]\n" + "||a.b^\n".repeat(300)
        var body = good
        var tag = "\"1\""
        var status = 200
        var broken = ""
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                if (x.requestURI.path == broken) {
                    x.sendResponseHeaders(500, -1)
                } else if (status == 200 && x.requestHeaders.getFirst("If-None-Match") == tag) {
                    x.sendResponseHeaders(304, -1)
                } else {
                    x.responseHeaders.add("ETag", tag)
                    x.sendResponseHeaders(status, body.length.toLong())
                    x.responseBody.use { it.write(body.toByteArray()) }
                }
                x.close()
            }
            start()
        }
        val address = "http://127.0.0.1:${server!!.address.port}"
        val installed = mutableListOf<List<String>>()
        val inApp = "[Adblock Plus 2.0]\n! in the app\n" + "||a.b^\n".repeat(300)
        var works = true
        fun update(now: Long) = ListUpdater(
            context, store, linkedMapOf("one" to "$address/1", "two" to "$address/2"),
            bundled = { inApp.byteInputStream() },
        ) { files -> installed.add(files.map(File::readText)); works }.run(now)
        fun kept() = File(context.filesDir, "lists/one.txt").readText()

        fun files() = File(context.filesDir, "lists").list().orEmpty().toSet()

        status = 503
        assertEquals("no server answers", UpdateResult.FAILED, update(1))
        assertTrue(installed.isEmpty())
        assertEquals(emptySet<String>(), files())
        status = 200
        broken = "/2"
        works = false
        assertEquals("the engine refuses it", UpdateResult.FAILED, update(1))
        assertEquals(emptySet<String>(), files())
        works = true
        installed.clear()
        assertEquals("the first update with one dead server", UpdateResult.UPDATED, update(1))
        assertEquals(listOf(good, inApp), installed.single())
        assertEquals("a complete set, for when the prepared file is damaged", setOf("one.txt", "two.txt"), files())
        broken = ""
        installed.clear()
        assertEquals("the other server is back", UpdateResult.UPDATED, update(1))
        assertEquals(listOf(good, good), installed.single())
        assertEquals(UpdateResult.UNCHANGED, update(2))
        assertEquals("2", store.get(ListUpdater.LAST))
        assertEquals(1, installed.size)

        tag = "\"2\""
        for (bad in listOf("<html>Wi-Fi login</html>", good.take(500), "")) {
            body = bad
            assertEquals(UpdateResult.FAILED, update(3))
        }
        body = good + "||new.test^\n"
        status = 503
        assertEquals(UpdateResult.FAILED, update(3))
        status = 200
        works = false
        assertEquals("the engine refuses it", UpdateResult.FAILED, update(3))
        assertEquals(good, kept())
        assertEquals("2", store.get(ListUpdater.LAST))

        works = true
        assertEquals(UpdateResult.UPDATED, update(4))
        assertEquals(body, kept())
        assertTrue(File(context.filesDir, "lists").list()!!.none { it.endsWith(".part") })

        tag = "\"3\""
        broken = "/2"
        assertEquals("one server is down, the other list still updates", UpdateResult.UPDATED, update(5))
        assertEquals("5", store.get(ListUpdater.LAST))

        server!!.stop(0)
        assertEquals("offline", UpdateResult.FAILED, update(6))
        assertEquals("5", store.get(ListUpdater.LAST))
    }
}
