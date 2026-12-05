package com.darylgroups.hgchat.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlin.math.abs

val HgBgDark = Color(0xFF050912)
val HgSurfaceDark = Color(0xFF0D1524)
val HgSurfaceElevated = Color(0xFF16233A)
val HgBubblePeer = Color(0xFF1B2A45)
val HgRowIdle = Color(0xFF0C1422)
val HgRowUnread = Color(0xFF14233A)
val HgPrimarySky = Color(0xFF38BDF8)
val HgPrimaryDeep = Color(0xFF0284C7)
val HgGoldAccent = Color(0xFFF5D061)
val HgAccentEmerald = Color(0xFF10B981)
val HgDangerRose = Color(0xFFF43F5E)
val HgTextPrimary = Color(0xFFF8FAFC)
val HgTextMuted = Color(0xFF94A3B8)
val HgBorderSubtle = Color(0x16FFFFFF)

val HgAmbientBgBrush = Brush.verticalGradient(
    colors = listOf(Color(0xFF0B162E), Color(0xFF060A13), Color(0xFF04070F))
)

val HgOutgoingBubbleBrush = Brush.linearGradient(
    colors = listOf(Color(0xFF0369A1), Color(0xFF0284C7), Color(0xFF0EA5E9))
)

val HgIncomingBubbleBrush = Brush.verticalGradient(
    colors = listOf(Color(0xFF1A2844), Color(0xFF131F36))
)

val HgGlassTopBrush = Brush.verticalGradient(
    colors = listOf(Color(0x14FFFFFF), Color.Transparent)
)

val HgCardBorderBrush = Brush.verticalGradient(
    colors = listOf(Color(0x2A38BDF8), Color(0x10FFFFFF))
)

val HgGoldBorderBrush = Brush.linearGradient(
    colors = listOf(Color(0xFFF5D061), Color(0xFFFDE68A), Color(0xFFD97706))
)

val HgSkyBorderBrush = Brush.linearGradient(
    colors = listOf(Color(0xFF38BDF8), Color(0xFF0284C7), Color(0xFF10B981))
)

val HgEmeraldBrush = Brush.linearGradient(
    colors = listOf(Color(0xFF059669), Color(0xFF10B981))
)

val HgDangerBrush = Brush.linearGradient(
    colors = listOf(Color(0xFFE11D48), Color(0xFFF43F5E))
)

private val HgAvatarColors = listOf(
    Color(0xFF38BDF8),
    Color(0xFF10B981),
    Color(0xFF6366F1),
    Color(0xFF8B5CF6),
    Color(0xFFEC4899),
    Color(0xFFF5D061),
    Color(0xFF06B6D4)
)

fun hgAvatarColor(seed: String): Color {
    if (seed.isBlank()) return HgPrimarySky
    return HgAvatarColors[abs(seed.hashCode()) % HgAvatarColors.size]
}

private val HgDarkScheme = darkColorScheme(
    primary = HgPrimarySky,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0C4A6E),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = HgGoldAccent,
    onSecondary = Color(0xFF1A1202),
    tertiary = HgAccentEmerald,
    background = HgBgDark,
    surface = HgSurfaceDark,
    surfaceContainer = HgSurfaceElevated,
    onBackground = HgTextPrimary,
    onSurface = HgTextPrimary,
    surfaceVariant = HgBubblePeer,
    onSurfaceVariant = HgTextMuted,
    outline = Color(0xFF283754),
    outlineVariant = Color(0xFF1A263D),
    error = HgDangerRose
)

private val HgTypography = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 23.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp)
)



/**
 * Chữ neon óng ánh giống bản Web (.ai-neon-text):
 * gradient trắng → sky → tím → emerald, chạy ngang liên tục.
 */
@Composable
fun HgNeonText(
    text: String,
    fontSize: TextUnit,
    fontWeight: FontWeight = FontWeight.ExtraBold,
    letterSpacing: TextUnit = 0.8.sp,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "hg_neon_title")
    val shift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "neon_shift"
    )
    val brush = Brush.linearGradient(
        colors = listOf(
            Color(0xFFFFFFFF),
            Color(0xFF38BDF8),
            Color(0xFFC084FC),
            Color(0xFF34D399),
            Color(0xFFFFFFFF),
            Color(0xFF38BDF8),
            Color(0xFFC084FC)
        ),
        start = Offset(shift - 200f, 0f),
        end = Offset(shift + 520f, 0f)
    )
    Text(
        text = text,
        style = TextStyle(
            brush = brush,
            fontSize = fontSize,
            fontWeight = fontWeight,
            letterSpacing = letterSpacing
        ),
        modifier = modifier
    )
}

@Composable
fun HgChatTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = HgDarkScheme,
        typography = HgTypography,
        content = content
    )
}
