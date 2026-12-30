package fr.salon.tv.blocker

/**
 * Works out what a request is for, because the web engine does not say.
 *
 * The names are those of the filter lists. An unclear request gives both kinds it can be.
 */
object RequestTypes {
    private val SCRIPT_OR_DATA = listOf("script", "xmlhttprequest")
    private val BY_ENDING = mapOf(
        "js" to "script", "mjs" to "script", "css" to "stylesheet",
        "png" to "image", "jpg" to "image", "jpeg" to "image", "gif" to "image", "webp" to "image",
        "svg" to "image", "ico" to "image", "avif" to "image",
        "woff" to "font", "woff2" to "font", "ttf" to "font", "otf" to "font",
        "mp4" to "media", "webm" to "media", "m4s" to "media", "ts" to "media", "m3u8" to "media",
        "mpd" to "media", "mp3" to "media", "aac" to "media", "m4a" to "media",
        "json" to "xmlhttprequest",
    )
    private val BY_DESTINATION = mapOf(
        "script" to "script", "worker" to "script", "style" to "stylesheet", "image" to "image",
        "font" to "font", "video" to "media", "audio" to "media", "track" to "media",
        "iframe" to "subdocument", "frame" to "subdocument", "document" to "document",
        "object" to "object", "embed" to "object", "empty" to "xmlhttprequest",
    )

    fun guess(mainFrame: Boolean, headers: Map<String, String>, url: String): List<String> {
        if (mainFrame) return listOf("document")
        val lower = headers.entries.associate { it.key.lowercase() to it.value.lowercase() }
        BY_DESTINATION[lower["sec-fetch-dest"]]?.let { return listOf(it) }
        val accept = lower["accept"].orEmpty()
        return when {
            accept.startsWith("text/css") -> listOf("stylesheet")
            accept.startsWith("image/") -> listOf("image")
            accept.startsWith("text/html") -> listOf("subdocument")
            else -> BY_ENDING[ending(url)]?.let(::listOf) ?: SCRIPT_OR_DATA
        }
    }

    private fun ending(url: String): String {
        val path = url.substringAfter("://").substringBefore('?').substringBefore('#')
        return path.substringAfter('/', "").substringAfterLast('/').substringAfterLast('.', "").lowercase()
    }
}
