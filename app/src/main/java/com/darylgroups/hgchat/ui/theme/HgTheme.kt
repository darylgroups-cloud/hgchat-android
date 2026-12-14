package com.darylgroups.hgchat.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

// ── visionOS White-Smoke Frosted Glass + Monochrome Pearl / Platinum Palette ──
val HgBgDark = Color(0xFF07080A)
val HgSurfaceSolid = Color(0xFF111318)
val HgSurfaceDark = Color(0xCF14161B)
val HgSurfaceElevated = Color(0xDC1C1F26)
val HgGlassSmokeFill = Color(0xC2161920)
val HgGlassInputFill = Color(0xBD0D0F13)

val HgBubblePeer = Color(0xD414171D)
val HgRowIdle = Color(0xB814171D)
val HgRowUnread = Color(0xE01C2028)

// Monochrome Pearl / Platinum Accents (aliases preserved for full UI compatibility)
val HgPearl = Color(0xFFF5F7FA)
val HgPlatinum = Color(0xFFD8DEE8)
val HgSilverMist = Color(0xFFA7AFBE)

val HgPrimarySky = Color(0xFFEAEFF7)      // Luminous Pearl-Platinum highlight
val HgPrimaryDeep = Color(0xFF232730)     // Smoked Forged-Carbon Graphite container
val HgGoldAccent = Color(0xFFE2E7F0)      // Champagne Platinum specular accent

// Semantic Status Accents
val HgAccentEmerald = Color(0xFF34D399)
val HgDangerRose = Color(0xFFFB7185)

// Crisp Typography & Glass Borders
val HgTextPrimary = Color(0xFFF9FAFC)
val HgTextMuted = Color(0xFFA1A8B6)
val HgBorderSubtle = Color(0x24FFFFFF)
val HgBorderSpecular = Color(0x54FFFFFF)

val HgAmbientBgBrush = Brush.verticalGradient(
    colors = listOf(Color(0xFF0E1014), Color(0xFF090A0D), Color(0xFF060709))
)

/**
 * Bong bóng tin nhắn gửi đi: Kính thạch anh khói trắng sáng (White-Smoke Quartz Glass)
 * nổi bật rõ trên nền tối nhưng vẫn giữ chữ trắng sắc nét tuyệt đối.
 */
val HgOutgoingBubbleBrush = Brush.linearGradient(
    colors = listOf(
        Color(0xEB3C424F),
        Color(0xEB2F3440),
        Color(0xEB434A58)
    )
)

val HgOutgoingQuartzBorderBrush = Brush.verticalGradient(
    colors = listOf(
        Color(0x8CFFFFFF),
        Color(0x38E2E8F0),
        Color(0x52FFFFFF)
    )
)

/**
 * Bong bóng tin nhận: Kính khói sẫm tách biệt rõ với bong bóng tin gửi.
 */
val HgIncomingBubbleBrush = Brush.verticalGradient(
    colors = listOf(Color(0xD6171A21), Color(0xCF111318))
)

/**
 * Lớp sương khói trắng phủ đỉnh kính mờ (Pure White-Smoke Frost Sheen).
 */
val HgGlassTopBrush = Brush.verticalGradient(
    colors = listOf(
        Color(0x24FFFFFF),
        Color(0x0EFFFFFF),
        Color(0x05FFFFFF)
    )
)

/**
 * Viền kính mờ bắt sáng đỉnh (1px Specular Frosted Rim).
 */
val HgCardBorderBrush = Brush.verticalGradient(
    colors = listOf(
        Color(0x4AFFFFFF),
        Color(0x1BFFFFFF),
        Color(0x10FFFFFF)
    )
)

val HgGoldBorderBrush = Brush.linearGradient(
    colors = listOf(Color(0x99FFFFFF), Color(0x3DCBD5E1), Color(0x78F8FAFC))
)

val HgSkyBorderBrush = Brush.linearGradient(
    colors = listOf(Color(0x94FFFFFF), Color(0x38D8DEE9), Color(0x6EE2E8F0))
)

val HgEmeraldBrush = Brush.linearGradient(
    colors = listOf(Color(0xFF059669), Color(0xFF34D399))
)

val HgDangerBrush = Brush.linearGradient(
    colors = listOf(Color(0xFFE11D48), Color(0xFFFB7185))
)

private val HgAvatarColors = listOf(
    Color(0xFFE2E8F0), // Platinum Pearl
    Color(0xFF94A3B8), // Brushed Titanium
    Color(0xFFCBD5E1), // Ice Silver
    Color(0xFFA5B4FC), // Smoked Periwinkle
    Color(0xFF6EE7B7), // Soft Jade
    Color(0xFFFDA4AF), // Rose Quartz
    Color(0xFFD8B4FE)  // Mist Lavender
)

fun hgAvatarColor(seed: String): Color {
    if (seed.isBlank()) return HgPearl
    return HgAvatarColors[abs(seed.hashCode()) % HgAvatarColors.size]
}

/**
 * Hiệu ứng viền bắt sáng đỉnh inset 1px chuẩn visionOS (Specular Top Rim Highlight).
 */
fun Modifier.hgSpecularTopRim(
    cornerRadius: Dp = 22.dp,
    topAlpha: Float = 0.36f
): Modifier = this.drawWithContent {
    drawContent()
    val strokePx = 1.dp.toPx()
    val r = cornerRadius.toPx()
    drawRoundRect(
        brush = Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = topAlpha),
                Color.White.copy(alpha = topAlpha * 0.18f),
                Color.Transparent
            ),
            startY = 0f,
            endY = size.height * 0.42f
        ),
        topLeft = Offset(strokePx * 0.5f, strokePx * 0.5f),
        size = Size(
            (size.width - strokePx).coerceAtLeast(0f),
            (size.height - strokePx).coerceAtLeast(0f)
        ),
        cornerRadius = CornerRadius(r, r),
        style = Stroke(width = strokePx)
    )
}

@Composable
fun hgFrostedFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = HgGlassInputFill,
    unfocusedContainerColor = HgGlassInputFill,
    disabledContainerColor = HgGlassInputFill.copy(alpha = 0.55f),
    focusedBorderColor = Color(0x88FFFFFF),
    unfocusedBorderColor = HgBorderSubtle,
    focusedTextColor = HgTextPrimary,
    unfocusedTextColor = HgTextPrimary,
    focusedLabelColor = HgPearl,
    unfocusedLabelColor = HgTextMuted,
    focusedPlaceholderColor = HgTextMuted,
    unfocusedPlaceholderColor = HgTextMuted,
    cursorColor = HgPearl
)

private val HgDarkScheme = darkColorScheme(
    primary = HgPearl,
    onPrimary = Color(0xFF0B0D11),
    primaryContainer = Color(0xFF252932),
    onPrimaryContainer = Color(0xFFF8FAFC),
    secondary = HgPlatinum,
    onSecondary = Color(0xFF0E1015),
    secondaryContainer = Color(0xFF232730),
    onSecondaryContainer = Color(0xFFF1F5F9),
    tertiary = HgAccentEmerald,
    background = HgBgDark,
    surface = HgSurfaceSolid,
    surfaceContainer = Color(0xFF1A1D24),
    surfaceContainerHigh = Color(0xFF20242C),
    onBackground = HgTextPrimary,
    onSurface = HgTextPrimary,
    surfaceVariant = Color(0xFF1C2028),
    onSurfaceVariant = HgTextMuted,
    outline = Color(0x38FFFFFF),
    outlineVariant = Color(0x1EFFFFFF),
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
 * Chữ ánh kim Bạch kim & Ngọc trai (Liquid Platinum Specular Shimmer) đồng bộ Monochrome Web.
 */
@Composable
fun HgNeonText(
    text: String,
    fontSize: TextUnit,
    fontWeight: FontWeight = FontWeight.ExtraBold,
    letterSpacing: TextUnit = 0.8.sp,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "hg_platinum_title")
    val shift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 920f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "platinum_shift"
    )
    val brush = Brush.linearGradient(
        colors = listOf(
            Color(0xFFC4CBD8),
            Color(0xFFFFFFFF),
            Color(0xFFE6ECF5),
            Color(0xFFA7B0C0),
            Color(0xFFFFFFFF),
            Color(0xFFD8DFE9)
        ),
        start = Offset(shift - 240f, 0f),
        end = Offset(shift + 480f, 0f)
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
