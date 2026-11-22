package com.adone.app.core.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.adone.app.core.di.AppContainer
import com.adone.app.core.util.Money

/** One complete set of colours: a mode (dark or light) combined with an accent. Immutable. */
data class Palette(
    val light: Boolean,
    val background: Color, val surface1: Color, val surface2: Color, val outline: Color, val hairline: Color,
    val accent: Color, val accentDim: Color, val accentSoft: Color,
    val text: Color, val textDim: Color, val good: Color, val warn: Color, val bad: Color, val errorContainer: Color,
)

/** An accent colour the user can pick. Each has a shade tuned for black and one tuned for white (4.5:1 or better on both). */
enum class Accent(val key: String, val label: String, val dark: Long, val darkDim: Long, val darkSoft: Long, val light: Long, val lightDim: Long, val lightSoft: Long) {
    BLUE("blue", "Electric Blue", 0xFF1E90FF, 0xFF0B3A6B, 0xFF8CC8FF, 0xFF0B5FC4, 0xFFD6E8FF, 0xFF0A4FA3),
    VIOLET("violet", "Violet", 0xFFA78BFA, 0xFF3B2A78, 0xFFD4C6FF, 0xFF6D3FD6, 0xFFE9E0FF, 0xFF5530B0),
    EMERALD("emerald", "Emerald", 0xFF34D399, 0xFF0C4A36, 0xFFA7F3D0, 0xFF0B7A55, 0xFFD3F5E6, 0xFF075E41),
    CYAN("cyan", "Cyan", 0xFF22D3EE, 0xFF0A4A55, 0xFFA5F0FA, 0xFF0B7285, 0xFFD2F3F8, 0xFF085866),
    AMBER("amber", "Amber", 0xFFFFB340, 0xFF5A3A00, 0xFFFFD899, 0xFF8A5A00, 0xFFFFEBC7, 0xFF6E4700),
    ORANGE("orange", "Orange", 0xFFFF8A3D, 0xFF5C2B08, 0xFFFFC7A0, 0xFFB84A00, 0xFFFFE2CF, 0xFF913A00),
    ROSE("rose", "Rose", 0xFFFF6B9D, 0xFF6B1836, 0xFFFFC2D6, 0xFFC2185B, 0xFFFFDCE8, 0xFF9A1047);

    companion object { fun of(key: String?): Accent = entries.firstOrNull { it.key == key } ?: BLUE }
}

object ThemeMode {
    const val SYSTEM = "system"; const val DARK = "dark"; const val LIGHT = "light"
    val all = listOf(SYSTEM to "Follow phone", DARK to "Dark", LIGHT to "Light")
    fun isLight(mode: String, systemDark: Boolean): Boolean = when (mode) { LIGHT -> true; DARK -> false; else -> !systemDark }
}

object Palettes {
    private val cache = HashMap<String, Palette>()

    /** The same instance is returned for the same choice, so setting it again never causes a redraw. */
    @Synchronized fun of(light: Boolean, accent: Accent): Palette = cache.getOrPut("${accent.key}/$light") {
        if (light) Palette(
            light = true,
            background = Color(0xFFF6F7FB), surface1 = Color(0xFFFFFFFF), surface2 = Color(0xFFE9EDF4),
            outline = Color(0xFF6B7482), hairline = Color(0xFFD3D9E3),
            accent = Color(accent.light), accentDim = Color(accent.lightDim), accentSoft = Color(accent.lightSoft),
            text = Color(0xFF10131A), textDim = Color(0xFF4A5261),
            good = Color(0xFF137A2B), warn = Color(0xFF8A5A00), bad = Color(0xFFC62828), errorContainer = Color(0xFFFFDAD6),
        ) else Palette(
            light = false,
            background = Color(0xFF000000), surface1 = Color(0xFF0B0D11), surface2 = Color(0xFF14171D),
            outline = Color(0xFF6B7482), hairline = Color(0xFF2A303B),
            accent = Color(accent.dark), accentDim = Color(accent.darkDim), accentSoft = Color(accent.darkSoft),
            text = Color(0xFFF2F4F8), textDim = Color(0xFFA3ACBA),
            good = Color(0xFF32D74B), warn = Color(0xFFFFB340), bad = Color(0xFFFF6961), errorContainer = Color(0xFF3A1210),
        )
    }
}

/**
 * The colours every screen draws with. The names date from the original single look (pure AMOLED black with
 * Electric Blue), which is still the default; they now resolve through the palette the user chose:
 * [Black] is the page background (and the colour of text drawn on the accent), [Blue] is the accent.
 * Reads are observed by Compose, so changing the theme redraws everything without restarting.
 */
object AdColors {
    var palette: Palette by mutableStateOf(Palettes.of(false, Accent.BLUE))

    val isLight: Boolean get() = palette.light
    val Black: Color get() = palette.background
    val Surface1: Color get() = palette.surface1      // cards
    val Surface2: Color get() = palette.surface2      // raised / inputs
    val Outline: Color get() = palette.outline        // field borders and tracks
    val Hairline: Color get() = palette.hairline      // decorative card edge only
    val Blue: Color get() = palette.accent
    val BlueDim: Color get() = palette.accentDim
    val BlueSoft: Color get() = palette.accentSoft
    val Text: Color get() = palette.text
    val TextDim: Color get() = palette.textDim
    val Good: Color get() = palette.good
    val Warn: Color get() = palette.warn
    val Bad: Color get() = palette.bad
}

private fun schemeOf(p: Palette): ColorScheme {
    val base = if (p.light) lightColorScheme() else darkColorScheme()
    return base.copy(
        primary = p.accent, onPrimary = p.background, primaryContainer = p.accentDim, onPrimaryContainer = p.accentSoft,
        secondary = p.accentSoft, onSecondary = p.background, secondaryContainer = p.surface2, onSecondaryContainer = p.text,
        tertiary = p.good, onTertiary = p.background,
        background = p.background, onBackground = p.text, surface = p.background, onSurface = p.text,
        surfaceVariant = p.surface2, onSurfaceVariant = p.textDim,
        surfaceContainerLowest = p.background, surfaceContainerLow = p.surface1, surfaceContainer = p.surface1,
        surfaceContainerHigh = p.surface2, surfaceContainerHighest = p.surface2, surfaceTint = Color.Transparent,
        outline = p.outline, outlineVariant = p.outline,
        error = p.bad, onError = p.background, errorContainer = p.errorContainer, onErrorContainer = p.bad,
        scrim = Color(0xCC000000),
    )
}

private val AdShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }
val LocalCurrencySymbol = staticCompositionLocalOf { "₹" }

@Composable
fun AdOneTheme(container: AppContainer, currencySymbol: String, themeMode: String = ThemeMode.DARK, accentKey: String = "blue", content: @Composable () -> Unit) {
    val light = ThemeMode.isLight(themeMode, isSystemInDarkTheme())
    val palette = Palettes.of(light, Accent.of(accentKey))
    // Set before the content below is composed, so the first frame already has the chosen colours.
    if (AdColors.palette !== palette) AdColors.palette = palette
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            // Status and navigation bar icons must contrast with the page: dark icons on the light theme.
            (view.context as? android.app.Activity)?.window?.let { w ->
                val bars = androidx.core.view.WindowCompat.getInsetsController(w, view)
                bars.isAppearanceLightStatusBars = light
                bars.isAppearanceLightNavigationBars = light
                w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(palette.background.toArgb()))
            }
        }
    }
    CompositionLocalProvider(
        LocalAppContainer provides container,
        LocalCurrencySymbol provides currencySymbol,
    ) {
        MaterialTheme(colorScheme = remember(palette) { schemeOf(palette) }, shapes = AdShapes, content = content)
    }
}

/** Formats minor units with the user's currency symbol. */
@Composable
fun money(minor: Long): String = Money.format(minor, LocalCurrencySymbol.current)
