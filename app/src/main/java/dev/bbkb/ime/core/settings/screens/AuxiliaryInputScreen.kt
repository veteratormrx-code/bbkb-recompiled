package dev.bbkb.ime.core.settings.screens

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.bbkb.ime.R
import dev.bbkb.ime.core.settings.search.settingsSearchAnchor
import dev.bbkb.ime.core.settings.ui.Category
import dev.bbkb.ime.core.settings.ui.Choice
import dev.bbkb.ime.core.settings.ui.ChoiceOption
import dev.bbkb.ime.core.settings.ui.Nav
import dev.bbkb.ime.core.settings.ui.PrefStore
import dev.bbkb.ime.core.settings.ui.RowSummary
import dev.bbkb.ime.core.settings.ui.SettingsScreenHost
import dev.bbkb.ime.core.settings.ui.Toggle
import dev.bbkb.ime.core.settings.ui.boolPref
import dev.bbkb.ime.core.settings.ui.drawableIcon
import dev.bbkb.ime.core.settings.ui.stringPref
import dev.bbkb.ime.keyboard.inputboard.clipboard.ClipboardHistoryManager
import dev.bbkb.ime.keyboard.inputboard.clipboard.ClipboardPrefs
import dev.bbkb.ime.keyboard.auxbar.CompactToolbar

/**
 * Input > Auxiliary input: the input menu, clipboard and shake actions. The clipboard keys are
 * [ClipboardPrefs]'s, written as literals because the search index anchors on them.
 */
@Composable
fun AuxiliaryInputScreen(
    onNavigateToToolbar: () -> Unit,
    onNavigateToClipboard: () -> Unit,
    onNavigateToGestures: () -> Unit,
    onNavigateBack: () -> Unit,
) {
    SettingsScreenHost(R.string.settings_auxiliary_input_title, onNavigateBack, listOf(
        Nav(
            title = R.string.settings_root_tools_title,
            summary = R.string.settings_root_tools_summary,
            icon = drawableIcon(R.drawable.ic_settings_uim),
            onClick = { onNavigateToToolbar() },
        ),
        Nav(
            title = R.string.settings_uim_toggle_clipboard,
            summary = R.string.settings_root_clipboard_summary,
            icon = drawableIcon(R.drawable.ic_settings_clipboard_history),
            onClick = { onNavigateToClipboard() },
        ),
        Nav(
            title = R.string.settings_shake_title,
            summary = R.string.settings_gestures_shake_summary,
            icon = drawableIcon(R.drawable.ic_settings_shake_horizontal),
            onClick = { onNavigateToGestures() },
        ),
    ))
}

@Composable
fun ToolbarSettingsScreen(
    onNavigateToCustomizeMenu: () -> Unit,
    onNavigateBack: () -> Unit,
) {
    SettingsScreenHost(R.string.settings_root_tools_title, onNavigateBack, listOf(
        Category(R.string.settings_toolbar_title),
        Choice(
            store = stringPref("pref_toolbar_mode", "collapsed"),
            title = R.string.settings_toolbar_mode_title,
            options = ::toolbarModes,
            fallbackIndex = 0,
            icon = drawableIcon(R.drawable.ic_settings_uim),
            modifier = Modifier.settingsSearchAnchor("pref_toolbar_mode"),
        ),
        Choice(
            store = PrefStore(
                CompactToolbar.PREF_SUGGESTIONS,
                { prefs, _ -> CompactToolbar.suggestionPlace(prefs) },
                CompactToolbar::writeSuggestionPlace,
            ),
            title = R.string.settings_suggestion_place_title,
            options = ::suggestionPlaces,
            fallbackIndex = 0,
            icon = drawableIcon(R.drawable.ic_settings_prediction),
            modifier = Modifier.settingsSearchAnchor("pref_suggestion_place"),
        ),
        Category(R.string.settings_category_input_menu),
        Toggle(
            store = boolPref("pref_uim_enabled", true),
            title = R.string.settings_uim_enable_title,
            icon = drawableIcon(R.drawable.ic_settings_uim),
            summary = RowSummary.OnOff(
                R.string.settings_uim_enable_summary_on,
                R.string.settings_uim_enable_summary_off,
            ),
            modifier = Modifier.settingsSearchAnchor("pref_uim_enabled"),
        ),
        Nav(
            title = R.string.settings_customize_menu_title,
            icon = drawableIcon(R.drawable.ic_settings_uim_customize),
            summary = R.string.settings_customize_menu_summary,
            onClick = { onNavigateToCustomizeMenu() },
        ),
    ))
}

@Composable
fun ClipboardSettingsScreen(onNavigateBack: () -> Unit) {
    SettingsScreenHost(R.string.settings_uim_toggle_clipboard, onNavigateBack, listOf(
        Toggle(
            store = boolPref("pref_clipboard_history_enabled", ClipboardPrefs.DEFAULT_HISTORY_ENABLED),
            title = R.string.clipboard_history_title,
            icon = drawableIcon(R.drawable.ic_settings_clipboard_history),
            summary = RowSummary.Res(R.string.clipboard_history_summary),
            modifier = Modifier.settingsSearchAnchor("pref_clipboard_history_enabled"),
            onWrite = { context, enabled ->
                if (enabled) ClipboardHistoryManager.skipClipboardRecoveryBeforeNow(context)
                else ClipboardHistoryManager.clearHistory(context)
            },
        ),
        Choice(
            store = stringPref("pref_clipboard_retention", ClipboardPrefs.DEFAULT_RETENTION),
            title = R.string.clipboard_retention_title,
            icon = drawableIcon(R.drawable.ic_settings_clip_retention),
            options = ::retentionOptions,
            fallbackIndex = 0,
            enabled = { it.bool("pref_clipboard_history_enabled") },
            modifier = Modifier.settingsSearchAnchor("pref_clipboard_retention"),
        ),
        Toggle(
            store = boolPref("pref_clipboard_link_previews", ClipboardPrefs.DEFAULT_LINK_PREVIEWS),
            title = R.string.clipboard_link_previews_title,
            icon = drawableIcon(R.drawable.ic_settings_link_previews),
            summary = RowSummary.Res(R.string.clipboard_link_previews_summary),
            enabled = { it.bool("pref_clipboard_history_enabled") },
            modifier = Modifier.settingsSearchAnchor("pref_clipboard_link_previews"),
        ),
    ))
}

/** One shake's action. All four rows offer the same list and fall back to its first entry. */
internal fun shakeAction(key: String, titleRes: Int, @DrawableRes iconRes: Int, anchor: Modifier) = Choice(
    store = stringPref(key, "0"),
    title = titleRes,
    icon = drawableIcon(iconRes),
    options = ::shakeActionOptions,
    modifier = anchor,
)

/** R.array.prefs_shake_action_options / _values, kept parallel there. */
private fun shakeActionOptions(context: Context): List<ChoiceOption> {
    val labels = context.resources.getStringArray(R.array.prefs_shake_action_options)
    val values = context.resources.getStringArray(R.array.prefs_shake_action_values)
    return values.mapIndexed { index, value ->
        ChoiceOption(value, labels.getOrElse(index) { value })
    }
}

private fun toolbarModes(context: Context): List<ChoiceOption> = listOf(
    ChoiceOption("collapsed", context.getString(R.string.settings_toolbar_mode_collapsed)),
    ChoiceOption("pinned", context.getString(R.string.settings_toolbar_mode_pinned)),
    ChoiceOption("hidden", context.getString(R.string.settings_toolbar_mode_hidden)),
)

private fun suggestionPlaces(context: Context): List<ChoiceOption> = listOf(
    ChoiceOption(CompactToolbar.SUGGEST_CLASSIC, context.getString(R.string.settings_suggestion_place_classic)),
    ChoiceOption(CompactToolbar.SUGGEST_STRIP, context.getString(R.string.settings_suggestion_place_strip)),
    ChoiceOption(CompactToolbar.SUGGEST_BOTH, context.getString(R.string.settings_suggestion_place_both)),
    ChoiceOption(CompactToolbar.SUGGEST_NONE, context.getString(R.string.settings_suggestion_place_none)),
)

private fun retentionOptions(context: Context): List<ChoiceOption> = listOf(
    ChoiceOption(ClipboardPrefs.RETENTION_1H, context.getString(R.string.clipboard_retention_1h)),
    ChoiceOption(ClipboardPrefs.RETENTION_24H, context.getString(R.string.clipboard_retention_24h)),
    ChoiceOption(ClipboardPrefs.RETENTION_7D, context.getString(R.string.clipboard_retention_7d)),
    ChoiceOption(ClipboardPrefs.RETENTION_NEVER, context.getString(R.string.clipboard_retention_never)),
)
