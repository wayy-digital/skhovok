package ua.skhovok.wallet.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.dynamiccolor.ColorSpec
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.Palette
import ua.skhovok.wallet.data.ThemeMode

/** One variable font for everything. Width and weight carry the hierarchy: wide and heavy for money, plain for text. */
private fun flex(weight: Int, width: Float, optical: Float) = FontFamily(
    Font(R.font.roboto_flex, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width), FontVariation.Setting("opsz", optical)))
)
private fun style(weight: Int, width: Float, size: Int, line: Int, spacing: Double = 0.0) =
    TextStyle(fontFamily = flex(weight, width, size.toFloat().coerceIn(14f, 60f)), fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.sp)

internal val flexType = Typography(
    displayLarge = style(800, 124f, 54, 58, -1.0), displayMedium = style(800, 122f, 43, 48, -0.7), displaySmall = style(800, 120f, 35, 40, -0.4),
    headlineLarge = style(760, 118f, 31, 36, -0.3), headlineMedium = style(740, 116f, 27, 32, -0.2), headlineSmall = style(720, 114f, 23, 28),
    titleLarge = style(680, 110f, 21, 27), titleMedium = style(600, 104f, 16, 22, 0.05), titleSmall = style(600, 102f, 14, 20, 0.05),
    bodyLarge = style(420, 100f, 16, 23, 0.1), bodyMedium = style(420, 100f, 14, 20, 0.1), bodySmall = style(430, 100f, 12, 16, 0.15),
    labelLarge = style(620, 104f, 14, 20, 0.05), labelMedium = style(600, 102f, 12, 16, 0.2), labelSmall = style(600, 102f, 11, 15, 0.25),
)

private class Seeds(val primary: Long, val secondary: Long, val tertiary: Long, val neutral: Long)
private fun seeds(p: Palette) = when (p) {
    Palette.OAK, Palette.SYSTEM -> Seeds(0xFF567A00, 0xFF9A5B1E, 0xFF00796B, 0xFF767A73)
    Palette.PLUM -> Seeds(0xFF8A3FA0, 0xFFB83A6E, 0xFF3F6FB0, 0xFF7C757E)
    Palette.SEA -> Seeds(0xFF00708A, 0xFF3F7D58, 0xFF7A5FB0, 0xFF70787B)
    Palette.ROWAN -> Seeds(0xFFC23B22, 0xFFB07700, 0xFF5E7D1A, 0xFF80746F)
    Palette.INK -> Seeds(0xFF4A5160, 0xFF6B6F7A, 0xFF8A6A3C, 0xFF76777A)
}
fun swatch(p: Palette): Color = Color(seeds(p).primary)

fun scheme(p: Palette, dark: Boolean): ColorScheme = seeds(p).let {
    dynamicColorScheme(
        seedColor = Color(it.primary), primary = Color(it.primary), secondary = Color(it.secondary), tertiary = Color(it.tertiary), neutral = Color(it.neutral), neutralVariant = Color(it.neutral),
        isDark = dark, style = if (p == Palette.INK) PaletteStyle.Neutral else PaletteStyle.Vibrant, specVersion = ColorSpec.SpecVersion.SPEC_2025,
    )
}

@Composable
fun isDark(mode: ThemeMode) = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }

@Composable
fun SkhovokTheme(palette: Palette, mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = isDark(mode); val ctx = LocalContext.current
    val colors = if (palette == Palette.SYSTEM && Build.VERSION.SDK_INT >= 31) (if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)) else remember(palette, dark) { scheme(palette, dark) }
    MaterialExpressiveTheme(colorScheme = colors, typography = flexType, motionScheme = MotionScheme.standard(), content = content)
}

/** Colours that stay the same in every palette: they tell the parts of the settings apart. Each comes with an ink that reads well on it. */
enum class Tint(val paper: Color, val ink: Color) { VIOLET(Color(0xFFBFA2F9), Color(0xFF2C1157)), MINT(Color(0xFF8FE3D0), Color(0xFF00382E)), AMBER(Color(0xFFFFC48A), Color(0xFF4A2500)) }
/** The brightest paper of the palette, for the one card that leads the page. */
val ColorScheme.lead: Color get() = if (surface.luminanceIsLow()) primary else primaryContainer
val ColorScheme.onLead: Color get() = if (surface.luminanceIsLow()) onPrimary else onPrimaryContainer

/** Rising and falling prices. Green and red keep their usual meaning here, and an arrow or sign always goes with them. */
val ColorScheme.up: Color get() = if (surface.luminanceIsLow()) Color(0xFF8FD98A) else Color(0xFF1F6B2A)
val ColorScheme.down: Color get() = if (surface.luminanceIsLow()) Color(0xFFFFB3A8) else Color(0xFFA8321F)
private fun Color.luminanceIsLow() = red * 0.3f + green * 0.59f + blue * 0.11f < 0.5f
