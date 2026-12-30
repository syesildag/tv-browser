package fr.salon.tv

import android.app.job.JobParameters
import android.graphics.Bitmap
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import fr.salon.tv.blocker.UpdateJob
import fr.salon.tv.blocker.UpdateResult
import fr.salon.tv.home.Images
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Parts that need Android itself: the daily job and the pictures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], application = android.app.Application::class)
class DeviceTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private var server: HttpServer? = null

    @After fun close() { UpdateJob.videoPlaying = false; server?.stop(0) }

    // The daily job

    private val job = Robolectric.setupService(UpdateJob::class.java)
    private val finished get() = shadowOf(job).isJobFinished
    private val again get() = shadowOf(job).isRescheduleNeeded
    private fun params() = Shadow.newInstanceOf(JobParameters::class.java)

    /** Waits until the job's thread has handed its result to the main thread. */
    private fun waitForJob() {
        Thread.getAllStackTraces().keys.filter { it.name == "list-update" }.forEach { it.join(5_000) }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun `the daily job waits while a video plays`() {
        job.update = { throw AssertionError("must not run now") }
        UpdateJob.videoPlaying = true
        assertTrue("the system must wait for the answer", job.onStartJob(params()))
        assertFalse(finished)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(finished)
        assertTrue(again)
    }

    @Test fun `the daily job runs again only after a failure`() {
        job.update = { UpdateResult.UNCHANGED }
        assertTrue(job.onStartJob(params()))
        waitForJob()
        assertTrue(finished)
        assertFalse(again)
        job.update = { UpdateResult.FAILED }
        job.onStartJob(params())
        waitForJob()
        assertTrue(again)
    }

    @Test fun `a job that was stopped early stays silent`() {
        val go = CountDownLatch(1)
        job.update = { go.await(5, TimeUnit.SECONDS); UpdateResult.UPDATED }
        job.onStartJob(params())
        assertTrue("the system tries again", job.onStopJob(params()))
        go.countDown()
        waitForJob()
        assertFalse(finished)
    }

    // Pictures

    private fun picture(width: Int, height: Int): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565).compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    private fun serve(answer: (String) -> ByteArray): String {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val body = answer(x.requestURI.path)
                x.sendResponseHeaders(200, body.size.toLong())
                x.responseBody.use { it.write(body) }
            }
            start()
        }
        return "http://127.0.0.1:${server!!.address.port}"
    }

    private val tiles get() = File(context.cacheDir, "tiles").listFiles().orEmpty()

    @Test fun `pictures are made small in both directions`() {
        assertEquals(1, Images.sample(408, 230))
        assertEquals(4, Images.sample(1_920, 1_080))
        assertEquals(1, Images.sample(100, 100))
        for ((w, h) in listOf(400 to 20_000, 1_200 to 9_000, 800 to 1_600, 9_000 to 9_000)) {
            val s = Images.sample(w, h)
            assertTrue("$w x $h", s > 0 && h / s <= 1_024 && (w / s) * (h / s) <= 600_000)
        }
        assertEquals("absurd", 0, Images.sample(60_000, 60_000))
        assertEquals(0, Images.sample(0, 10))
        assertEquals(0, Images.sample(-1, -1))
    }

    @Test fun `a damaged picture is fetched again`() {
        var asked = 0
        val address = serve { asked++; picture(816, 400) } + "/a.png"
        val images = Images(context)
        assertEquals(408, images.read(address)!!.width)
        assertEquals(1, tiles.size)
        assertNotNull(images.read(address))
        assertEquals("from the TV itself", 1, asked)
        tiles.single().writeText("damaged")
        assertEquals(408, images.read(address)!!.width)
        assertEquals(2, asked)
        images.close()
    }

    @Test fun `what is not a picture is not kept`() {
        val address = serve { "<html>".toByteArray() }
        val images = Images(context)
        assertNull(images.read("$address/a.png"))
        assertEquals(0, tiles.size)
        images.close()
        images.load("$address/a.png") { throw AssertionError() }
    }

    @Test fun `only the last pictures are kept`() {
        val small = picture(20, 20)
        val address = serve { small }
        val images = Images(context)
        for (n in 1..70) images.read("$address/$n.png")
        assertEquals(60, tiles.size)
        images.close()
    }
}
