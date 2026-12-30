package fr.salon.tv.core

import java.net.URLEncoder

/** Turns what the user typed into something to open. */
object Address {
    private val WEB = Regex("^https?://[^/?#\\s]+.*", RegexOption.IGNORE_CASE)
    private val LOCAL = Regex("^(localhost|\\d{1,3}(\\.\\d{1,3}){3})(:\\d{1,5})?([/?#].*)?$", RegexOption.IGNORE_CASE)
    private val SITE = Regex("^([\\p{L}\\p{N}_-]+\\.)+\\p{L}[\\p{L}\\p{N}-]+(:\\d{1,5})?([/?#].*)?$")

    /** An address to load, or null if there is nothing to open. */
    fun resolve(input: String, searchPrefix: String): String? {
        val text = input.trim()
        return when {
            text.isEmpty() -> null
            WEB.matches(text) -> normal(text.replace(" ", "%20"))
            text.any(Char::isWhitespace) -> search(text, searchPrefix)
            LOCAL.matches(text) -> normal("http://$text")
            SITE.matches(text) -> normal("https://$text")
            else -> search(text, searchPrefix)
        }
    }

    private fun search(text: String, prefix: String) = prefix + URLEncoder.encode(text, "UTF-8")

    /** Only these may ever be opened, whoever asks: the user, a page or another app. */
    fun isWeb(url: String?): Boolean = url != null && WEB.matches(url)

    /** One spelling per address, the same as the web engine uses: `HTTPS://Arte.tv` becomes `https://arte.tv/`. */
    fun normal(url: String): String {
        if (!isWeb(url)) return url
        val start = url.indexOf("://") + 3
        val end = url.indexOfAny(charArrayOf('/', '?', '#'), start).let { if (it < 0) url.length else it }
        val authority = url.substring(start, end)
        val host = authority.substringAfterLast('@')
        val path = url.substring(end)
        return url.substring(0, start).lowercase() + authority.removeSuffix(host) + host.lowercase() +
            (if (path.startsWith('/')) path else "/$path")
    }

    /** Do both addresses lead to the same page, perhaps to another place in it? */
    fun samePage(a: String, b: String) = normal(a).substringBefore('#') == normal(b).substringBefore('#')

    /** The host in lower case, or an empty string. */
    fun host(url: String?): String {
        if (url == null || !isWeb(url)) return ""
        val authority = url.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }
        return authority.substringAfterLast('@').substringBefore(':').lowercase().trimEnd('.')
    }

    private val SHARED = setOf("co", "com", "net", "org", "gov", "gouv", "ac", "edu")

    /** The part of the host that belongs to one owner: `www.arte.tv` and `api.arte.tv` give `arte.tv`. */
    fun site(url: String?): String {
        val host = host(url)
        val parts = host.split('.')
        if (parts.size <= 2 || parts.all { p -> p.all(Char::isDigit) }) return host
        val shared = parts.last().length == 2 && parts[parts.size - 2] in SHARED
        return parts.takeLast(if (shared) 3 else 2).joinToString(".")
    }

    /** The host without `www.`, for showing to people. */
    fun label(url: String?): String = host(url).removePrefix("www.")
}
