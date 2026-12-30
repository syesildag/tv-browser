package fr.salon.tv.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import fr.salon.tv.R
import fr.salon.tv.page.PageView
import fr.salon.tv.ui.Ui
import fr.salon.tv.ui.Ui.dp
import fr.salon.tv.ui.Ui.label
import fr.salon.tv.ui.Ui.show

/** The full screen video with a thin bar that appears when a key is pressed. */
@SuppressLint("ViewConstructor")
class PlayerOverlay(context: Context, private val page: PageView) : FrameLayout(context) {
    private val picture = FrameLayout(context)
    private val panel = LinearLayout(context)
    private val icon = ImageView(context)
    private val now = context.label(16f)
    private val total = context.label(16f, Ui.FAINT)
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
    private val hidePanel = Runnable { panel.show(false) }
    private val sendSeek = Runnable { wanted?.let(page::seekVideo) }
    private var last: VideoReport? = null
    private var wanted: Double? = null
    private var wantedAt = 0L
    private var lastRepeat = 0L

    val content: View? get() = picture.getChildAt(0)
    /** False when the page has not told us about a video, such as a player drawn in another way. */
    val knowsVideo get() = last != null

    init {
        setBackgroundColor(Color.BLACK)
        addView(picture, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        panel.gravity = Gravity.CENTER_VERTICAL
        panel.background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(Color.argb(210, 0, 0, 0), Color.TRANSPARENT))
        panel.setPadding(dp(40), dp(36), dp(40), dp(24))
        progress.max = 1000
        progress.progressTintList = android.content.res.ColorStateList.valueOf(Ui.ACCENT)
        panel.addView(icon, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(14) })
        panel.addView(now)
        panel.addView(progress, LinearLayout.LayoutParams(0, dp(6), 1f).apply { marginStart = dp(14); marginEnd = dp(14) })
        panel.addView(total)
        addView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        panel.show(false)
    }

    private fun dp(value: Int) = context.dp(value)

    fun open(view: View) {
        picture.removeAllViews()
        picture.addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
        wanted = null
        show(true)
    }

    fun close() {
        removeCallbacks(hidePanel)
        removeCallbacks(sendSeek)
        panel.show(false)
        picture.removeAllViews()
        show(false)
    }

    fun forget() { last = null }

    fun onVideo(report: VideoReport) {
        last = report
        val target = wanted
        if (target != null && (Math.abs(report.position - target) < 3 || SystemClock.uptimeMillis() - wantedAt > 6_000)) wanted = null
        if (panel.visibility == VISIBLE) draw(report)
        if (report.state == VideoReport.State.PAUSED && visibility == VISIBLE) reveal(8_000)
    }

    /** Returns true if the key was for the video. */
    fun onKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            -> if (down && event.repeatCount == 0) {
                val playing = last?.state == VideoReport.State.PLAYING
                val wrongWay = event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY && playing || event.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE && !playing
                if (!wrongWay) page.toggleVideo()
                reveal()
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> if (down) skip(-1, event)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (down) skip(1, event)
            else -> return false
        }
        return true
    }

    private fun skip(direction: Int, event: KeyEvent) {
        val report = last ?: return
        reveal()
        if (!report.canSeek && report.duration == 0.0) return
        val time = SystemClock.uptimeMillis()
        if (event.repeatCount > 0 && time - lastRepeat < 250) return
        lastRepeat = time
        val from = wanted ?: report.position
        val end = if (report.duration > 0) report.duration else Double.MAX_VALUE
        wanted = (from + direction * VideoRules.step(event.eventTime - event.downTime)).coerceIn(0.0, end)
        wantedAt = time
        draw(report)
        // Several quick presses become one jump, which is much faster than many.
        removeCallbacks(sendSeek)
        postDelayed(sendSeek, 350)
    }

    private fun reveal(forMs: Long = 3_000) {
        last?.let(::draw)
        panel.show(last != null)
        removeCallbacks(hidePanel)
        postDelayed(hidePanel, forMs)
    }

    private fun draw(report: VideoReport) {
        val position = wanted ?: report.position
        val live = report.duration == 0.0
        icon.setImageResource(if (report.state == VideoReport.State.PLAYING) R.drawable.ic_play else R.drawable.ic_pause)
        now.show(!live)
        now.text = VideoRules.clock(position)
        total.text = if (live) context.getString(R.string.live) else VideoRules.clock(report.duration)
        progress.progress = if (live) 1000 else (position / report.duration * 1000).toInt()
    }
}
