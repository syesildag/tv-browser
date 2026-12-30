package fr.salon.tv.core

enum class PopupAction { BLOCK, SAME_VIEW, ASK }

/** What to do when a page wants to open a new window. */
object Popups {
    fun decide(from: String?, to: String?, userClick: Boolean, isAd: Boolean): PopupAction = when {
        !userClick || isAd || !Address.isWeb(to) -> PopupAction.BLOCK
        Address.site(from) == Address.site(to) -> PopupAction.SAME_VIEW
        else -> PopupAction.ASK
    }
}

/**
 * Tells what the user pressed from the key that the app itself sends to a page (see PageView.fillScreen).
 * For the web engine both are a "click", which allows the page a pop-up for the next five seconds.
 */
class Presses {
    private var pressedAt = -EFFECT
    private var ownKeyAt = -EFFECT

    fun pressed(now: Long) { pressedAt = now }
    fun sentOwnKey(now: Long) { ownKeyAt = now }

    /** Did the user cause this? [engineSays] is the opinion of the web engine. */
    fun clicked(engineSays: Boolean, now: Long) = engineSays && (now - ownKeyAt > EFFECT || pressedAt > ownKeyAt)

    /** The page may still be busy with what the user pressed, such as a link. */
    fun justPressed(now: Long) = now - pressedAt < 800

    private companion object { const val EFFECT = 5_000L }
}

enum class DialogAnswer { SHOW, SILENT, GIVE_UP }

/** Keeps a page from trapping the remote with endless messages. */
class DialogLimit {
    private var count = 0
    private var last = 0L

    /** A page that loads itself again and again does not get new dialogs. */
    fun newPage(now: Long) { if (now - last > 30_000) count = 0 }

    fun next(now: Long): DialogAnswer {
        last = now
        count++
        return if (count <= 2) DialogAnswer.SHOW else if (count == 50) DialogAnswer.GIVE_UP else DialogAnswer.SILENT
    }
}
