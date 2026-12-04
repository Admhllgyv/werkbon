package com.admtechnics.werkbon.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.luminance
import com.admtechnics.werkbon.AppState

val AppTypography = Typography(
    headlineSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 30.sp, letterSpacing = (-.7).sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 27.sp, letterSpacing = (-.5).sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 21.sp, letterSpacing = (-.3).sp),
    titleSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 18.sp, letterSpacing = (-.2).sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 11.sp, lineHeight = 15.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = (-.1).sp),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 13.sp)
)

data class ThemePalette(
    val accent: Color,
    val chrome: Color,
    val background: Color,
    val surface: Color,
    val text: Color,
    val border: Color,
    val chromeText: Color
)

fun themePalette(state: AppState): ThemePalette {
    val surface = parseThemeColor(state.themeSurfaceHex, SurfaceWhite)
    val chrome = parseThemeColor(state.themeChromeHex, BrandNavy)
    val text = parseThemeColor(state.themeTextHex, if (surface.luminance() < .25f) Color(0xFFE9EFF5) else TextDark)
    return ThemePalette(
        parseThemeColor(state.themeAccentHex, getPrimaryColor(state.themeName)), chrome,
        parseThemeColor(state.themeBackgroundHex, BackgroundGray), surface, text,
        parseThemeColor(state.themeBorderHex, if (surface.luminance() < .25f) lerp(surface, text, .24f) else BorderGray),
        parseThemeColor(state.themeChromeTextHex, readableOn(chrome))
    )
}

@Composable
fun WerkbonTheme(state: AppState, content: @Composable () -> Unit) {
    val palette = themePalette(state)
    WerkbonTheme(palette.accent, palette.chrome, palette.background, palette.surface,
        palette.text, palette.border, palette.chromeText, content)
}

@Composable
fun WerkbonTheme(
    primaryColor: Color = ThemeOrange,
    chromeColor: Color = BrandNavy,
    backgroundColor: Color = BackgroundGray,
    surfaceColor: Color = SurfaceWhite,
    textColor: Color = TextDark,
    borderColor: Color = BorderGray,
    chromeTextColor: Color = readableOn(chromeColor),
    content: @Composable () -> Unit
) {
    val accentOnChrome = if (contrastRatio(primaryColor, chromeColor) >= 3f) primaryColor
        else lerp(primaryColor, readableOn(chromeColor), .65f)
    val mutedText = lerp(textColor, surfaceColor, .32f)
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = primaryColor, onPrimary = readableOn(primaryColor),
            primaryContainer = lerp(surfaceColor, primaryColor, .12f), onPrimaryContainer = textColor,
            secondary = primaryColor, onSecondary = readableOn(primaryColor),
            secondaryContainer = lerp(surfaceColor, primaryColor, .07f), onSecondaryContainer = textColor,
            tertiary = chromeColor, onTertiary = chromeTextColor,
            background = backgroundColor, onBackground = textColor,
            surface = surfaceColor, onSurface = textColor,
            surfaceVariant = lerp(surfaceColor, textColor, .045f), onSurfaceVariant = mutedText,
            outline = lerp(surfaceColor, textColor, .45f), outlineVariant = borderColor,
            inverseSurface = chromeColor, inverseOnSurface = chromeTextColor,
            inversePrimary = accentOnChrome,
            error = Color(0xFFBA3945), errorContainer = Color(0xFFFFECEE), onErrorContainer = Color(0xFF76212A),
            surfaceTint = Color.Transparent
        ),
        typography = AppTypography,
        shapes = Shapes(extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(11.dp),
            medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp)),
        content = content
    )
}
