package dev.bbkb.ime.core.textinput.connection

import android.text.InputType
import android.view.inputmethod.EditorInfo
import dev.bbkb.ime.core.textinput.InputLogic
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * The address bar is a URL field and a search box. Words may show there. The typed address is not
 * corrected, and the field stays out of learning.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class EditorCapabilitiesUriSuggestionsTest {

    private fun caps(inputType: Int, uriSuggestions: Boolean): EditorCapabilities =
        EditorCapabilities(
            EditorInfo().apply {
                this.inputType = inputType
                packageName = "com.example.browser"
            },
            false,
            "dev.bbkb.ime",
            Locale.US,
            false,
            true,
            false,
            uriSuggestions,
        )

    private val uri = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI

    @Test
    fun anAddressBarShowsWordsAndDoesNotCorrect() {
        val field = caps(uri, uriSuggestions = true)

        assertTrue(field.uriQuery)
        assertTrue(field.shouldShowSuggestions)
        assertTrue(field.noAutoCorrect)
        assertFalse(InputLogic.isLearningEnabledForInputType(uri))
    }

    @Test
    fun anAddressBarThatAsksToHideSuggestionsStillShowsWords() {
        val field = caps(uri or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, uriSuggestions = true)

        assertTrue(field.shouldShowSuggestions)
    }

    @Test
    fun theSettingOffLeavesTheAddressBarWithoutWords() {
        val field = caps(uri, uriSuggestions = false)

        assertFalse(field.uriQuery)
        assertFalse(field.shouldShowSuggestions)
    }

    @Test
    fun aPasswordFieldStaysWithoutWords() {
        val field = caps(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, uriSuggestions = true)

        assertFalse(field.shouldShowSuggestions)
        assertFalse(field.uriQuery)
    }
}
