package fr.salon.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.text.format.DateUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import fr.salon.tv.blocker.Blocker
import fr.salon.tv.blocker.ListUpdater
import fr.salon.tv.blocker.UpdateJob
import fr.salon.tv.blocker.UpdateResult
import fr.salon.tv.core.Address
import fr.salon.tv.core.BackAction
import fr.salon.tv.core.BackRules
import fr.salon.tv.core.MenuSteps
import fr.salon.tv.core.Nudge
import fr.salon.tv.home.HomeView
import fr.salon.tv.home.Images
import fr.salon.tv.page.PageBar
import fr.salon.tv.page.PageHost
import fr.salon.tv.page.PageView
import fr.salon.tv.page.Pointer
import fr.salon.tv.player.PlayerOverlay
import fr.salon.tv.player.VideoReport
import fr.salon.tv.player.VideoRules
import fr.salon.tv.player.Watching
import fr.salon.tv.store.Store
import fr.salon.tv.store.Video
import fr.salon.tv.ui.Ui
import fr.salon.tv.ui.Ui.askText
import fr.salon.tv.ui.Ui.askUser
import fr.salon.tv.ui.Ui.dialog
import fr.salon.tv.ui.Ui.dp
import fr.salon.tv.ui.Ui.press
import fr.salon.tv.ui.Ui.show

/** The only screen: start screen, page and full screen video lie on top of each other here. */
class MainActivity : Activity(), PageHost, PageBar.Actions, HomeView.Actions {
    private lateinit var store: Store
    private lateinit var images: Images
    private lateinit var root: FrameLayout
    private lateinit var home: HomeView
    private lateinit var page: PageView
    private lateinit var bar: PageBar
    private lateinit var loading: ProgressBar
    private lateinit var player: PlayerOverlay
    private lateinit var pointer: Pointer

    private var closeFullscreen: (() -> Unit)? = null
    private var pointerInVideo = false
    private var askedFullscreenAt = 0L
    private lateinit var watching: Watching
    private var backHeld = false
    /** The question on the screen that a page caused. */
    private var question: AlertDialog? = null
    /** Nothing was heard of the video for a while. */
    private val quiet = Runnable { setPlaying(false) }

    private val onHome get() = home.visibility == View.VISIBLE
    override val fullscreen get() = closeFullscreen != null
    private val barOpen get() = bar.visibility == View.VISIBLE

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store.get(this)
        images = Images(this)
        root = FrameLayout(this)
        watching = Watching(store::video) { store.saveVideo(it) }
        page = PageView(this, this, watching)
        home = HomeView(this, store, images, this)
        bar = PageBar(this, this).apply { show(false) }
        player = PlayerOverlay(this, page).apply { show(false) }
        pointer = Pointer(this) { if (fullscreen) player.content else page.content }.apply {
            onTopEdge = ::openBarAtTop
            onRest = { x, y -> if (!fullscreen) page.nearestButton(x, y) { toX, toY -> snap(x, y, toX, toY) } }
        }
        loading = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = android.content.res.ColorStateList.valueOf(Ui.ACCENT)
            show(false)
        }
        val full = FrameLayout.LayoutParams.MATCH_PARENT
        val wrap = FrameLayout.LayoutParams.WRAP_CONTENT
        for (view in listOf(page, player, pointer)) root.addView(view, FrameLayout.LayoutParams(full, full))
        root.addView(loading, FrameLayout.LayoutParams(full, dp(3), Gravity.TOP))
        root.addView(bar, FrameLayout.LayoutParams(full, wrap, Gravity.TOP))
        root.addView(home, FrameLayout.LayoutParams(full, full))
        setContentView(root)

        Blocker.start(this, store.sites(Store.BLOCKER_OFF))
        UpdateJob.schedule(this)
        // Android hands over the old link again when it restores the app or opens it from the list of recent apps.
        if (state == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) openIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openIntent(intent)
    }

    /** A link from another app, such as the remote on the Mac. */
    private fun openIntent(intent: Intent) {
        val address = intent.dataString
        if (intent.action == Intent.ACTION_VIEW && Address.isWeb(address)) openPage(address!!)
    }

    override fun onResume() {
        super.onResume()
        page.resume()
    }

    override fun onPause() {
        super.onPause()
        remember()
        page.pauseVideo()
        pointer.release()
    }

    override fun onStop() {
        super.onStop()
        page.pause()
        setPlaying(false)
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        super.onDestroy()
        setPlaying(false)
        page.destroy()
        images.close()
    }

    // Moving between screens

    override fun openText(text: String) { Address.resolve(text, store.searchPrefix)?.let(::openPage) }

    override fun openVideo(video: Video) = openPage(video.url)

    override fun openPage(url: String) {
        leaveFullscreen()
        watching.opened(url, SystemClock.uptimeMillis())
        // The old page stays on the screen until the new one arrives, but quietly.
        page.pauseVideo()
        home.show(false)
        closeBar()
        page.open(url)
    }

    override fun home() {
        leaveFullscreen()
        bar.show(false)
        page.close()
        videoGone()
        loading.show(false)
        home.refresh()
        home.show(true)
    }

    override fun back() {
        if (page.canGoBack) { closeBar(); page.goBack() } else home()
    }

    override fun reload() {
        closeBar()
        remember()
        page.reload()
    }

    override fun editAddress() = askText(R.string.address, page.url, true, ::openText)

    private fun openBarAtTop() {
        if (fullscreen) return
        if (!page.isAtTop) return
        page.canScrollUp(pointer.width / 2f, pointer.height / 2f) { can -> if (!can) openBar() }
    }

    private fun openBar() {
        if (onHome || fullscreen) return
        pointer.release()
        drawBar()
        bar.show(true)
        pointer.show(false)
        page.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        bar.focus()
    }

    override fun closeBar() {
        bar.show(false)
        pointer.show(!onHome && (!fullscreen || pointerInVideo))
        page.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        page.content?.requestFocus()
    }

    private fun drawBar() = bar.show(page.url, store.isBookmarked(page.url), Blocker.isOn(page.url), page.blockedCount)

    override fun toggleBookmark() {
        val url = page.url
        if (store.isBookmarked(url)) {
            store.deleteBookmark(url)
            toast(R.string.bookmark_removed)
        } else {
            val saved = store.saveBookmark(url, watching.title.ifBlank { Address.label(url) }, watching.image)
            toast(if (saved) R.string.bookmark_saved else R.string.address_too_long)
        }
        drawBar()
    }

    override fun toggleBlocker() {
        val on = !Blocker.isOn(page.url)
        Blocker.setOn(page.url, on)
        store.setSite(Address.site(page.url), Store.BLOCKER_OFF, !on)
        Toast.makeText(this, getString(if (on) R.string.blocker_now_on else R.string.blocker_now_off, Address.site(page.url)), Toast.LENGTH_SHORT).show()
        closeBar()
        remember()
        page.reloadFresh()
    }

    // Keys

    private val menuSteps = MenuSteps()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        Nudge.of(event.keyCode)?.let { nudge ->
            val hasPointer = !onHome && !barOpen && (!fullscreen || pointerInVideo)
            if (event.action == KeyEvent.ACTION_DOWN) if (hasPointer) pointer.nudge(nudge) else menuSteps.press(nudge, root)
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK) return onBackKey(event)
        if (onHome || barOpen) return super.dispatchKeyEvent(event)
        if (fullscreen && !pointerInVideo) {
            if (player.onKey(event)) return true
            val vertical = event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
            // Up or Down brings the pointer, to reach the site's own buttons such as subtitles.
            if (vertical) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) setPointerInVideo(true)
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        val ok = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
        if (ok && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) page.pressed()
        // While text is being typed, the screen keyboard has already taken its own keys.
        if (isTyping() && event.keyCode != KeyEvent.KEYCODE_MENU) return super.dispatchKeyEvent(event)
        if (event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (event.action == KeyEvent.ACTION_UP) openBar()
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && watching.video != null) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) page.toggleVideo()
            return true
        }
        return pointer.onKey(event) || super.dispatchKeyEvent(event)
    }

    private fun isTyping() = root.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true

    private fun onBackKey(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) backHeld = false
            else if (!backHeld && (event.isLongPress || event.eventTime - event.downTime > 500) && !onHome && !fullscreen) {
                backHeld = true
                openBar()
            }
            return true
        }
        if (event.isCanceled || backHeld) return true
        when (BackRules.next(onHome, fullscreen, pointerInVideo, barOpen, page.canGoBack)) {
            BackAction.LEAVE_APP -> finish()
            BackAction.HIDE_POINTER -> setPointerInVideo(false)
            BackAction.EXIT_FULLSCREEN -> { watching.leftFullscreen(); leaveFullscreen() }
            BackAction.CLOSE_BAR -> closeBar()
            BackAction.PAGE_BACK -> page.goBack()
            BackAction.GO_HOME -> home()
        }
        return true
    }

    // Full screen

    private fun setPointerInVideo(on: Boolean) {
        pointerInVideo = on
        pointer.release()
        pointer.show(on)
    }

    override fun onFullscreen(view: View, close: () -> Unit) {
        leaveFullscreen()
        closeFullscreen = close
        bar.show(false)
        player.open(view)
        // Without a known video the remote keys could do nothing, so the pointer stays.
        setPointerInVideo(!player.knowsVideo)
    }

    override fun onFullscreenClosed(bySite: Boolean) {
        if (!fullscreen) return
        if (bySite) watching.pageLeftFullscreen(SystemClock.uptimeMillis())
        closeFullscreen = null
        pointerInVideo = false
        player.close()
        closeBar()
    }

    private fun leaveFullscreen() {
        val close = closeFullscreen ?: return
        onFullscreenClosed(bySite = false)
        close()
    }

    // Reports from the page

    override fun onPage(url: String) {
        if (watching.video == null) videoGone()
        if (barOpen) drawBar()
    }

    override fun onImage(image: String) {
        store.addPicture(page.url, image)
        // The address as it was typed, if the site sent us on from there.
        store.addPicture(watching.opened, image)
    }

    override fun onProgress(percent: Int) {
        loading.progress = percent
        loading.show(!onHome && percent < 100)
    }

    override fun onBlocked(count: Int) { if (barOpen) drawBar() }

    override fun onVideo(report: VideoReport) {
        if (onHome) return
        val first = !player.knowsVideo
        player.onVideo(report)
        if (first && fullscreen && pointerInVideo) setPointerInVideo(false)
        val playing = report.state == VideoReport.State.PLAYING
        setPlaying(playing)
        watching.resumeAt()?.let { return page.seekVideo(it) }
        val now = SystemClock.uptimeMillis()
        watching.remember(now, if (playing) 10_000 else Watching.PAGE_WAIT)
        if (playing && !fullscreen && !barOpen && !page.justPressed && now - askedFullscreenAt > 4_000 && watching.mayFill() &&
            VideoRules.autoFullscreen(store.autoFullscreen, report.muted, report.width, report.frameWidth)
        ) {
            askedFullscreenAt = now
            page.fillScreen()
        }
    }

    private fun videoGone() {
        player.forget()
        setPlaying(false)
    }

    private fun setPlaying(playing: Boolean) {
        UpdateJob.videoPlaying = playing
        root.removeCallbacks(quiet)
        if (playing) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            root.postDelayed(quiet, 30_000)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    /** Saves the place in the film now. While it plays this also happens every ten seconds. */
    private fun remember() = watching.remember(SystemClock.uptimeMillis(), 0)

    override fun onInsecure(url: String) {
        if (question?.isShowing == true) return
        question = dialog().setMessage(getString(R.string.insecure, Address.label(url))).setPositiveButton(R.string.ok, null).show()
    }

    override fun onNoDownload() = toast(R.string.no_downloads)

    override fun onGaveUp() { home(); toast(R.string.page_crashed) }

    /** One question at a time: a page must not pile them up. Answers with null if another one is still open. */
    private fun ask(text: String, yes: Int, no: Int, answer: (Boolean?) -> Unit) {
        if (question?.isShowing == true) return answer(null)
        pointer.release()
        question = askUser(text, yes, no, answer)
    }

    override fun askNewPage(url: String, open: () -> Unit) =
        ask(getString(R.string.new_page_question, Address.label(url)), R.string.open, R.string.stay) { yes -> if (yes == true) open() }

    override fun askProtectedVideo(site: String, answer: (Boolean?) -> Unit) {
        if (site in store.sites(Store.PROTECTED_VIDEO)) return answer(true)
        ask(getString(R.string.protected_question, site), R.string.allow, R.string.refuse) { yes ->
            if (yes == true) store.setSite(site, Store.PROTECTED_VIDEO, true)
            answer(yes)
        }
    }

    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    // Speech

    override val listen: (() -> Unit)?
        get() = if (speech().resolveActivity(packageManager) == null) null else ({ startActivityForResult(speech(), SPEECH) })

    private fun speech() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)

    @Deprecated("The replacement needs a library this app does not use")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (request != SPEECH || result != RESULT_OK) return
        data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(::openText)
    }

    // Settings

    override fun openSettings() {
        val search = Store.SEARCH.entries.find { it.value == store.searchPrefix }?.key.orEmpty()
        val now = System.currentTimeMillis()
        val last = store.get(ListUpdater.LAST)?.toLongOrNull()
        val updated = when {
            last == null -> getString(R.string.with_the_app)
            now - last < DateUtils.MINUTE_IN_MILLIS -> getString(R.string.just_now)
            else -> DateUtils.getRelativeTimeSpanString(last, now, DateUtils.MINUTE_IN_MILLIS)
        }
        val items = listOf<Pair<String, () -> Unit>>(
            getString(R.string.setting_search, search) to ::chooseSearch,
            getString(R.string.setting_fullscreen, getString(if (store.autoFullscreen) R.string.on else R.string.off)) to {
                store.autoFullscreen = !store.autoFullscreen
                openSettings()
            },
            getString(R.string.setting_lists, updated) to ::updateLists,
            getString(R.string.setting_clear) to ::clearData,
            getString(R.string.setting_about) to ::about,
        )
        dialog().setTitle(R.string.settings)
            .setItems(items.map { it.first }.toTypedArray()) { _, which -> items[which].second() }
            .show()
    }

    private fun chooseSearch() {
        val names = Store.SEARCH.keys.toTypedArray()
        val now = Store.SEARCH.values.indexOf(store.searchPrefix)
        dialog().setTitle(R.string.search_with).setSingleChoiceItems(names, now) { dialog, which ->
            store.searchPrefix = Store.SEARCH.values.elementAt(which)
            dialog.dismiss()
        }.show()
    }

    private fun updateLists() {
        toast(R.string.updating)
        val app = applicationContext
        Thread({
            val result = ListUpdater(app, store).run()
            runOnUiThread {
                toast(
                    when (result) {
                        UpdateResult.UPDATED -> R.string.updated
                        UpdateResult.UNCHANGED -> R.string.up_to_date
                        UpdateResult.FAILED -> R.string.update_failed
                    },
                )
            }
        }, "list-update").start()
    }

    private fun clearData() {
        askUser(getString(R.string.clear_question), R.string.clear, R.string.cancel) { yes ->
            if (!yes) return@askUser
            CookieManager.getInstance().removeAllCookies(null)
            WebStorage.getInstance().deleteAllData()
            android.webkit.WebView(this).apply { clearCache(true); destroy() }
            store.deleteVideos()
            images.clear()
            home.refresh()
            toast(R.string.cleared)
        }
    }

    private fun about() {
        val licences = assets.open("licences.txt").bufferedReader().use { it.readText() }
        dialog().setTitle(getString(R.string.about_title, BuildConfig.VERSION_NAME)).setMessage(licences).setPositiveButton(R.string.ok, null).show()
    }

    private companion object { const val SPEECH = 1 }
}
