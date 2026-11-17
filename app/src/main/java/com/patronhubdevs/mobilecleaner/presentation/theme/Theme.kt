package com.patronhubdevs.mobilecleaner.presentation.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.patronhubdevs.mobilecleaner.domain.model.ThemeMode

val Navy900 = Color(0xFF07122B)
val Navy800 = Color(0xFF0C1B3D)
val Navy700 = Color(0xFF13275A)
val Blue400 = Color(0xFF4DA3FF)
val Blue600 = Color(0xFF1F6FEB)
val Blue700 = Color(0xFF1558C0)
val Warning = Color(0xFFFFB74D)
val Danger = Color(0xFFFF6B6B)
val Success = Color(0xFF4CD39A)

private val DarkScheme = darkColorScheme(
    primary = Blue400,
    onPrimary = Navy900,
    primaryContainer = Navy700,
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = Color(0xFF8FB8F5),
    onSecondary = Navy900,
    background = Navy900,
    onBackground = Color(0xFFE6EEFB),
    surface = Navy800,
    onSurface = Color(0xFFE6EEFB),
    surfaceVariant = Color(0xFF172B57),
    onSurfaceVariant = Color(0xFFB4C2DD),
    outline = Color(0xFF5C6F96),
    error = Danger,
)

private val LightScheme = lightColorScheme(
    primary = Blue700,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD9E7FF),
    onPrimaryContainer = Navy900,
    secondary = Color(0xFF3A5A94),
    background = Color(0xFFF5F8FF),
    onBackground = Navy900,
    surface = Color.White,
    onSurface = Navy900,
    surfaceVariant = Color(0xFFE6EDFB),
    onSurfaceVariant = Color(0xFF3D4D6E),
    outline = Color(0xFF7385A8),
    error = Color(0xFFC62828),
)

private val AppTypography = Typography(
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.SemiBold, lineHeight = 32.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
)

@Composable
fun CleanerTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
