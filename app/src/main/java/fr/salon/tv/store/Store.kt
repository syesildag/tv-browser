package fr.salon.tv.store

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import fr.salon.tv.core.Address
import fr.salon.tv.player.VideoRules

data class Bookmark(val id: Long, val url: String, val title: String, val image: String)

data class Video(
    val url: String,
    val title: String,
    val image: String,
    val position: Double,
    val duration: Double,
)

/** Everything the app remembers, in one small database. Two spellings of an address count as one. */
class Store(context: Context, name: String? = "salon.db") : SQLiteOpenHelper(context, name, null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE bookmarks(id INTEGER PRIMARY KEY, url TEXT UNIQUE NOT NULL, title TEXT NOT NULL, image TEXT NOT NULL, place INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE videos(url TEXT PRIMARY KEY, title TEXT NOT NULL, image TEXT NOT NULL, position REAL NOT NULL, duration REAL NOT NULL, seen INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE sites(site TEXT NOT NULL, permission TEXT NOT NULL, PRIMARY KEY(site, permission))")
        db.execSQL("CREATE TABLE settings(name TEXT PRIMARY KEY, value TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) = Unit

    // Bookmarks

    fun bookmarks(): List<Bookmark> =
        list("SELECT id, url, title, image FROM bookmarks ORDER BY place, id") {
            Bookmark(it.getLong(0), it.getString(1), it.getString(2), it.getString(3))
        }

    fun isBookmarked(url: String) = list("SELECT 1 FROM bookmarks WHERE url = ?", Address.normal(url)) { 1 }.isNotEmpty()

    /** Saving an address again updates its title and picture and keeps its place. Returns false if the address is too long. */
    fun saveBookmark(url: String, title: String, image: String): Boolean {
        if (url.length > MAX_ADDRESS) return false
        val address = Address.normal(url)
        val values = values("title" to title, "image" to image)
        if (writableDatabase.update("bookmarks", values, "url = ?", arrayOf(address)) > 0) return true
        values.put("url", address)
        values.put("place", (list("SELECT MAX(place) FROM bookmarks") { it.getInt(0) }.first()) + 1)
        writableDatabase.insertOrThrow("bookmarks", null, values)
        return true
    }

    fun renameBookmark(id: Long, title: String) = updateBookmark(id, "title" to title)

    /** Returns false if another bookmark already has this address. */
    fun changeBookmarkAddress(id: Long, url: String): Boolean {
        if (url.length > MAX_ADDRESS) return true
        val address = Address.normal(url)
        if (list("SELECT 1 FROM bookmarks WHERE url = ? AND id <> ?", address, id.toString()) { 1 }.isNotEmpty()) return false
        updateBookmark(id, "url" to address)
        return true
    }

    private fun updateBookmark(id: Long, value: Pair<String, String>) {
        writableDatabase.update("bookmarks", values(value), "id = ?", arrayOf(id.toString()))
    }

    /** Gives a bookmark that was typed in by hand its picture, after the first visit. */
    fun addPicture(url: String, image: String) {
        writableDatabase.update("bookmarks", values("image" to image), "url = ? AND image = ''", arrayOf(Address.normal(url)))
    }

    fun deleteBookmark(id: Long) { writableDatabase.delete("bookmarks", "id = ?", arrayOf(id.toString())) }

    fun deleteBookmark(url: String) { writableDatabase.delete("bookmarks", "url = ?", arrayOf(Address.normal(url))) }

    /** Moves a bookmark [by] places; it stops at either end. */
    fun moveBookmark(id: Long, by: Int) {
        val ids = bookmarks().map { it.id }.toMutableList()
        val from = ids.indexOf(id)
        if (from < 0) return
        ids.add((from + by).coerceIn(0, ids.size - 1), ids.removeAt(from))
        transaction { db ->
            ids.forEachIndexed { place, one -> db.execSQL("UPDATE bookmarks SET place = ? WHERE id = ?", arrayOf(place, one)) }
        }
    }

    // Continue watching

    fun videos(): List<Video> =
        list("SELECT url, title, image, position, duration FROM videos ORDER BY seen DESC", read = ::video)

    fun video(url: String): Video? =
        list("SELECT url, title, image, position, duration FROM videos WHERE url = ?", Address.normal(url), read = ::video).firstOrNull()

    private fun video(c: Cursor) = Video(c.getString(0), c.getString(1), c.getString(2), c.getDouble(3), c.getDouble(4))

    /** Remembers where a video was left; forgets it when it is finished. */
    fun saveVideo(video: Video, now: Long = System.currentTimeMillis()) {
        if (video.url.length > MAX_ADDRESS) return
        if (VideoRules.finished(video.position, video.duration)) return deleteVideo(video.url)
        if (!VideoRules.keep(video.position, video.duration)) return
        transaction { db ->
            val values = values("url" to Address.normal(video.url), "title" to video.title, "image" to video.image).apply {
                put("position", video.position)
                put("duration", video.duration)
                put("seen", now)
            }
            db.insertWithOnConflict("videos", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            db.execSQL("DELETE FROM videos WHERE url NOT IN (SELECT url FROM videos ORDER BY seen DESC LIMIT $VIDEOS)")
        }
    }

    fun deleteVideo(url: String) { writableDatabase.delete("videos", "url = ?", arrayOf(Address.normal(url))) }

    fun deleteVideos() { writableDatabase.delete("videos", null, null) }

    // Choices for one site

    fun sites(permission: String): List<String> =
        list("SELECT site FROM sites WHERE permission = ?", permission) { it.getString(0) }

    fun setSite(site: String, permission: String, on: Boolean) {
        val values = values("site" to site, "permission" to permission)
        if (on) writableDatabase.insertWithOnConflict("sites", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        else writableDatabase.delete("sites", "site = ? AND permission = ?", arrayOf(site, permission))
    }

    // Settings

    fun get(name: String): String? =
        list("SELECT value FROM settings WHERE name = ?", name) { it.getString(0) }.firstOrNull()

    fun set(name: String, value: String) {
        writableDatabase.insertWithOnConflict("settings", null, values("name" to name, "value" to value), SQLiteDatabase.CONFLICT_REPLACE)
    }

    var searchPrefix: String
        get() = get("search") ?: SEARCH.values.first()
        set(value) = set("search", value)

    var autoFullscreen: Boolean
        get() = get("autoFullscreen") != "no"
        set(value) = set("autoFullscreen", if (value) "yes" else "no")

    // Small helpers

    private fun values(vararg pairs: Pair<String, String>) =
        ContentValues().apply { for ((k, v) in pairs) put(k, v) }

    private inline fun transaction(work: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            work(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun <T> list(sql: String, vararg args: String, read: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(read(c)) } }

    companion object {
        const val BLOCKER_OFF = "blocker-off"
        const val PROTECTED_VIDEO = "protected-video"
        private const val VIDEOS = 12
        /** Longer ones are not made by people and could be too big to read back. */
        private const val MAX_ADDRESS = 8_000
        val SEARCH = linkedMapOf(
            "DuckDuckGo" to "https://duckduckgo.com/?q=",
            "Google" to "https://www.google.com/search?q=",
            "Qwant" to "https://www.qwant.com/?q=",
        )

        @Volatile private var shared: Store? = null

        fun get(context: Context): Store =
            shared ?: synchronized(this) { shared ?: Store(context.applicationContext).also { shared = it } }
    }
}
