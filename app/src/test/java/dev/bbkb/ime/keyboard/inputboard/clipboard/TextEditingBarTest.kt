package dev.bbkb.ime.keyboard.inputboard.clipboard

import android.content.Context
import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import android.widget.Button
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import dev.bbkb.ime.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TextEditingBarTest {
    @Test
    fun theOptionalBarStillContainsTheEditingActionsInOrder() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bar = TextEditingBar.create(context, context)
        val actions = bar.getChildAt(0) as LinearLayout
        val expected = listOf(
            R.string.text_edit_select_all, R.string.text_edit_cut, R.string.text_edit_copy,
            R.string.text_edit_paste, R.string.text_edit_left, R.string.text_edit_right,
            R.string.text_edit_word_back,
        )
        assertEquals(expected.map(context::getString), (0 until actions.childCount).map {
            (actions.getChildAt(it) as Button).text.toString()
        })
    }

    @Test
    fun previousWordMovesTheCursorWithoutDeletingText() {
        val connection = mock(InputConnection::class.java)
        val events = ArgumentCaptor.forClass(KeyEvent::class.java)
        TextEditingBar.perform(connection, "word")

        verify(connection, times(2)).sendKeyEvent(events.capture())
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), events.allValues.map { it.action })
        assertTrue(events.allValues.all { it.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && it.isCtrlPressed })
        verifyNoMoreInteractions(connection)
    }
}
