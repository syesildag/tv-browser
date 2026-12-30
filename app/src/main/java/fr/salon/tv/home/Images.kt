package fr.salon.tv.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.LruCache
import fr.salon.tv.core.Address
import fr.salon.tv.core.readUpTo
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Small pictures for tiles, kept on the TV so that the start screen appears at once. */
class Images(context: Context) {
    private val dir = File(context.cacheDir, "tiles").apply { mkdirs() }
    private val memory = object : LruCache<String, Bitmap>(12_000_000) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val worker = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun load(address: String, show: (Bitmap) -> Unit) {
        if (!Address.isWeb(address)) return
        memory.get(address)?.let { return show(it) }
        if (worker.isShutdown) return
        worker.execute {
            val picture = try {
                read(address)
            } catch (e: Exception) { // The address comes from a web page and can be anything.
                Log.d("Salon", "No picture: ${e.message}")
                null
            } catch (e: OutOfMemoryError) { // A picture is never worth a crash.
                Log.w("Salon", "No memory for a picture")
                null
            } ?: return@execute
            memory.put(address, picture)
            main.post { show(picture) }
        }
    }

    fun clear() {
        memory.evictAll()
        dir.listFiles()?.forEach(File::delete)
    }

    fun close() { worker.shutdownNow() }

    internal fun read(address: String): Bitmap? {
        val name = MessageDigest.getInstance("SHA-256").digest(address.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(dir, name)
        if (file.exists()) {
            BitmapFactory.decodeFile(file.path, SMALL)?.let { file.setLastModified(System.currentTimeMillis()); return it }
            file.delete()
        }
        val connection = URL(address).openConnection() as HttpURLConnection
        val bytes = try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            connection.inputStream.use { it.readUpTo(MAX_BYTES) }
        } finally {
            connection.disconnect()
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        options.inSampleSize = sample(options.outWidth, options.outHeight)
        if (options.inSampleSize == 0) return null
        options.inJustDecodeBounds = false
        options.inPreferredConfig = Bitmap.Config.RGB_565
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val format = if (picture.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        file.outputStream().use { picture.compress(format, 85, it) }
        // The folder stays small: the pictures that were not shown for the longest time go first.
        dir.listFiles().orEmpty().sortedByDescending(File::lastModified).drop(FILES).forEach(File::delete)
        return picture
    }

    internal companion object {
        private const val MAX_BYTES = 6_000_000
        private const val FILES = 60
        private const val WIDTH = 408
        private const val HEIGHT = 1_024
        private const val PIXELS = 600_000
        private val SMALL = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }

        /** By how much to shrink a picture: near the width of a tile, but never tall or big. 0 means do not use it. */
        fun sample(width: Int, height: Int): Int {
            if (width <= 0 || height <= 0 || width.toLong() * height > 100_000_000) return 0
            var by = 1
            while (width / (by * 2) >= WIDTH || height / by > HEIGHT || (width / by) * (height / by) > PIXELS) by *= 2
            return by
        }
    }
}
