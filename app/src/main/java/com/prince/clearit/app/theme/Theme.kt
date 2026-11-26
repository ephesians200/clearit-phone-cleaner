package com.prince.clearit.app.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Palette from the Stitch design: indigo brand, slate neutrals, soft tinted category colours. */
object ClearitColors {
    val Brand = Color(0xFF4F46E5)       // indigo-600
    val BrandDeep = Color(0xFF4338CA)   // indigo-700, pressed / text on tint
    val BrandBlue = Color(0xFF2563EB)   // blue-600, end of the brand gradient
    /** Kept under its old name so existing screens pick up the new brand colour. */
    val Blue = Brand
    val Navy = Color(0xFF0F172A)
    val NavyLight = Color(0xFF1E293B)
    val Photos = Color(0xFF3B82F6)
    val Videos = Color(0xFF9333EA)
    val Audio = Color(0xFF10B981)
    val Documents = Color(0xFFF59E0B)
    val Apks = Color(0xFFE11D48)
}

private val Light = lightColorScheme(
    primary = ClearitColors.Brand,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEEF2FF),
    onPrimaryContainer = ClearitColors.BrandDeep,
    background = Color(0xFFF8FAFC),
    surface = Color.White,
    surfaceVariant = Color(0xFFF1F5F9),
    onSurface = Color(0xFF0F172A),
    // slate-500 (not the mockup's slate-400) so small captions stay readable: 4.8:1 on white.
    onSurfaceVariant = Color(0xFF64748B),
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFE2E8F0),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF818CF8),
    onPrimary = Color(0xFF1E1B4B),
    primaryContainer = Color(0xFF312E81),
    onPrimaryContainer = Color(0xFFC7D2FE),
    background = Color(0xFF0B1020),
    surface = Color(0xFF141B2E),
    surfaceVariant = Color(0xFF1E2740),
    onSurface = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF475569),
    outlineVariant = Color(0xFF263149),
)

private val ClearitShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val base = Typography()
private val ClearitTypography = base.copy(
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
)

/** Brand colours are fixed (no dynamic colour) so the app keeps its own identity. */
@Composable
fun ClearitTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) Dark else Light,
        shapes = ClearitShapes,
        typography = ClearitTypography,
        content = content,
    )
}
