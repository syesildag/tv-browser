package fr.salon.tv.home

import android.annotation.SuppressLint
import android.app.Activity
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import fr.salon.tv.R
import fr.salon.tv.core.Address
import fr.salon.tv.store.Bookmark
import fr.salon.tv.store.Store
import fr.salon.tv.store.Video
import fr.salon.tv.ui.Ui
import fr.salon.tv.ui.Ui.askText
import fr.salon.tv.ui.Ui.askUser
import fr.salon.tv.ui.Ui.dialog
import fr.salon.tv.ui.Ui.dp
import fr.salon.tv.ui.Ui.focusable
import fr.salon.tv.ui.Ui.iconButton
import fr.salon.tv.ui.Ui.label

/** The start screen: search, bookmarks, and videos that were not finished. */
@SuppressLint("ViewConstructor")
class HomeView(
    private val activity: Activity,
    private val store: Store,
    private val images: Images,
    private val actions: Actions,
) : ScrollView(activity) {
    interface Actions {
        fun openText(text: String)
        fun openPage(url: String)
        fun openVideo(video: Video)
        /** Null if this TV has no speech input. */
        val listen: (() -> Unit)?
        fun openSettings()
    }

    /** The tile that was opened last; the remote returns to it. */
    private var opened: String? = null
    private val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    init {
        setBackgroundColor(Ui.BACK)
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        clipChildren = false
        column.clipChildren = false
        column.clipToPadding = false
        column.setPadding(dp(SIDE), dp(26), dp(SIDE), dp(40))
        addView(column)
        refresh()
    }

    private fun dp(value: Int) = activity.dp(value)

    /** Draws everything again; [focus] is the tile to stand on afterwards. */
    fun refresh(focus: String? = opened) {
        column.removeAllViews()
        column.addView(topRow(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))

        val bookmarks = store.bookmarks()
        title(R.string.bookmarks)
        val tiles = bookmarks.map { b ->
            tile(Tile(activity, b.title, Address.label(b.url), b.image, images), b.url, { actions.openPage(b.url) }) { bookmarkMenu(b) }
        }
        grid(tiles + addTile())

        val videos = store.videos()
        val videoTiles = videos.map { v ->
            val progress = (v.position / v.duration).toFloat()
            tile(Tile(activity, v.title, Address.label(v.url), v.image, images, progress), VIDEO + v.url, { actions.openVideo(v) }) { videoMenu(v) }
        }
        if (videoTiles.isNotEmpty()) {
            title(R.string.continue_watching)
            grid(videoTiles)
        }
        val target = focus?.let { column.findViewWithTag<View>(it) } ?: tiles.firstOrNull() ?: videoTiles.firstOrNull()
        post { (target ?: column.findViewWithTag(ADD))?.requestFocus() }
    }

    private fun tile(view: Tile, name: String, open: () -> Unit, menu: () -> Unit) = view.apply {
        tag = name
        setOnClickListener { opened = name; open() }
        setOnLongClickListener { menu(); true }
    }

    private fun topRow() = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        val field = activity.label(17f, Ui.FAINT).apply {
            text = activity.getString(R.string.search_hint)
            background = activity.focusable(Ui.PANEL, 24)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawablePadding = dp(10)
            setPadding(dp(18), 0, dp(18), 0)
            isFocusable = true
            setOnClickListener { activity.askText(R.string.search_hint, "", true, actions::openText) }
        }
        addView(field, LinearLayout.LayoutParams(0, dp(48), 1f))
        val square = { LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(10) } }
        actions.listen?.let { addView(activity.iconButton(R.drawable.ic_mic, R.string.speak, it), square()) }
        addView(activity.iconButton(R.drawable.ic_settings, R.string.settings, actions::openSettings), square())
    }

    private fun title(text: Int) {
        val view = activity.label(18f, Ui.FAINT).apply { setText(text) }
        column.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { topMargin = dp(18); bottomMargin = dp(8) })
    }

    private fun grid(tiles: List<View>) {
        for (group in tiles.chunked(COLUMNS)) {
            val row = LinearLayout(activity).apply { clipChildren = false; clipToPadding = false }
            for (i in 0 until COLUMNS) {
                val cell = group.getOrNull(i) ?: View(activity)
                row.addView(cell, LinearLayout.LayoutParams(0, dp(140), 1f).apply { if (i > 0) marginStart = dp(16) })
            }
            column.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(140)).apply { bottomMargin = dp(12) })
        }
    }

    private fun addTile() = activity.label(16f).apply {
        tag = ADD
        text = activity.getString(R.string.add)
        gravity = Gravity.CENTER
        background = activity.focusable(Ui.PANEL, 12)
        isFocusable = true
        setOnClickListener { addBookmark() }
    }

    private fun addBookmark() = activity.askText(R.string.address, "", true) { text ->
        val url = pageAddress(text) ?: return@askText
        if (!store.saveBookmark(url, Address.label(url), "")) return@askText
        refresh(url)
    }

    /** Only a real address can be a bookmark, not words to search for. */
    private fun pageAddress(text: String): String? {
        val url = Address.resolve(text, "")
        if (Address.isWeb(url)) return url
        if (text.isNotBlank()) activity.dialog().setMessage(R.string.not_an_address).setPositiveButton(R.string.ok, null).show()
        return null
    }

    private fun bookmarkMenu(b: Bookmark) {
        fun move(by: Int) { store.moveBookmark(b.id, by); refresh(b.url) }
        menu(
            b.title,
            R.string.open to { actions.openPage(b.url) },
            R.string.rename to {
                activity.askText(R.string.rename, b.title, false) { name ->
                    if (name.isNotBlank()) store.renameBookmark(b.id, name.trim())
                    refresh(b.url)
                }
            },
            R.string.change_address to {
                activity.askText(R.string.address, b.url, true) { text ->
                    val url = pageAddress(text) ?: return@askText
                    if (!store.changeBookmarkAddress(b.id, url)) {
                        activity.dialog().setMessage(R.string.already_bookmarked).setPositiveButton(R.string.ok, null).show()
                    }
                    refresh(url)
                }
            },
            R.string.move_left to { move(-1) },
            R.string.move_right to { move(1) },
            R.string.delete to {
                activity.askUser(activity.getString(R.string.delete_question, b.title), R.string.delete, R.string.cancel) { yes ->
                    if (yes) { store.deleteBookmark(b.id); refresh() }
                }
            },
        )
    }

    private fun videoMenu(v: Video) = menu(
        v.title,
        R.string.open to { actions.openVideo(v) },
        R.string.remove to { store.deleteVideo(v.url); refresh() },
        R.string.remove_all to { store.deleteVideos(); refresh() },
    )

    private fun menu(title: String, vararg items: Pair<Int, () -> Unit>) {
        activity.dialog().setTitle(title)
            .setItems(items.map { activity.getString(it.first) }.toTypedArray()) { _, which -> items[which].second() }
            .show()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // The Menu key does the same as holding OK.
        if (event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (event.action == KeyEvent.ACTION_UP) findFocus()?.performLongClick()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private companion object {
        const val SIDE = 48
        const val COLUMNS = 4
        const val ADD = "add"
        const val VIDEO = "video "
    }
}
