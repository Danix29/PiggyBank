package io.github.danix29.piggybank.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import io.github.danix29.piggybank.ThemeMode

/** AMOLED: the background is pure black, and each block sits on a grey of its own so sections are told apart at a glance. */
private val amoled = darkColorScheme(
    primary = Color(0xFFFF9EB0), onPrimary = Color.Black,
    primaryContainer = Color(0xFF3A1820), onPrimaryContainer = Color(0xFFFFD9DF),
    secondary = Color(0xFFFFD9DF), onSecondary = Color.Black,
    secondaryContainer = Color(0xFF2A1519), onSecondaryContainer = Color(0xFFFFD9DF),
    background = Color.Black, onBackground = Color(0xFFF2F2F2),
    surface = Color.Black, onSurface = Color(0xFFF2F2F2), onSurfaceVariant = Color(0xFFBDBDBD),
    surfaceVariant = Color(0xFF141414), surfaceTint = Color.Black,
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color.Black, surfaceContainer = Color.Black,
    surfaceContainerHigh = Color(0xFF161616), surfaceContainerHighest = Color(0xFF242424),
    outline = Color(0xFF767676), outlineVariant = Color(0xFF3A3A3A), error = Color(0xFFFFB4AB),
)

private val sunny = lightColorScheme(
    primary = Color(0xFFA62B4A), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFD9DF), onPrimaryContainer = Color(0xFF3F0015),
    secondary = Color(0xFF7A2038), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFBE3E7), onSecondaryContainer = Color(0xFF3F0015),
    background = Color(0xFFF1EDEC), onBackground = Color(0xFF1B1B1B),
    surface = Color(0xFFF1EDEC), onSurface = Color(0xFF1B1B1B), onSurfaceVariant = Color(0xFF4A4747),
    surfaceVariant = Color(0xFFF0ECEB), surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF1EDEC),
    surfaceContainer = Color(0xFFF1EDEC), surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFEAE4E3),
    outline = Color(0xFF8A8685), outlineVariant = Color(0xFFD5CDCC), error = Color(0xFFB3261E),
)

/** Blue and coral stay apart for color-blind readers, unlike green and red. */
data class MoneyColors(val income: Color, val expense: Color, val warning: Color)

val LocalDark = staticCompositionLocalOf { true }

val LocalMoneyColors = staticCompositionLocalOf { MoneyColors(Color.Blue, Color.Red, Color.Yellow) }

@Composable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.SUN -> false
    ThemeMode.MOON -> true
    ThemeMode.AUTO -> isSystemInDarkTheme()
}

@Composable
fun PiggyTheme(dark: Boolean, content: @Composable () -> Unit) {
    val money = if (dark) MoneyColors(Color(0xFF3987E5), Color(0xFFE66767), Color(0xFFFFC46B))
    else MoneyColors(Color(0xFF2A78D6), Color(0xFFE34948), Color(0xFF8A5300))
    CompositionLocalProvider(LocalMoneyColors provides money, LocalDark provides dark) {
        MaterialTheme(colorScheme = if (dark) amoled else sunny, content = content)
    }
}
