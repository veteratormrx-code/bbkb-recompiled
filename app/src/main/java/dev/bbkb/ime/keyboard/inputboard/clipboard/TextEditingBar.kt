package dev.bbkb.ime.keyboard.inputboard.clipboard

import android.content.Context
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.inputmethodservice.InputMethodService
import android.view.inputmethod.InputConnection
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import dev.bbkb.ime.R
import dev.bbkb.ime.core.subtypeswitcher.InputTypeUtils
import dev.bbkb.ime.keyboard.KeyboardColorManager

/** Editing actions on the clipboard board. Uses the focused editor, themed from the keyboard palette. */
object TextEditingBar {
    @JvmStatic
    fun create(context: Context, editorContext: Context): HorizontalScrollView {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(KeyboardColorManager.backgroundColor)
        }
        val actions = listOf(
            R.string.text_edit_select_all to "all",
            R.string.text_edit_cut to "cut",
            R.string.text_edit_copy to "copy",
            R.string.text_edit_paste to "paste",
            R.string.text_edit_left to "left",
            R.string.text_edit_right to "right",
            R.string.text_edit_word_back to "word",
        )
        for ((label, action) in actions) {
            bar.addView(Button(context).apply {
                text = context.getString(label)
                setTextColor(KeyboardColorManager.textColor)
                setBackgroundColor(KeyboardColorManager.keyColor)
                setOnClickListener {
                    val ime = editorContext as? InputMethodService ?: return@setOnClickListener
                    val editor = ime.currentInputEditorInfo ?: return@setOnClickListener
                    if (!InputTypeUtils.isAnyPasswordInputType(editor.inputType)) {
                        perform(ime.currentInputConnection, action)
                    }
                }
            })
        }
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(bar)
        }
    }

    @JvmStatic
    @JvmOverloads
    fun perform(connection: InputConnection?, action: String, selecting: Boolean = false) {
        if (connection == null) return
        val shift = if (selecting) KeyEvent.META_SHIFT_ON else 0
        val word = KeyEvent.META_CTRL_ON or shift
        when (action) {
            "all" -> connection.performContextMenuAction(android.R.id.selectAll)
            "cut" -> connection.performContextMenuAction(android.R.id.cut)
            "copy" -> connection.performContextMenuAction(android.R.id.copy)
            "paste" -> connection.performContextMenuAction(android.R.id.paste)
            "left" -> moveCursor(connection, KeyEvent.KEYCODE_DPAD_LEFT, shift)
            "right" -> moveCursor(connection, KeyEvent.KEYCODE_DPAD_RIGHT, shift)
            "up" -> moveCursor(connection, KeyEvent.KEYCODE_DPAD_UP, shift)
            "down" -> moveCursor(connection, KeyEvent.KEYCODE_DPAD_DOWN, shift)
            "word" -> moveCursor(connection, KeyEvent.KEYCODE_DPAD_LEFT, word)
            "wordRight" -> moveCursor(connection, KeyEvent.KEYCODE_DPAD_RIGHT, word)
            "backspace" -> moveCursor(connection, KeyEvent.KEYCODE_DEL)
        }
    }

    private fun moveCursor(connection: InputConnection, code: Int, modifiers: Int = 0) {
        val start = SystemClock.uptimeMillis()
        val shift = modifiers and KeyEvent.META_SHIFT_ON != 0
        if (shift) {
            connection.sendKeyEvent(KeyEvent(start, start, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0))
        }
        connection.sendKeyEvent(KeyEvent(start, start, KeyEvent.ACTION_DOWN, code, 0, modifiers))
        val end = SystemClock.uptimeMillis()
        connection.sendKeyEvent(KeyEvent(start, end, KeyEvent.ACTION_UP, code, 0, modifiers))
        if (shift) {
            connection.sendKeyEvent(KeyEvent(end, end, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0))
        }
    }
}
