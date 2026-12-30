package fr.salon.tv.page

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.KeyEvent
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import fr.salon.tv.R
import fr.salon.tv.ui.Ui
import fr.salon.tv.ui.Ui.dp
import fr.salon.tv.ui.Ui.focusable
import fr.salon.tv.ui.Ui.iconButton
import fr.salon.tv.ui.Ui.label

/** The bar above a page: back, reload, start screen, address, save, ad blocker. */
@SuppressLint("ViewConstructor")
class PageBar(context: Context, private val actions: Actions) : LinearLayout(context) {
    interface Actions {
        fun back()
        fun reload()
        fun home()
        fun editAddress()
        fun toggleBookmark()
        fun toggleBlocker()
        fun closeBar()
    }

    private val address: TextView
    private val star: ImageButton
    private val shield: TextView

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Ui.BACK)
        setPadding(dp(20), dp(10), dp(20), dp(10))
        fun icon(icon: Int, name: Int, click: () -> Unit) = context.iconButton(icon, name, click).also {
            addView(it, LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(8) })
        }
        icon(R.drawable.ic_back, R.string.back, actions::back)
        icon(R.drawable.ic_reload, R.string.reload, actions::reload)
        icon(R.drawable.ic_home, R.string.home, actions::home)
        address = context.label(16f).apply {
            background = context.focusable(Ui.PANEL, 22)
            setPadding(dp(18), 0, dp(18), 0)
            isFocusable = true
            setOnClickListener { actions.editAddress() }
        }
        addView(address, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        star = icon(R.drawable.ic_star_border, R.string.save, actions::toggleBookmark)
        shield = context.label(15f).apply {
            background = context.focusable(Ui.PANEL, 22)
            setPadding(dp(14), 0, dp(16), 0)
            compoundDrawablePadding = dp(6)
            isFocusable = true
            setOnClickListener { actions.toggleBlocker() }
        }
        addView(shield, LayoutParams(LayoutParams.WRAP_CONTENT, dp(44)))
    }

    private fun dp(value: Int) = context.dp(value)

    fun show(url: String, saved: Boolean, blockerOn: Boolean, blocked: Int) {
        address.text = url.removePrefix("https://")
        star.setImageResource(if (saved) R.drawable.ic_star else R.drawable.ic_star_border)
        star.contentDescription = context.getString(if (saved) R.string.remove_bookmark else R.string.save)
        shield.text = if (blockerOn) blocked.toString() else context.getString(R.string.off)
        shield.setCompoundDrawablesRelativeWithIntrinsicBounds(if (blockerOn) R.drawable.ic_shield else R.drawable.ic_shield_off, 0, 0, 0)
        shield.contentDescription = context.getString(if (blockerOn) R.string.blocker_on else R.string.blocker_off, blocked)
    }

    fun focus() { address.requestFocus() }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (event.action == KeyEvent.ACTION_DOWN) actions.closeBar()
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
