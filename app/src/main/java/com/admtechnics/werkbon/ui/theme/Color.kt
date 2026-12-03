package com.admtechnics.werkbon.ui.theme

import androidx.compose.ui.graphics.Color

val ThemeOrange = Color(0xFFEE6507)
val ThemeBlue = Color(0xFF1278BF)
val ThemeGreen = Color(0xFF228B65)
val ThemeRed = Color(0xFFCE3745)
val ThemePurple = Color(0xFF8351BB)
val ThemeDarkGray = Color(0xFF485B70)
val BrandNavy = Color(0xFF071E30)
val BrandNavyLight = Color(0xFF12364B)
val BackgroundGray = Color(0xFFF4F7FB)
val SurfaceWhite = Color(0xFFFFFFFF)
val TextDark = Color(0xFF152A3D)
val TextMuted = Color(0xFF687B8D)
val BorderGray = Color(0xFFD8E1EA)
val TableHeaderColor = BrandNavy

fun getPrimaryColor(themeName: String): Color = when (themeName) {
    "blue" -> ThemeBlue
    "green" -> ThemeGreen
    "red" -> ThemeRed
    "purple" -> ThemePurple
    "dark" -> ThemeDarkGray
    else -> ThemeOrange
}
