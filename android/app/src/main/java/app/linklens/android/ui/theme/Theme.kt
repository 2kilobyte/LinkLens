package app.linklens.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Indigo = Color(0xFF4F46E5)
val IndigoLight = Color(0xFF818CF8)
val Cyan = Color(0xFF06B6D4)
val Live = Color(0xFFDC2626)
val Ok = Color(0xFF16A34A)
val BrandGradient = Brush.linearGradient(listOf(Color(0xFF6366F1), Indigo, Cyan))

private val Light = lightColorScheme(
    primary = Indigo,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEEF2FF),
    onPrimaryContainer = Color(0xFF312E81),
    secondary = Cyan,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCFFAFE),
    onSecondaryContainer = Color(0xFF164E63),
    background = Color(0xFFF5F7FB),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF1F4F9),
    onSurfaceVariant = Color(0xFF64748B),
    outline = Color(0xFFE3E8F0),
    outlineVariant = Color(0xFFE3E8F0),
    error = Color(0xFFDC2626),
)

private val Dark = darkColorScheme(
    primary = IndigoLight,
    onPrimary = Color(0xFF1E1B4B),
    primaryContainer = Color(0xFF1E2350),
    onPrimaryContainer = Color(0xFFE0E7FF),
    secondary = Color(0xFF22D3EE),
    secondaryContainer = Color(0xFF0E3A47),
    onSecondaryContainer = Color(0xFFCFFAFE),
    onSecondary = Color(0xFF042F2E),
    background = Color(0xFF0B1020),
    onBackground = Color(0xFFE8ECF8),
    surface = Color(0xFF121831),
    onSurface = Color(0xFFE8ECF8),
    surfaceContainer = Color(0xFF151C38),
    surfaceContainerHigh = Color(0xFF1A2140),
    surfaceContainerLow = Color(0xFF121831),
    onError = Color(0xFF450A0A),
    surfaceVariant = Color(0xFF1A2140),
    onSurfaceVariant = Color(0xFFAEB8D8),
    outline = Color(0xFF252D52),
    outlineVariant = Color(0xFF252D52),
    error = Color(0xFFF87171),
)

private val AppTypography = Typography(
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 26.sp, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 20.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
)

@Composable
fun LinkLensTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme()) Dark else Light
    MaterialTheme(
        colorScheme = scheme,
        typography = AppTypography,
        shapes = Shapes(
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(24.dp),
        ),
    ) {
        // Text and icons without an explicit colour follow the theme (light or dark).
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground, content = content)
    }
}
