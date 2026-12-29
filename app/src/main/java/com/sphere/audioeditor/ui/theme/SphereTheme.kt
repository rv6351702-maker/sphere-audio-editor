package com.sphere.audioeditor.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.sphere.audioeditor.project.AppAccentTheme

object SphereColors {
    val VoidBg = Color(0xFF070A10)
    val PureBlackBg = Color(0xFF030508)
    val SurfaceDark = Color(0xFF0E131E)
    val SurfaceElevated = Color(0xFF161D2D)
    val SurfaceCard = Color(0xFF1B2336)
    val BorderSubtle = Color(0xFF28334D)
    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
    val CyanAccent = Color(0xFF22D3EE)
    val BlueAccent = Color(0xFF3B82F6)
    val VioletAccent = Color(0xFF8B5CF6)
    val EmeraldMeter = Color(0xFF10B981)
    val AmberWarn = Color(0xFFF59E0B)
    val RoseClip = Color(0xFFF43F5E)
}

private val SphereTypography = Typography(
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Normal),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        fontFamily = FontFamily.Monospace,
        fontFeatureSettings = "tnum"
    )
)

@Composable
fun SphereAudioEditorTheme(
    accentTheme: AppAccentTheme = AppAccentTheme.CYAN_COBALT,
    highContrastDark: Boolean = false,
    content: @Composable () -> Unit
) {
    val primary = Color(accentTheme.primaryHex)
    val secondary = Color(accentTheme.secondaryHex)
    val bg = if (highContrastDark) SphereColors.PureBlackBg else SphereColors.VoidBg

    val colorScheme = darkColorScheme(
        primary = primary,
        onPrimary = Color(0xFF041018),
        secondary = secondary,
        onSecondary = Color.White,
        tertiary = SphereColors.VioletAccent,
        background = bg,
        onBackground = SphereColors.TextPrimary,
        surface = SphereColors.SurfaceDark,
        onSurface = SphereColors.TextPrimary,
        surfaceVariant = SphereColors.SurfaceElevated,
        onSurfaceVariant = SphereColors.TextSecondary,
        outline = SphereColors.BorderSubtle,
        error = SphereColors.RoseClip,
        onError = Color.White
    )

    MaterialTheme(
        colorScheme = colorScheme,
        typography = SphereTypography,
        content = content
    )
}

fun formatTimeMs(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSec = safe / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val millis = safe % 1000L
    return "%02d:%02d.%03d".format(mins, secs, millis)
}

fun formatFramesTime(frames: Long, sampleRate: Int): String {
    if (sampleRate <= 0) return "00:00.000"
    return formatTimeMs((frames * 1000L) / sampleRate)
}
