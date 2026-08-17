package com.saliokenya.salioxpress.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The same palette as the website, so the app and saliokenya.com look like one
// product rather than two.
val Green = Color(0xFF0A7D33)
val GreenDark = Color(0xFF075C26)
val GreenPale = Color(0xFFE7F4EC)
val Ink = Color(0xFF1C2B23)
val Muted = Color(0xFF64756C)
val Line = Color(0xFFDDE5E0)
val Bg = Color(0xFFF3F6F4)
val Amber = Color(0xFF92600A)
val AmberPale = Color(0xFFFDF3DF)
val Red = Color(0xFFA3282D)

private val Scheme = lightColorScheme(
    primary = Green,
    onPrimary = Color.White,
    primaryContainer = GreenPale,
    onPrimaryContainer = GreenDark,
    secondary = GreenDark,
    onSecondary = Color.White,
    background = Bg,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = GreenPale,
    onSurfaceVariant = Muted,
    outline = Line,
    error = Red,
    onError = Color.White,
)

/**
 * Deliberately light-only. A dark scheme would need the whole palette designing
 * again to stay legible, and shipping a half-considered one is worse than
 * shipping none — the website is light-only for the same reason.
 */
@Composable
fun SalioTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}
