package fr.salon.tv.player

import fr.salon.tv.core.Address
import fr.salon.tv.store.Video

/** What a page says about its main video. [duration] is 0 for live video. */
class VideoReport(
    val state: State,
    val position: Double,
    val duration: Double,
    val muted: Boolean,
    val width: Int,
    val frameWidth: Int,
    val canSeek: Boolean,
    /** Changes when the frame starts another film. */
    val film: Int,
    /** Where the film started. Only the page itself knows; null for an embedded frame. */
    val address: String?,
    /** The user started or paused it, not the site. */
    val byUser: Boolean,
    /** The site has filled the screen with it. */
    val full: Boolean,
) {
    enum class State { PLAYING, PAUSED, ENDED }
}

/**
 * The page on the screen and its main video: which video that is, to which address it belongs,
 * and so what may be saved, gone back to, or fill the screen.
 *
 * Sites often change the address without loading a page, while the old film plays on for a moment.
 * Reports come from pages and may be lies. Free of Android, so that it can be tested on the Mac.
 * `now` is always in milliseconds, from any clock that does not jump.
 */
class Watching(private val load: (String) -> Video?, private val save: (Video) -> Unit) {
    /** One address that the loaded page has had. */
    private class Shown(val url: String) {
        var title = ""
        var image = ""
        /** How long a film of this address has really played. */
        var played = 0L
    }

    private class Start(val film: Int, val shown: Shown)

    private var page = Shown("")
    private val shown = LinkedHashMap<String, Shown>()
    /** Where the film of each embedded frame started. */
    private val starts = HashMap<Any, Start>()

    val url get() = page.url
    val image get() = page.image
    var title
        get() = page.title
        set(value) { page.title = value }

    /** The main video, and the frame that it is in. */
    var video: VideoReport? = null
        private set
    var frame: Any? = null
        private set
    private var heardAt = NEVER
    private var savedAt = NEVER

    /** What the user opened. A site may send us on from there, but once the user has pressed something, another page is another page. */
    private var asked = ""
    private var askedVideo: Video? = null
    private var loading = false
    private var pressed = false
    /** The address the user opened, while the page on the screen is still that one; otherwise empty. */
    val opened get() = if (loading) "" else asked

    /** The place to go back to, once the film has loaded. */
    private var resume: Video? = null
    /** The address of the film whose full screen was left; it must not come back by itself. */
    private var left = ""
    private var siteLeftAt = NEVER

    // Moving between pages

    /** The user opens [address]; the old page stays on the screen until [page] is called. */
    fun opened(address: String, now: Long) {
        remember(now, 0)
        asked = address
        askedVideo = load(address)
        loading = true
        pressed = false
        left = ""
    }

    /** The user did something on the page that may lead elsewhere. */
    fun pressed() { pressed = true }

    /** Another page has loaded, or the same one again. */
    fun page(address: String, now: Long) {
        close(now)
        loading = false
        arrive(address)
    }

    /** The site changed the address without loading a page. */
    fun moved(address: String, now: Long) {
        remember(now, PAGE_WAIT)
        arrive(address)
    }

    /** The page is gone. */
    fun close(now: Long) {
        remember(now, 0)
        video = null
        frame = null
        savedAt = NEVER
        starts.clear()
        shown.clear()
        page = Shown("")
    }

    private fun arrive(address: String) {
        if (pressed) { asked = ""; askedVideo = null }
        val url = Address.normal(address)
        page = shown.remove(url) ?: Shown(url)
        shown[url] = page
        if (shown.size > ADDRESSES) shown.remove(shown.keys.first())
        resume = load(url) ?: askedVideo.takeUnless { loading }
    }

    fun picture(address: String, image: String) { shown[Address.normal(address)]?.image = image }

    // The main video

    /** Takes a report from a frame. Returns false if it is not about the main video. */
    fun accept(from: Any, report: VideoReport, fullscreen: Boolean, now: Long): Boolean {
        val playing = report.state == VideoReport.State.PLAYING
        // Also for a frame that is not the main one yet: its film may be older than the address.
        if (playing && report.address == null && starts[from]?.film != report.film && (from in starts || starts.size < FRAMES)) {
            starts[from] = Start(report.film, page)
        }
        val before = video
        if (from !== frame && !takesOver(report, before, fullscreen, now - heardAt)) return false
        if (from === frame && before?.state == VideoReport.State.PLAYING && before.film == report.film) {
            owner()?.let { it.played += (now - heardAt).coerceIn(0, 2_000) }
        }
        video = report
        frame = from
        heardAt = now
        return true
    }

    /** May the video of another frame become the main one? The page script decides the same within a frame. */
    private fun takesOver(new: VideoReport, old: VideoReport?, fullscreen: Boolean, silence: Long): Boolean = when {
        new.full && old?.full != true && new.state != VideoReport.State.ENDED -> true
        // This also refuses the last words of a page that is already gone.
        new.state != VideoReport.State.PLAYING -> false
        old == null || old.state == VideoReport.State.ENDED -> true
        old.state == VideoReport.State.PLAYING && silence > 5_000 -> true
        fullscreen -> false
        old.state == VideoReport.State.PAUSED && old.byUser -> new.byUser && !new.muted
        new.muted != old.muted -> old.muted
        else -> old.state == VideoReport.State.PAUSED || new.width > old.width
    }

    /** The address that the main video belongs to, if this page really had it. */
    private fun owner(): Shown? = video?.let { v -> if (v.address == null) starts[frame]?.shown else shown[Address.normal(v.address)] }

    /** Where to jump to, if the film that was left here earlier has just started. */
    fun resumeAt(): Double? {
        val now = video ?: return null
        val saved = resume ?: return null
        if (now.state != VideoReport.State.PLAYING || owner() !== page || !VideoRules.sameFilm(now.duration, saved.duration)) return null
        // Only once: later the user may want to go back to the beginning.
        resume = null
        askedVideo = null
        return saved.position.takeIf { now.position < 5 }
    }

    /** Saves the place in the film, but not if that was done less than [wait] ago. */
    fun remember(now: Long, wait: Long) {
        val video = video ?: return
        val owner = owner() ?: return
        if (video.duration == 0.0 || now - savedAt < wait) return
        // Until we have jumped back to it, the old place is the right one.
        if (resume != null && owner === page && video.position < 30) return
        savedAt = now
        // A page cannot fill the list by only saying that it plays films.
        if (owner.played < REALLY_PLAYED && load(owner.url) == null) return
        save(Video(owner.url, owner.title.ifBlank { Address.label(owner.url) }, owner.image, video.position, video.duration))
    }

    // Full screen

    private fun filmAddress() = video?.let { v -> v.address?.let(Address::normal) ?: starts[frame]?.shown?.url } ?: url

    fun leftFullscreen() { left = filmAddress() }

    /** The site closed the full screen: with its own button, or because the film is over and the next one comes. */
    fun pageLeftFullscreen(now: Long) {
        val v = video
        val over = v != null && (v.state == VideoReport.State.ENDED || v.duration > 0 && v.position >= v.duration - 3)
        if (over) return
        leftFullscreen()
        siteLeftAt = now
    }

    /** The web engine stopped. Just before, it closes the full screen itself, which nobody asked for. */
    fun engineStopped(now: Long) { if (now - siteLeftAt < 1_000) left = "" }

    fun mayFill() = filmAddress() != left

    companion object {
        /** How often a page itself may cause a save. */
        const val PAGE_WAIT = 2_000L
        private const val REALLY_PLAYED = 10_000L
        private const val NEVER = -1_000_000_000L
        private const val ADDRESSES = 50
        private const val FRAMES = 100
    }
}
