package fr.salon.tv.blocker

import android.content.Context
import android.os.Process
import android.util.Log
import fr.salon.tv.core.readUpTo
import fr.salon.tv.store.Store
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

enum class UpdateResult { UPDATED, UNCHANGED, FAILED }

/** Downloads the filter lists that changed and prepares them. Call from a background thread. */
class ListUpdater(
    private val context: Context,
    private val store: Store,
    private val lists: Map<String, String> = LISTS,
    private val bundled: (String) -> InputStream = { name -> context.assets.open("lists/$name.txt") },
    private val install: (List<File>) -> Boolean = { files -> prepare(context, files) },
) {
    fun run(now: Long = System.currentTimeMillis()): UpdateResult = synchronized(LOCK) {
        val dir = File(context.filesDir, "lists").apply { mkdirs() }
        val fresh = mutableListOf<Fresh>()
        /** Lists from inside the app, for those that were never downloaded. */
        val first = mutableListOf<Fresh>()
        var failed = false
        val result = try {
            for ((name, address) in lists) {
                val current = file(context, name)
                try {
                    download(name, address, current)?.let(fresh::add)
                } catch (e: IOException) {
                    // One server being down must not hold up the other lists.
                    if (!current.exists()) first.add(fromApp(name, current))
                    Log.w("Salon", "One list was not updated: ${e.message}")
                    failed = true
                }
            }
            when {
                fresh.isEmpty() -> if (failed) UpdateResult.FAILED else UpdateResult.UNCHANGED
                // The old lists are kept until the new ones have proved to work.
                install(lists.keys.map { n -> (fresh + first).find { it.name == n }?.part ?: file(context, n) }) -> {
                    // All of them, so that there is always a complete set (see Blocker.useDownloaded).
                    for (f in fresh + first) {
                        if (!f.part.renameTo(file(context, f.name))) throw IOException("rename ${f.name}")
                        store.set("etag.${f.name}", f.etag)
                        store.set("lines.${f.name}", f.lines.toString())
                    }
                    UpdateResult.UPDATED
                }
                else -> UpdateResult.FAILED
            }
        } catch (e: IOException) {
            Log.w("Salon", "The lists were not updated: ${e.message}")
            UpdateResult.FAILED
        }
        dir.listFiles { f -> f.name.endsWith(".part") }?.forEach(File::delete)
        if (result != UpdateResult.FAILED) store.set(LAST, now.toString())
        result
    }

    private class Fresh(val name: String, val part: File, val etag: String, val lines: Int)

    private fun fromApp(name: String, current: File): Fresh {
        val text = bundled(name).use { it.readUpTo(MAX_BYTES) }
        // Without an ETag, the next update downloads the whole list.
        return Fresh(name, part(current).apply { writeBytes(text) }, "", ListCheck.lines(String(text)))
    }

    private fun part(current: File) = File(current.path + ".part")

    /** Returns null if the server says that our copy is still the latest. */
    private fun download(name: String, address: String, current: File): Fresh? {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            val etag = store.get("etag.$name").orEmpty()
            if (current.exists() && etag.isNotEmpty()) connection.setRequestProperty("If-None-Match", etag)
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> return null
                HttpURLConnection.HTTP_OK -> Unit
                else -> throw IOException("$name: HTTP $code")
            }
            val bytes = connection.inputStream.use { it.readUpTo(MAX_BYTES) }
            val expected = connection.getHeaderField("Content-Length")?.toLongOrNull()
            if (expected != null && connection.contentEncoding == null && expected != bytes.size.toLong()) {
                throw IOException("$name is incomplete")
            }
            val text = String(bytes)
            if (!ListCheck.accept(text, store.get("lines.$name")?.toIntOrNull() ?: 0)) {
                throw IOException("$name does not look like a filter list")
            }
            return Fresh(name, part(current).apply { writeBytes(bytes) }, connection.getHeaderField("ETag").orEmpty(), ListCheck.lines(text))
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val LAST = "lists.updated"
        private const val MAX_BYTES = 12_000_000
        private val LOCK = Any()
        val LISTS = linkedMapOf(
            "easylist" to "https://easylist.to/easylist/easylist.txt",
            "easyprivacy" to "https://easylist.to/easylist/easyprivacy.txt",
            "liste_fr" to "https://easylist-downloads.adblockplus.org/liste_fr.txt",
        )

        fun file(context: Context, name: String) = File(context.filesDir, "lists/$name.txt")

        private fun prepare(context: Context, files: List<File>): Boolean {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            return Blocker.prepare(context, files)
        }
    }
}
