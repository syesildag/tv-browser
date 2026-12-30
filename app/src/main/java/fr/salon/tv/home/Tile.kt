package fr.salon.tv.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import fr.salon.tv.ui.Ui
import fr.salon.tv.ui.Ui.dp
import fr.salon.tv.ui.Ui.label
import fr.salon.tv.ui.Ui.rounded

/** One bookmark or video. Without a picture it shows the first letter on a colour. */
@SuppressLint("ViewConstructor")
class Tile(context: Context, title: String, seed: String, image: String, images: Images, progress: Float? = null) : LinearLayout(context) {
    private val card = FrameLayout(context)

    init {
        orientation = VERTICAL
        isFocusable = true
        isLongClickable = true
        contentDescription = title
        val radius = context.dp(12).toFloat()
        card.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
        card.clipToOutline = true
        val hue = (seed.hashCode() and 0x7fffffff) % 360
        card.background = rounded(Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.45f, 0.42f)), 0f)
        val letter = context.label(44f).apply {
            text = seed.firstOrNull(Char::isLetterOrDigit)?.uppercase() ?: "?"
            gravity = Gravity.CENTER
        }
        card.addView(letter)
        val picture = ImageView(context)
        card.addView(picture)
        if (progress != null) {
            val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                this.progress = (progress * 1000).toInt()
                progressTintList = android.content.res.ColorStateList.valueOf(Ui.ACCENT)
            }
            card.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, context.dp(5), Gravity.BOTTOM))
        }
        addView(card, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(110)))
        val name = context.label(14f).apply { text = title; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f) }
        addView(name, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(30)))
        images.load(image) { bitmap ->
            // Icons are small: show them in the middle instead of stretching them.
            picture.scaleType = if (bitmap.width < 300) ImageView.ScaleType.CENTER_INSIDE else ImageView.ScaleType.CENTER_CROP
            if (bitmap.width < 300) context.dp(18).let { picture.setPadding(it, it, it, it) }
            picture.setImageBitmap(bitmap)
            letter.visibility = View.INVISIBLE
        }
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previous: android.graphics.Rect?) {
        super.onFocusChanged(focused, direction, previous)
        card.foreground = if (focused) rounded(Color.TRANSPARENT, context.dp(12).toFloat(), context.dp(3), Ui.ACCENT) else null
        animate().scaleX(if (focused) 1.05f else 1f).scaleY(if (focused) 1.05f else 1f).setDuration(120).start()
    }
}
