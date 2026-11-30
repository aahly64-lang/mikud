package com.avi.mikud.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.avi.mikud.R

/*
 * Mikud design kit (2026-11): calm, premium, minimal.
 * One leading colour (jade), one alert colour (coral, only for blocked / warnings), neutral graphite greys.
 * Titles and big numbers: Rubik. Everything else: Heebo. Both bundled (OFL, see assets/licenses).
 */

private val LightColors = lightColorScheme(
    primary = Color(0xFF0B7A5A), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9F0E6), onPrimaryContainer = Color(0xFF04291D),
    inversePrimary = Color(0xFF3DD69F),
    secondary = Color(0xFF3F4A45), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3E8E5), onSecondaryContainer = Color(0xFF101412),
    tertiary = Color(0xFFD9482B), onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFDE6DF), onTertiaryContainer = Color(0xFF8A2A14),
    error = Color(0xFFD9482B), onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFDE6DF), onErrorContainer = Color(0xFF8A2A14),
    background = Color(0xFFFFFFFF), onBackground = Color(0xFF101412),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF101412),
    surfaceVariant = Color(0xFFECEEEB), onSurfaceVariant = Color(0xFF5C645F),
    surfaceTint = Color(0xFF0B7A5A),
    inverseSurface = Color(0xFF101412), inverseOnSurface = Color(0xFFF4F5F3),
    outline = Color(0xFFC6CCC8), outlineVariant = Color(0xFFDADFDB),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF), surfaceDim = Color(0xFFE3E6E3),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF8F9F7),
    surfaceContainer = Color(0xFFF4F5F3), surfaceContainerHigh = Color(0xFFECEEEB),
    surfaceContainerHighest = Color(0xFFE4E7E4),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF3DD69F), onPrimary = Color(0xFF00281B),
    primaryContainer = Color(0xFF10392B), onPrimaryContainer = Color(0xFFBDF3DC),
    inversePrimary = Color(0xFF0B7A5A),
    secondary = Color(0xFFB9C3BE), onSecondary = Color(0xFF1B211E),
    secondaryContainer = Color(0xFF242B28), onSecondaryContainer = Color(0xFFE3E8E5),
    tertiary = Color(0xFFFF7A5C), onTertiary = Color(0xFF2A0D05),
    tertiaryContainer = Color(0xFF3A1C14), onTertiaryContainer = Color(0xFFFFB9A6),
    error = Color(0xFFFF7A5C), onError = Color(0xFF2A0D05),
    errorContainer = Color(0xFF3A1C14), onErrorContainer = Color(0xFFFFB9A6),
    background = Color(0xFF0A0D0C), onBackground = Color(0xFFEDF1EE),
    surface = Color(0xFF0A0D0C), onSurface = Color(0xFFEDF1EE),
    surfaceVariant = Color(0xFF1E2421), onSurfaceVariant = Color(0xFF9AA49E),
    surfaceTint = Color(0xFF3DD69F),
    inverseSurface = Color(0xFFEDF1EE), inverseOnSurface = Color(0xFF101412),
    outline = Color(0xFF3A4440), outlineVariant = Color(0xFF2C3430),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF242B28), surfaceDim = Color(0xFF0A0D0C),
    surfaceContainerLowest = Color(0xFF060807), surfaceContainerLow = Color(0xFF101412),
    surfaceContainer = Color(0xFF151A18), surfaceContainerHigh = Color(0xFF1E2421),
    surfaceContainerHighest = Color(0xFF262E2A),
)

val Rubik = FontFamily(
    Font(R.font.rubik_medium, FontWeight.Medium),
    Font(R.font.rubik_semibold, FontWeight.SemiBold),
)

val Heebo = FontFamily(
    Font(R.font.heebo_regular, FontWeight.Normal),
    Font(R.font.heebo_medium, FontWeight.Medium),
    Font(R.font.heebo_semibold, FontWeight.SemiBold),
)

private fun title(size: Int, line: Int, weight: FontWeight = FontWeight.SemiBold, tight: Boolean = true) = TextStyle(
    fontFamily = Rubik, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp,
    letterSpacing = if (tight) (-0.02).em else 0.em,
)

private fun text(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = Heebo, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp,
)

private val AppTypography = Typography(
    displayLarge = title(52, 56), displayMedium = title(44, 48), displaySmall = title(36, 40),
    headlineLarge = title(32, 38), headlineMedium = title(28, 34), headlineSmall = title(24, 30),
    titleLarge = title(20, 26), titleMedium = title(16, 22, FontWeight.Medium, tight = false), titleSmall = title(14, 20, FontWeight.Medium, tight = false),
    bodyLarge = text(16, 24), bodyMedium = text(15, 22), bodySmall = text(13, 18),
    labelLarge = title(15, 20, FontWeight.Medium, tight = false), labelMedium = text(12, 16, FontWeight.Medium), labelSmall = text(11, 16, FontWeight.Medium),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** theme: 0 = system, 1 = light, 2 = dark. dynamic = wallpaper colours (off by default; the kit's palette is the design). */
@Composable
fun MikudTheme(theme: Int = 0, dynamic: Boolean = false, content: @Composable () -> Unit) {
    val dark = when (theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    val ctx = LocalContext.current
    val colors = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes, content = content)
}

/** Colors offered for profiles: muted tones that read on both light and dark grounds. */
val ProfileColors: List<Long> = listOf(
    0xFF2F8F6B, 0xFF5867C9, 0xFFC9733C, 0xFFB0527A, 0xFF3D86B8, 0xFF8A6BC4, 0xFFB39233, 0xFF6B7480,
)
