package app.stow.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

private fun style(
    size: TextUnit,
    lineHeight: TextUnit,
    weight: FontWeight = FontWeight.Normal,
) = TextStyle(fontSize = size, lineHeight = lineHeight, fontWeight = weight)

/**
 * Stow's type scale (AC-43): every size is in `sp`, so text follows the
 * phone's font size setting. Body text is a step larger than Material's
 * default, for calm reading.
 */
private val stowTypography =
    Typography(
        displayLarge = style(52.sp, 60.sp),
        displayMedium = style(44.sp, 52.sp),
        displaySmall = style(36.sp, 44.sp),
        headlineLarge = style(32.sp, 40.sp),
        headlineMedium = style(28.sp, 36.sp),
        headlineSmall = style(24.sp, 32.sp),
        titleLarge = style(22.sp, 28.sp, FontWeight.Medium),
        titleMedium = style(18.sp, 26.sp, FontWeight.Medium),
        titleSmall = style(16.sp, 22.sp, FontWeight.Medium),
        bodyLarge = style(18.sp, 26.sp),
        bodyMedium = style(16.sp, 24.sp),
        bodySmall = style(14.sp, 20.sp),
        labelLarge = style(16.sp, 22.sp, FontWeight.Medium),
        labelMedium = style(14.sp, 20.sp, FontWeight.Medium),
        labelSmall = style(12.sp, 16.sp, FontWeight.Medium),
    )

/** Calm, muted colours. The error colour is a soft brown rather than red: no red marks (AC-42). */
private object Palette {
    const val WHITE = 0xFFFFFFFF
    const val TEAL = 0xFF3F6B66
    const val TEAL_LIGHT = 0xFFA9CFC9
    const val TEAL_PALE = 0xFFC6E6E0
    const val TEAL_DEEP = 0xFF27504B
    const val TEAL_DARK = 0xFF0F2A27
    const val TEAL_NIGHT = 0xFF103531
    const val SLATE = 0xFF5E6B7A
    const val SLATE_LIGHT = 0xFFBAC7D6
    const val SLATE_PALE = 0xFFDDE5EE
    const val SLATE_DEEP = 0xFF3A4654
    const val SLATE_DARK = 0xFF1A2531
    const val PAPER = 0xFFF8F7F4
    const val NIGHT = 0xFF161817
    const val BROWN = 0xFF8A5A2B
    const val SAND = 0xFFE0B98F
    const val BROWN_DARK = 0xFF3D2608
    const val BROWN_DEEP = 0xFF5E3F1C
    const val SAND_PALE = 0xFFF5E1C8
}

private val lightColours =
    lightColorScheme(
        primary = Color(Palette.TEAL),
        onPrimary = Color(Palette.WHITE),
        primaryContainer = Color(Palette.TEAL_PALE),
        onPrimaryContainer = Color(Palette.TEAL_DARK),
        secondary = Color(Palette.SLATE),
        secondaryContainer = Color(Palette.SLATE_PALE),
        onSecondaryContainer = Color(Palette.SLATE_DARK),
        background = Color(Palette.PAPER),
        surface = Color(Palette.PAPER),
        error = Color(Palette.BROWN),
        onError = Color(Palette.WHITE),
        errorContainer = Color(Palette.SAND_PALE),
        onErrorContainer = Color(Palette.BROWN_DARK),
    )

private val darkColours =
    darkColorScheme(
        primary = Color(Palette.TEAL_LIGHT),
        onPrimary = Color(Palette.TEAL_NIGHT),
        primaryContainer = Color(Palette.TEAL_DEEP),
        onPrimaryContainer = Color(Palette.TEAL_PALE),
        secondary = Color(Palette.SLATE_LIGHT),
        secondaryContainer = Color(Palette.SLATE_DEEP),
        onSecondaryContainer = Color(Palette.SLATE_PALE),
        background = Color(Palette.NIGHT),
        surface = Color(Palette.NIGHT),
        error = Color(Palette.SAND),
        onError = Color(Palette.BROWN_DARK),
        errorContainer = Color(Palette.BROWN_DEEP),
        onErrorContainer = Color(Palette.SAND_PALE),
    )

/** Stow's Material 3 theme: calm colours and a type scale in `sp` (AC-43). */
@Composable
fun StowTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColours else lightColours,
        typography = stowTypography,
        content = content,
    )
}
