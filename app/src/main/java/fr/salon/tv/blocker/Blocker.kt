package fr.salon.tv.blocker

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import fr.salon.tv.core.Address
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Decides what is an advert. One per process; all functions may be called from any thread. */
object Blocker {
    // The format of the prepared file belongs to one version of the Rust engine.
    private const val FILE = "engine-0.14.0.dat"
    private const val HIDE = "{display:none!important}\n"

    /** What to hide on a host: the style, and the exceptions needed for [hideNames]. */
    class Hiding(val css: String, val exceptions: String, val generic: Boolean)

    private val ready = CountDownLatch(1)
    @Volatile private var working = false
    /** Preparing the lists takes a few seconds, so the first page may have to wait longer. */
    @Volatile private var patience = 500L
    private val switchedOff: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val hiding = LruCache<String, Hiding>(24)

    private fun file(context: Context) = File(context.filesDir, FILE)

    /** Loads the lists in the background, so that the start screen does not wait for them. */
    fun start(context: Context, sitesOff: Collection<String>) {
        switchedOff.addAll(sitesOff)
        if (ready.count == 0L) return
        val app = context.applicationContext
        Thread({
            try {
                val start = SystemClock.elapsedRealtime()
                val file = file(app)
                if (file.exists() && Engine.load(file.path)) {
                    working = true
                } else {
                    patience = 15_000
                    useDownloaded(app) || useBundled(app)
                }
                Log.i("Salon", "Ad blocker ready: $working, ${SystemClock.elapsedRealtime() - start} ms")
            } catch (e: Exception) {
                Log.e("Salon", "The ad blocker did not start", e)
            } finally {
                ready.countDown()
            }
        }, "blocker").start()
    }

    /** The prepared file is damaged or from an older version of the app, but its lists are still here. */
    private fun useDownloaded(context: Context): Boolean {
        val files = ListUpdater.LISTS.keys.map { ListUpdater.file(context, it) }
        return files.all(File::exists) && prepare(context, files)
    }

    /** The first start: begin with the lists inside the app. */
    private fun useBundled(context: Context): Boolean {
        val dir = File(context.cacheDir, "bundled").apply { mkdirs() }
        val files = context.assets.list("lists").orEmpty().map { name ->
            File(dir, name).also { file ->
                context.assets.open("lists/$name").use { input -> file.outputStream().use(input::copyTo) }
            }
        }
        return prepare(context, files).also { dir.deleteRecursively() }
    }

    /** Prepares filter lists and takes them into use, but only if they pass the engine's checks. */
    @Synchronized
    fun prepare(context: Context, lists: List<File>): Boolean {
        val out = File(context.filesDir, "engine-new.dat")
        try {
            if (Engine.compile(lists.map(File::getPath).toTypedArray(), out.path) <= 0) return false
            if (!Engine.load(out.path)) return false
            working = true
            hiding.evictAll()
            return out.renameTo(file(context))
        } finally {
            out.delete()
        }
    }

    private fun usable(): Boolean {
        if (ready.count > 0) ready.await(patience, TimeUnit.MILLISECONDS)
        return working
    }

    fun isOn(pageUrl: String?) = Address.site(pageUrl) !in switchedOff

    fun setOn(pageUrl: String, on: Boolean) {
        val site = Address.site(pageUrl)
        if (on) switchedOff.remove(site) else switchedOff.add(site)
    }

    fun shouldBlock(url: String, pageUrl: String, headers: Map<String, String>): Boolean {
        if (!Address.isWeb(url) || !isOn(pageUrl) || !usable()) return false
        return RequestTypes.guess(false, headers, url).any { Engine.check(url, pageUrl, it) }
    }

    /** Is this address, opened as a page or a new window, a known advert? Never waits. */
    fun isAdPage(url: String, pageUrl: String): Boolean =
        isOn(pageUrl) && working && Address.site(url) != Address.site(pageUrl) &&
            // The lists have thousands of rules that are only about new windows.
            (Engine.check(url, pageUrl, "popup") || Engine.check(url, pageUrl, "subdocument"))

    /** Slow the first time for a host; not for the main thread. */
    fun hiding(frameUrl: String): Hiding? {
        if (!usable()) return null
        val host = Address.host(frameUrl)
        hiding.get(host)?.let { return it }
        val found = JSONObject(Engine.cosmetics(frameUrl) ?: return null)
        val css = buildString { found.getJSONArray("hide").each { append(it).append(HIDE) } }
        val exceptions = buildString { found.getJSONArray("exceptions").each { append(it).append('\n') } }
        return Hiding(css, exceptions, found.getBoolean("generic")).also { hiding.put(host, it) }
    }

    /** The style that hides adverts among these class and id names (one per line). */
    fun hideNames(classes: String, ids: String, exceptions: String): String {
        if (!usable()) return ""
        val found = JSONArray(Engine.generic(classes, ids, exceptions) ?: return "")
        return buildString { found.each { append(it).append(HIDE) } }
    }

    private inline fun JSONArray.each(use: (String) -> Unit) {
        for (i in 0 until length()) use(getString(i))
    }
}
