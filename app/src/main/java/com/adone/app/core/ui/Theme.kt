package com.adone.app.core.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.adone.app.core.di.AppContainer
import com.adone.app.core.util.Money

/** Pure AMOLED black with Electric Blue. Dark only, by design. */
object AdColors {
    val Black = Color(0xFF000000)
    val Surface1 = Color(0xFF0B0D11)      // cards
    val Surface2 = Color(0xFF14171D)      // raised / inputs
    val Outline = Color(0xFF6B7482)       // 4.2:1 on black: field borders and tracks stay visible
    val Hairline = Color(0xFF2A303B)      // decorative card edge only (not an interactive boundary)
    val Blue = Color(0xFF1E90FF)          // Electric Blue, 6.6:1 on black
    val BlueDim = Color(0xFF0B3A6B)
    val BlueSoft = Color(0xFF8CC8FF)
    val Text = Color(0xFFF2F4F8)
    val TextDim = Color(0xFFA3ACBA)       // 8.9:1 on black
    val Good = Color(0xFF32D74B)
    val Warn = Color(0xFFFFB340)
    val Bad = Color(0xFFFF6961)
}

private val Scheme = darkColorScheme(
    primary = AdColors.Blue,
    onPrimary = AdColors.Black,
    primaryContainer = AdColors.BlueDim,
    onPrimaryContainer = AdColors.BlueSoft,
    secondary = AdColors.BlueSoft,
    onSecondary = AdColors.Black,
    secondaryContainer = AdColors.Surface2,
    onSecondaryContainer = AdColors.Text,
    tertiary = AdColors.Good,
    onTertiary = AdColors.Black,
    background = AdColors.Black,
    onBackground = AdColors.Text,
    surface = AdColors.Black,
    onSurface = AdColors.Text,
    surfaceVariant = AdColors.Surface2,
    onSurfaceVariant = AdColors.TextDim,
    surfaceContainerLowest = AdColors.Black,
    surfaceContainerLow = AdColors.Surface1,
    surfaceContainer = AdColors.Surface1,
    surfaceContainerHigh = AdColors.Surface2,
    surfaceContainerHighest = AdColors.Surface2,
    surfaceTint = Color.Transparent,
    outline = AdColors.Outline,
    outlineVariant = AdColors.Outline,
    error = AdColors.Bad,
    onError = AdColors.Black,
    errorContainer = Color(0xFF3A1210),
    onErrorContainer = AdColors.Bad,
    scrim = Color(0xCC000000),
)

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
fun AdOneTheme(container: AppContainer, currencySymbol: String, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalAppContainer provides container,
        LocalCurrencySymbol provides currencySymbol,
    ) {
        MaterialTheme(colorScheme = Scheme, shapes = AdShapes, content = content)
    }
}

/** Formats minor units with the user's currency symbol. */
@Composable
fun money(minor: Long): String = Money.format(minor, LocalCurrencySymbol.current)
