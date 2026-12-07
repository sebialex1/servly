package com.sebialex.servly

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp

private val Mono = Typography(
    bodyLarge = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 20.sp),
)

private val Colors = darkColorScheme(
    background = Color(0xFF0B0B0C),
    surface = Color(0xFF0B0B0C),
    primary = Color(0xFFDADADA),
    onPrimary = Color(0xFF0B0B0C),
    onBackground = Color(0xFFDADADA),
    onSurface = Color(0xFFDADADA),
)

@Composable
fun ServlyTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, typography = Mono, content = content)
}
