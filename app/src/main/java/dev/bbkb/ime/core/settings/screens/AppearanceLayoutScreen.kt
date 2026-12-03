package dev.bbkb.ime.core.settings.screens

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import dev.bbkb.ime.core.settings.ui.GridPreference
import dev.bbkb.ime.core.settings.ui.Custom
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.bbkb.ime.core.settings.PrefsManager
import dev.bbkb.ime.core.settings.search.settingsSearchAnchor
import dev.bbkb.ime.core.settings.ui.Choice
import dev.bbkb.ime.core.settings.ui.Category
import dev.bbkb.ime.core.settings.ui.ChoiceOption
import dev.bbkb.ime.core.settings.ui.Nav
import dev.bbkb.ime.core.settings.ui.RowSummary
import dev.bbkb.ime.core.settings.ui.SettingsScreenHost
import dev.bbkb.ime.core.settings.ui.Toggle
import dev.bbkb.ime.core.settings.ui.drawableIcon
import dev.bbkb.ime.core.settings.ui.boolPref
import dev.bbkb.ime.core.settings.ui.stringPref
import dev.bbkb.ime.R
import dev.bbkb.ime.core.ime.InputView

private const val THEME_STYLE = "pref_keyboard_theme_style"

@Composable
fun AppearanceLayoutScreen(
    onNavigateToSymbolCustomization: () -> Unit,
    onNavigateBack: () -> Unit
) {
    // Migrate here too: settings can open before the IME has run. Must run before the host seeds
    // its state map so the rows read post-migration values.
    val context = LocalContext.current
    remember { PrefsManager.migrateThemePrefs(PrefsManager.getPrefs(context)) }

    SettingsScreenHost(R.string.settings_appearance_layout_title, onNavigateBack, listOf(
        // Classic and BB10 are fixed looks; Modern and Material expose the color controls below.
        Choice(
            store = stringPref(THEME_STYLE, "modern"),
            title = R.string.settings_keyboard_theme_title,
            options = ::themeStyles,
            fallbackIndex = 1,
            icon = drawableIcon(R.drawable.ic_settings_m_palette),
            modifier = Modifier.settingsSearchAnchor("pref_keyboard_theme_style"),
        ),
        Choice(
            store = stringPref("pref_keyboard_theme_mode", "auto"),
            title = R.string.settings_color_scheme_title,
            options = ::colorSchemes,
            fallbackIndex = 2,
            icon = drawableIcon(R.drawable.ic_settings_m_brightness_medium),
            modifier = Modifier.settingsSearchAnchor("pref_keyboard_theme_mode"),
            // Greyed out, not hidden, for a theme with one fixed look.
            enabled = { it.hasColorScheme() },
        ),
        Toggle(
            store = boolPref("pref_keyboard_use_system_colors", false),
            title = R.string.settings_use_system_colors_title,
            summary = RowSummary.Res(R.string.settings_use_system_colors_summary),
            icon = drawableIcon(R.drawable.ic_settings_m_wallpaper),
            modifier = Modifier.settingsSearchAnchor("pref_keyboard_use_system_colors"),
            enabled = { it.hasColorScheme() },
            visible = { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S },
        ),
        Choice(
            store = stringPref(PrefsManager.Keys.SPACEBAR_LANGUAGE_DISPLAY, "normal"),
            title = R.string.settings_spacebar_language_display,
            options = { context -> listOf(
                ChoiceOption("normal", context.getString(R.string.settings_spacebar_language_normal)),
                ChoiceOption("dim", context.getString(R.string.settings_spacebar_language_dim)),
                ChoiceOption("hidden", context.getString(R.string.settings_spacebar_language_hidden)),
            ) },
            modifier = Modifier.settingsSearchAnchor("pref_spacebar_language_display"),
        ),
        Toggle(
            store = boolPref(PrefsManager.Keys.BLACK_NAV_BAR, false),
            title = R.string.settings_keyboard_black_nav_bar,
            modifier = Modifier.settingsSearchAnchor("pref_keyboard_black_nav_bar"),
        ),
        Choice(
            store = stringPref(InputView.ONE_HAND_PREF, "off"),
            title = R.string.one_hand_mode,
            options = { env ->
                listOf(
                    ChoiceOption("off", env.getString(R.string.one_hand_full)),
                    ChoiceOption("left", env.getString(R.string.one_hand_left)),
                    ChoiceOption("right", env.getString(R.string.one_hand_right)),
                )
            },
            fallbackIndex = 0,
            icon = drawableIcon(R.drawable.ic_settings_custom_symbols),
            modifier = Modifier.settingsSearchAnchor("pref_one_hand"),
        ),
        Category(R.string.settings_category_symbols),
        // The one grid picker in settings, so a hand-written block.
        Custom(inGroup = true) { CurrencyPicker() },
        Nav(
            title = R.string.settings_symbol_customization_title,
            summary = R.string.settings_symbol_customization_summary,
            icon = drawableIcon(R.drawable.ic_settings_custom_symbols),
            onClick = { onNavigateToSymbolCustomization() },
        ),
    ))
}

@Composable
private fun CurrencyPicker() {
    val context = LocalContext.current
    val prefs = remember { PrefsManager.getPrefs(context) }
    val currencySymbols = remember {
        context.resources.getStringArray(R.array.symbols_list_currency).toList()
    }
    // "" (the runtime default) leaves the layout's own currency key alone, so an unset key is not
    // "$" and highlights no cell.
    var currency by remember { mutableStateOf(prefs.getString("pref_currency_key", "") ?: "") }

    GridPreference(
        title = context.getString(R.string.settings_default_currency_title),
        summary = context.getString(R.string.settings_default_currency_summary),
        // The chosen symbol stands where the row's icon would be; the generic currency sign
        // while the layout's own key is left alone.
        leading = {
            Text(
                text = currency.ifEmpty { "¤" },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        entries = currencySymbols,
        value = currency,
        columns = 5,
        modifier = Modifier.settingsSearchAnchor("pref_currency_key"),
        onValueChange = { newValue ->
            currency = newValue
            prefs.edit().putString("pref_currency_key", newValue).apply()
        }
    )
}

/** Classic and BB10 are fixed looks, so they hide the colour controls. */
private fun dev.bbkb.ime.core.settings.ui.SettingsEnv.hasColorScheme(): Boolean {
    val style = str(THEME_STYLE)
    return style != "classic" && style != "bb10" && style != "oled" && style != "oled_seamless"
}

private fun themeStyles(context: Context) = listOf(
    ChoiceOption("classic", context.getString(R.string.settings_appearance_classic)),
    ChoiceOption("modern", context.getString(R.string.settings_appearance_modern)),
    ChoiceOption("material", context.getString(R.string.settings_appearance_material)),
    ChoiceOption("bb10", context.getString(R.string.settings_appearance_bb10)),
    ChoiceOption("oled", context.getString(R.string.settings_appearance_oled)),
    ChoiceOption("oled_seamless", context.getString(R.string.settings_appearance_oled_seamless)),
)

private fun colorSchemes(context: Context) = listOf(
    ChoiceOption("light", context.getString(R.string.settings_appearance_light)),
    ChoiceOption("dark", context.getString(R.string.settings_appearance_dark)),
    ChoiceOption("auto", context.getString(R.string.settings_appearance_auto)),
)

@Composable
fun SizeLayoutScreen(onNavigateBack: () -> Unit) {
    SettingsScreenHost(R.string.settings_root_size_title, onNavigateBack, listOf(
        Toggle(
            store = boolPref(dev.bbkb.ime.keyboard.NumberRow.PREF, true),
            title = R.string.settings_number_row_title,
            summary = RowSummary.Res(R.string.settings_number_row_summary),
            icon = drawableIcon(R.drawable.ic_settings_keyboard_height),
            modifier = Modifier.settingsSearchAnchor("pref_number_row"),
        ),
        Toggle(
            store = boolPref(PrefsManager.Keys.VKB_LONG_PRESS_SYMBOLS, false),
            title = R.string.settings_long_press_symbols_title,
            summary = RowSummary.Res(R.string.settings_long_press_symbols_summary),
            modifier = Modifier.settingsSearchAnchor(PrefsManager.Keys.VKB_LONG_PRESS_SYMBOLS),
        ),
        Choice(
            store = stringPref(dev.bbkb.ime.keyboard.NumberRow.HEIGHT_PREF, dev.bbkb.ime.keyboard.NumberRow.HEIGHT_REGULAR),
            title = R.string.settings_number_row_height_title,
            options = ::numberRowHeights,
            fallbackIndex = 1,
            icon = drawableIcon(R.drawable.ic_settings_keyboard_height),
            modifier = Modifier.settingsSearchAnchor("pref_number_row_height"),
            enabled = { it.bool(dev.bbkb.ime.keyboard.NumberRow.PREF) },
        ),
        Choice(
            store = stringPref("pref_keyboard_height_mode", "regular"),
            title = R.string.settings_keyboard_height_title,
            options = ::keyboardHeights,
            fallbackIndex = 1,
            icon = drawableIcon(R.drawable.ic_settings_keyboard_height),
            modifier = Modifier.settingsSearchAnchor("pref_keyboard_height_mode"),
        ),
    ))
}

private fun numberRowHeights(context: Context) = listOf(
    ChoiceOption(dev.bbkb.ime.keyboard.NumberRow.HEIGHT_COMPACT, context.getString(R.string.settings_number_row_height_compact)),
    ChoiceOption(dev.bbkb.ime.keyboard.NumberRow.HEIGHT_REGULAR, context.getString(R.string.settings_number_row_height_regular)),
    ChoiceOption(dev.bbkb.ime.keyboard.NumberRow.HEIGHT_TALL, context.getString(R.string.settings_number_row_height_tall)),
)

private fun keyboardHeights(context: Context) = listOf(
    ChoiceOption("expanded", context.getString(R.string.settings_keyboard_height_expanded)),
    ChoiceOption("regular", context.getString(R.string.settings_keyboard_height_regular)),
    ChoiceOption("compact", context.getString(R.string.settings_keyboard_height_compact)),
    ChoiceOption("extra_compact", context.getString(R.string.settings_keyboard_height_extra_compact)),
)
