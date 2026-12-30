package fr.salon.tv.page

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import fr.salon.tv.BuildConfig
import fr.salon.tv.blocker.Blocker
import fr.salon.tv.core.Address
import fr.salon.tv.core.DialogAnswer
import fr.salon.tv.core.DialogLimit
import fr.salon.tv.core.PopupAction
import fr.salon.tv.core.Popups
import fr.salon.tv.core.Presses
import fr.salon.tv.player.VideoReport
import fr.salon.tv.player.Watching
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.lang.ref.WeakReference
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** What the page view needs from the app. Everything is called on the main thread. */
interface PageHost {
    fun onPage(url: String)
    fun onImage(image: String)
    fun onProgress(percent: Int)
    fun onBlocked(count: Int)
    fun onVideo(report: VideoReport)
    val fullscreen: Boolean
    fun onFullscreen(view: View, close: () -> Unit)
    /** [bySite] is false if the web engine stopped. */
    fun onFullscreenClosed(bySite: Boolean)
    fun onInsecure(url: String)
    fun onNoDownload()
    /** The web engine keeps crashing on this page, or the page never stops showing messages. */
    fun onGaveUp()
    fun askNewPage(url: String, open: () -> Unit)
    /** Answers with null if there was no chance to ask. */
    fun askProtectedVideo(site: String, answer: (Boolean?) -> Unit)
}

/** The single live web page, with the ad blocker and the page script connected to it. */
@SuppressLint("ViewConstructor")
class PageView(context: Context, private val host: PageHost, private val watching: Watching) : FrameLayout(context) {
    private val main = Handler(Looper.getMainLooper())
    /** A page that sends more work than this gets the rest not done. */
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, ArrayBlockingQueue(64), ThreadPoolExecutor.DiscardPolicy())
    private val script = context.assets.open("bridge.js").bufferedReader().use { it.readText() }
    private val blocked = AtomicInteger()
    private var countPosted = false
    private var web: WebView? = null
    private var mainFrame: JavaScriptReplyProxy? = null
    private var crashes = 0
    private var lastCrash = 0L
    private val presses = Presses()
    private val dialogs = DialogLimit()
    /** Sites whose protected video the user refused on this page. */
    private val refused = mutableSetOf<String>()
    private val asking = mutableMapOf<String, MutableList<PermissionRequest>>()
    /** Nothing may load or play while the app is not on the screen; what should open then waits here. */
    private var stopped = false
    private var waiting = ""

    /** The address of the page on the screen. While another page loads, this is still the old one. */
    val url get() = watching.url
    /** The page that requests belong to: the one being loaded. Read by the engine's own threads. */
    @Volatile private var requestPage = ""

    val blockedCount get() = blocked.get()
    val canGoBack get() = web?.canGoBack() == true
    val isAtTop get() = (web?.scrollY ?: 0) == 0
    val content: View? get() = web

    fun open(address: String) {
        if (!Address.isWeb(address)) return
        waiting = if (stopped) address else ""
        if (stopped) return
        if (url.isEmpty()) begin(address)
        requestPage = address
        (web ?: create()).loadUrl(address)
    }

    fun goBack() {
        watching.pressed()
        web?.goBack()
    }

    fun reload() { web?.let { if (it.url == null) open(url) else it.reload() } }

    /** Adverts that the engine keeps in memory would come back without passing the ad blocker. */
    fun reloadFresh() {
        web?.clearCache(false)
        reload()
    }

    fun pause() {
        stopped = true
        web?.onPause()
    }

    fun resume() {
        stopped = false
        web?.onResume()
        if (waiting.isNotEmpty()) open(waiting)
    }

    /** The user pressed OK on the page. */
    fun pressed() {
        presses.pressed(SystemClock.uptimeMillis())
        watching.pressed()
    }

    val justPressed get() = presses.justPressed(SystemClock.uptimeMillis())

    /** Frees the page and its memory. */
    fun close() {
        web?.let { removeView(it); it.destroy() }
        web = null
        mainFrame = null
        waiting = ""
        watching.close(SystemClock.uptimeMillis())
    }

    fun destroy() {
        close()
        worker.shutdown()
    }

    // Commands for the page's video

    fun toggleVideo() = tellVideo("toggle")
    fun pauseVideo() = tellVideo("pause")
    fun seekVideo(position: Double) = tellVideo("seek") { put("p", position) }

    /**
     * A page may only fill the screen just after a key press, so one is sent along.
     * Shift and similar keys do not count for the engine; sites have no use for Break.
     */
    fun fillScreen() {
        val view = web ?: return
        presses.sentOwnKey(SystemClock.uptimeMillis())
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            view.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_BREAK))
        }
        main.postDelayed({ tellVideo("full") }, 80)
    }

    private fun tellVideo(command: String, fill: JSONObject.() -> Unit = {}) {
        (watching.frame as? JavaScriptReplyProxy)?.let { tell(it, JSONObject().put("c", command).apply(fill)) }
    }

    private fun tell(frame: JavaScriptReplyProxy, message: JSONObject) {
        try {
            frame.postMessage(message.toString())
        } catch (e: IllegalStateException) {
            Log.d("Salon", "The frame is gone")
        }
    }

    // Helpers for the pointer. Page coordinates are screen pixels divided by the page's scale.

    fun nearestButton(x: Float, y: Float, found: (Float, Float) -> Unit) = ask("__salonNear", x, y) { answer, scale ->
        val at = JSONArray(answer)
        found((at.getDouble(0) * scale).toFloat(), (at.getDouble(1) * scale).toFloat())
    }

    fun canScrollUp(x: Float, y: Float, answer: (Boolean) -> Unit) =
        ask("__salonCanScrollUp", x, y) { text, _ -> answer(text == "true") }

    @Suppress("DEPRECATION") // The replacement callback reports the same number later.
    private fun ask(function: String, x: Float, y: Float, use: (String, Float) -> Unit) {
        val view = web ?: return
        val scale = view.scale
        view.evaluateJavascript("$function(${x / scale},${y / scale})") { text ->
            if (view !== web) return@evaluateJavascript
            try { use(text ?: "null", scale) } catch (_: JSONException) { /* null: nothing near */ }
        }
    }

    // Setting up

    private fun begin(address: String) {
        val now = SystemClock.uptimeMillis()
        watching.page(address, now)
        requestPage = address
        dialogs.newPage(now)
        refused.clear()
        blocked.set(0)
        host.onBlocked(0)
        host.onPage(address)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(): WebView {
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        val view = WebView(context)
        view.setBackgroundColor(Color.WHITE)
        view.isVerticalScrollBarEnabled = true
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            setGeolocationEnabled(false)
            // Sites treat "wv" as an app's built-in page and often refuse to play video in it.
            userAgentString = userAgentString.replace("; wv", "").replace(Regex(" Version/\\S+"), "").replace(" Mobile ", " ")
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
        view.webViewClient = Client()
        view.webChromeClient = Chrome()
        view.setDownloadListener { _, _, _, _, _ ->
            requestPage = url
            host.onNoDownload()
        }
        WebViewCompat.addWebMessageListener(view, "salonPort", setOf("*")) { from, message, origin, mainFrame, reply ->
            if (from === web) message.data?.let { onMessage(it, origin.toString(), mainFrame, reply) }
        }
        WebViewCompat.addDocumentStartJavaScript(view, script, setOf("*"))
        ServiceWorkerController.getInstance().setServiceWorkerClient(Workers(this))
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        view.requestFocus()
        web = view
        return view
    }

    // Messages from pages. Any page can send anything here, so everything is checked.

    private fun onMessage(text: String, origin: String, isMain: Boolean, frame: JavaScriptReplyProxy) {
        if (text.length > 400_000) return
        val message = try { JSONObject(text) } catch (_: JSONException) { return }
        when (message.optString("t")) {
            "hello" -> {
                if (isMain) mainFrame = frame
                hide(origin, frame)
            }
            "nofull" -> if (frame === watching.frame) mainFrame?.let {
                tell(it, JSONObject().put("c", "fullframe").put("w", message.optInt("w")).put("h", message.optInt("h")))
            }
            "names" -> hideNames(message.optString("c"), message.optString("i"), origin, frame)
            "video" -> onVideo(message, isMain, frame)
            "meta" -> if (frame === mainFrame) {
                val image = listOf("image", "icon").map { message.optString(it).take(2_000) }.firstOrNull(Address::isWeb).orEmpty()
                val address = message.optString("a")
                watching.picture(address, image)
                if (image.isNotEmpty() && Address.normal(address) == url) host.onImage(image)
            }
        }
    }

    private fun hide(origin: String, frame: JavaScriptReplyProxy) {
        if (!Address.isWeb(origin) || !Blocker.isOn(url)) return
        worker.execute {
            val hiding = Blocker.hiding("$origin/") ?: return@execute
            val answer = JSONObject().put("c", "hide").put("css", hiding.css).put("names", hiding.generic)
            main.post { tell(frame, answer) }
        }
    }

    private fun hideNames(classes: String, ids: String, origin: String, frame: JavaScriptReplyProxy) {
        if (!Address.isWeb(origin) || !Blocker.isOn(url)) return
        worker.execute {
            val exceptions = Blocker.hiding("$origin/")?.exceptions ?: return@execute
            val css = Blocker.hideNames(classes, ids, exceptions)
            if (css.isNotEmpty()) main.post { tell(frame, JSONObject().put("c", "css").put("css", css)) }
        }
    }

    private fun onVideo(message: JSONObject, isMain: Boolean, frame: JavaScriptReplyProxy) {
        // The last words of a page that is already gone must not count for the new one.
        if (isMain && frame !== mainFrame) return
        val state = when (message.optString("s")) {
            "playing" -> VideoReport.State.PLAYING
            "paused" -> VideoReport.State.PAUSED
            "ended" -> VideoReport.State.ENDED
            else -> return
        }
        fun number(name: String) = message.optDouble(name, 0.0).takeIf { it.isFinite() && it >= 0 } ?: 0.0
        val report = VideoReport(
            state, number("p"), number("d"), message.optBoolean("m"),
            message.optInt("w"), message.optInt("f"), message.optBoolean("k"),
            message.optInt("n"), if (isMain) message.optString("a") else null, message.optBoolean("u"), message.optBoolean("e"),
        )
        if (!watching.accept(frame, report, host.fullscreen, SystemClock.uptimeMillis())) return
        if (stopped && state == VideoReport.State.PLAYING) return pauseVideo()
        host.onVideo(report)
    }

    // The ad blocker

    private fun filter(request: WebResourceRequest): WebResourceResponse? {
        val address = request.url.toString()
        if (request.isForMainFrame) {
            if (Address.isWeb(address)) requestPage = address
            return null
        }
        if (!Blocker.shouldBlock(address, requestPage, request.requestHeaders.orEmpty())) return null
        main.post(::count)
        return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    private fun count() {
        blocked.incrementAndGet()
        if (countPosted) return
        countPosted = true
        main.postDelayed({ countPosted = false; host.onBlocked(blocked.get()) }, 400)
    }

    /** The engine keeps this for as long as the app runs, so it must not hold on to the screen. */
    private class Workers(view: PageView) : ServiceWorkerClient() {
        private val page = WeakReference(view)
        override fun shouldInterceptRequest(request: WebResourceRequest) = page.get()?.filter(request)
    }

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = filter(request)

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val to = request.url.toString()
            if (!request.isForMainFrame) return false
            if (!Address.isWeb(to)) return true
            // A jump to an advert that nobody clicked on.
            val clicked = presses.clicked(request.hasGesture(), SystemClock.uptimeMillis())
            if (!clicked && !request.isRedirect && Blocker.isAdPage(to, url)) { count(); return true }
            requestPage = to
            return false
        }

        override fun onPageStarted(view: WebView, address: String, icon: Bitmap?) {
            if (view === web && Address.isWeb(address)) begin(address)
        }

        override fun doUpdateVisitedHistory(view: WebView, address: String, reload: Boolean) {
            // Sites that change the address without loading a new page.
            if (view !== web || !Address.isWeb(address) || Address.normal(address) == url) return
            watching.moved(address, SystemClock.uptimeMillis())
            watching.title = view.title.orEmpty().take(300)
            requestPage = address
            host.onPage(address)
            // Sites put the new picture there a moment after the new address.
            main.postDelayed({ if (view === web && url == Address.normal(address)) mainFrame?.let { tell(it, JSONObject().put("c", "meta")) } }, 1_000)
        }

        @SuppressLint("WebViewClientOnReceivedSslError")
        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            // Not for the pictures and scripts of a page: those are simply missing.
            if (view !== web || !Address.samePage(error.url, requestPage)) return
            requestPage = url
            host.onInsecure(error.url)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            Log.w("Salon", "The web engine stopped; crashed: ${detail.didCrash()}")
            val address = url
            if (view !== web) return true
            watching.engineStopped(SystemClock.uptimeMillis())
            close()
            host.onFullscreenClosed(bySite = false)
            // Android often stops the engine of an app that is not on the screen; that is no crash.
            if (stopped) { waiting = address; return true }
            val now = SystemClock.elapsedRealtime()
            crashes = if (now - lastCrash < 60_000) crashes + 1 else 1
            lastCrash = now
            if (crashes > 2 || address.isEmpty()) host.onGaveUp() else open(address)
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, percent: Int) = host.onProgress(percent)

        override fun onReceivedTitle(view: WebView, text: String?) {
            if (view === web) watching.title = text.orEmpty().take(300)
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) =
            host.onFullscreen(view) { callback.onCustomViewHidden() }

        override fun onHideCustomView() = host.onFullscreenClosed(bySite = true)

        // Returning false lets the web engine show its own dialog.

        override fun onJsAlert(view: WebView, address: String, text: String, result: JsResult) = silent(result)
        override fun onJsConfirm(view: WebView, address: String, text: String, result: JsResult) = silent(result)
        override fun onJsPrompt(view: WebView, address: String, text: String, default: String?, result: JsPromptResult) = silent(result)

        override fun onJsBeforeUnload(view: WebView, address: String, text: String, result: JsResult) =
            // Here "cancel" would mean that the page may keep the user, so Back would do nothing.
            silent(result) { result.confirm() }

        private fun silent(result: JsResult, answer: () -> Unit = result::cancel): Boolean {
            val next = dialogs.next(SystemClock.uptimeMillis())
            if (next == DialogAnswer.SHOW) return false
            answer()
            if (next == DialogAnswer.GIVE_UP) main.post { if (web != null) host.onGaveUp() }
            return true
        }

        override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

        override fun onPermissionRequest(request: PermissionRequest) {
            val origin = request.origin.toString()
            if (request.resources.any { it != PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }) return request.deny()
            val site = Address.site(origin)
            if (site in refused) return request.deny()
            // Players ask several times at once; one answer is for all of them.
            asking[site]?.let { others -> if (others.size < 20) others.add(request) else request.deny(); return }
            asking[site] = mutableListOf(request)
            host.askProtectedVideo(site) { yes ->
                if (yes == false) refused.add(site)
                for (one in asking.remove(site).orEmpty()) if (yes == true) one.grant(one.resources) else one.deny()
            }
        }

        /** The address of a new window is only known once it loads, so a throw-away view catches it. */
        override fun onCreateWindow(view: WebView, dialog: Boolean, click: Boolean, result: Message): Boolean {
            if (!presses.clicked(click, SystemClock.uptimeMillis())) { count(); return false }
            val from = url
            val catcher = WebView(context)
            var done = false
            fun finish(to: String?) {
                if (done) return
                done = true
                main.post(catcher::destroy)
                if (to == null || view !== web) return
                when (Popups.decide(from, to, true, Blocker.isAdPage(to, from))) {
                    PopupAction.BLOCK -> count()
                    PopupAction.SAME_VIEW -> open(to)
                    PopupAction.ASK -> host.askNewPage(to) { open(to) }
                }
            }
            catcher.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                    finish(request.url.toString())
                    return true
                }

                override fun onPageStarted(v: WebView, address: String, icon: Bitmap?) {
                    if (address != "about:blank") { v.stopLoading(); finish(address) }
                }

                override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail) = true
            }
            main.postDelayed({ finish(null) }, 5_000)
            (result.obj as WebView.WebViewTransport).webView = catcher
            result.sendToTarget()
            return true
        }
    }
}
