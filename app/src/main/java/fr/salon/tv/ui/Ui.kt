package fr.salon.tv.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.SystemClock
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import fr.salon.tv.R
import fr.salon.tv.core.MenuSteps
import fr.salon.tv.core.Nudge

/** Colours and small building blocks shared by all screens. */
object Ui {
    val BACK = Color.rgb(16, 18, 24)
    val PANEL = Color.rgb(36, 40, 51)
    val TEXT = Color.rgb(240, 242, 247)
    val FAINT = Color.rgb(160, 168, 184)
    val ACCENT = Color.rgb(255, 179, 71)

    fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    fun rounded(color: Int, radius: Float, border: Int = 0, borderColor: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        if (border > 0) setStroke(border, borderColor)
    }

    /** A background that gets a clear outline while the remote is on it. */
    fun Context.focusable(color: Int, radius: Int) = StateListDrawable().apply {
        val r = dp(radius).toFloat()
        addState(intArrayOf(android.R.attr.state_focused), rounded(color, r, dp(3), ACCENT))
        addState(intArrayOf(), rounded(color, r))
    }

    fun Context.label(size: Float, color: Int = TEXT, lines: Int = 1) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        maxLines = lines
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
    }

    fun Context.iconButton(icon: Int, name: Int, click: () -> Unit) = ImageButton(this).apply {
        setImageResource(icon)
        contentDescription = getString(name)
        background = focusable(PANEL, 22)
        isFocusable = true
        setOnClickListener { click() }
    }

    fun Context.dialog(): AlertDialog.Builder {
        val steps = MenuSteps()
        return AlertDialog.Builder(this, R.style.Dialog).setOnKeyListener { dialog, code, event ->
            val nudge = Nudge.of(code) ?: return@setOnKeyListener false
            val view = (dialog as AlertDialog).window?.decorView
            if (event.action == KeyEvent.ACTION_DOWN && view != null) steps.press(nudge, view)
            true
        }
    }

    /** Presses the arrow key as if it came from a remote, so that the focus moves as always. */
    fun MenuSteps.press(nudge: Nudge, window: View) {
        val key = move(nudge, SystemClock.uptimeMillis()) ?: return
        val keyboard = BaseInputConnection(window, false)
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) keyboard.sendKeyEvent(KeyEvent(action, key))
    }

    /** Yes/no question. The safe answer has the focus. Back means no. */
    fun Context.askUser(text: String, yes: Int, no: Int, answer: (Boolean) -> Unit): AlertDialog =
        dialog().setMessage(text)
            .setPositiveButton(yes) { _, _ -> answer(true) }
            .setNegativeButton(no) { _, _ -> answer(false) }
            .setOnCancelListener { answer(false) }
            .show()
            .also { it.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus() }

    /** Asks for one line of text. */
    fun Context.askText(title: Int, start: String, address: Boolean, answer: (String) -> Unit) {
        val field = EditText(this).apply {
            setText(start)
            setSelectAllOnFocus(true)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or
                if (address) InputType.TYPE_TEXT_VARIATION_URI else InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        val box = FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(field) }
        val dialog = dialog().setTitle(title).setView(box)
            .setPositiveButton(R.string.ok) { _, _ -> answer(field.text.toString()) }
            .setNegativeButton(R.string.cancel, null)
            .create()
        field.setOnEditorActionListener { _, action, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (action != EditorInfo.IME_ACTION_GO && action != EditorInfo.IME_ACTION_DONE && !enter) return@setOnEditorActionListener false
            dialog.dismiss()
            answer(field.text.toString())
            true
        }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        field.requestFocus()
    }

    fun View.show(visible: Boolean) { visibility = if (visible) View.VISIBLE else View.GONE }
}
