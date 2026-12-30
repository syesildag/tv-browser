package fr.salon.tv.blocker

/** Refuses anything that is not clearly a complete filter list, such as a hotel Wi-Fi login page. */
object ListCheck {
    fun accept(text: String, previousLines: Int): Boolean {
        val head = text.take(2_000).trimStart('\uFEFF', ' ', '\n', '\r')
        if (head.startsWith("<")) return false
        if (!head.startsWith("[Adblock", ignoreCase = true) && !head.contains("! Title:")) return false
        val lines = lines(text)
        return lines >= 100 && lines * 2 >= previousLines
    }

    fun lines(text: String): Int = text.count { it == '\n' }
}
