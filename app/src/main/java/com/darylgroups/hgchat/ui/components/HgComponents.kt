package com.darylgroups.hgchat.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darylgroups.hgchat.R
import com.darylgroups.hgchat.ui.theme.*

/**
 * 1. carbon2.jpg (Khói thủy tinh lỏng) — Nền không gian tổng thể (.hg-app-shell & .hg-chat-canvas)
 * Khúc xạ tự nhiên xuyên qua các tấm Đảo kính nổi phía trên.
 */
@Composable
fun HgLiquidSmokeBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(HgBgDark)
    ) {
        Image(
            painter = painterResource(id = R.drawable.carbon2),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .alpha(0.54f)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x4D07080A),
                            Color(0x2607080A),
                            Color(0x7A050608)
                        )
                    )
                )
        )
        content()
    }
}

/**
 * 2. carbon4.jpg (Brushed Titanium) — Lớp lót kim loại xước cực dịu ẩn sâu dưới tấm kính khói trắng
 * Dùng cho Đảo Sidebar/Inbox và toàn bộ vỏ Modal/Sheet (.hg-sidebar, .hg-modal-surface).
 */
@Composable
fun HgTitaniumSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    titaniumAlpha: Float = 0.16f,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .shadow(18.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(Color(0xDE121419))
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
            )
            .border(1.dp, HgCardBorderBrush, shape)
            .hgSpecularTopRim(cornerRadius = cornerRadius, topAlpha = 0.34f)
    ) {
        Image(
            painter = painterResource(id = R.drawable.carbon4),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .matchParentSize()
                .alpha(titaniumAlpha)
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x24FFFFFF),
                            Color(0x0CFFFFFF),
                            Color(0x2E07080A)
                        )
                    )
                )
        )
        content()
    }
}

/**
 * Vỏ ModalBottomSheet chuẩn .hg-modal-surface (carbon4 Brushed Titanium + kính khói trắng + viền sáng đỉnh).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HgTitaniumModalSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = Color(0xF0121419),
        scrimColor = Color.Black.copy(alpha = 0.68f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = null
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = 1.dp,
                    brush = HgCardBorderBrush,
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
                )
        ) {
            Image(
                painter = painterResource(id = R.drawable.carbon4),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize()
                    .alpha(0.16f)
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0x22FFFFFF),
                                Color(0x0AFFFFFF),
                                Color.Transparent
                            )
                        )
                    )
            )
            Column(modifier = Modifier.fillMaxWidth()) {
                // Dải đỉnh cơ khí carbon3 mảnh kèm thanh kéo ngọc trai
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(40.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.34f))
                    )
                }
                content()
            }
        }
    }
}

/**
 * 3a. carbon3.jpg (Sợi Carbon đan 3D) — Dải tiêu đề đỉnh (.hg-carbon-header)
 * Đặt trên đỉnh Sidebar / Inbox Island / Modal Header.
 */
@Composable
fun HgCarbonHeaderSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .shadow(16.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(Color(0xE8111318))
            .border(1.dp, HgCardBorderBrush, shape)
            .hgSpecularTopRim(cornerRadius = cornerRadius, topAlpha = 0.38f)
    ) {
        Image(
            painter = painterResource(id = R.drawable.carbon3),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .matchParentSize()
                .alpha(0.30f)
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x28FFFFFF),
                            Color(0x700A0C10),
                            Color(0xA8090B0E)
                        )
                    )
                )
        )
        content()
    }
}

/**
 * 3b. carbon3.jpg (Sợi Carbon đan 3D) — Đế huy hiệu đặt Logo vương miện HG / Khóa (.hg-carbon-medallion)
 */
@Composable
fun HgCarbonMedallion(
    size: Dp = 42.dp,
    cornerRadius: Dp = 14.dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .size(size)
            .shadow(12.dp, shape, spotColor = Color.Black)
            .clip(shape)
            .background(Color(0xFF0E1014))
            .border(1.3.dp, HgGoldBorderBrush, shape)
            .hgSpecularTopRim(cornerRadius = cornerRadius, topAlpha = 0.48f),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.carbon3),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .matchParentSize()
                .alpha(0.58f)
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            Color(0x1FFFFFFF),
                            Color(0x5906070A)
                        )
                    )
                )
        )
        content()
    }
}

/**
 * 3c + 4. Rãnh âm thanh chuyển Tab carbon3 (.hg-segmented) + Tab đang chọn carbon1 (.hg-tab-active)
 */
@Composable
fun HgSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp
) {
    val haptic = LocalHapticFeedback.current
    val outerShape = RoundedCornerShape(cornerRadius)
    val innerShape = RoundedCornerShape((cornerRadius - 4.dp).coerceAtLeast(10.dp))

    Box(
        modifier = modifier
            .clip(outerShape)
            .background(Color(0xFF0A0C0F))
            .border(1.dp, Color.White.copy(alpha = 0.14f), outerShape)
    ) {
        Image(
            painter = painterResource(id = R.drawable.carbon3),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .matchParentSize()
                .alpha(0.36f)
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(Color(0x78060709))
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEachIndexed { idx, label ->
                val selected = idx == selectedIndex
                if (selected) {
                    HgForgedSurface(
                        cornerRadius = (cornerRadius - 4.dp).coerceAtLeast(10.dp),
                        onClick = {
                            if (selectedIndex != idx) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(idx)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 9.dp, horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(innerShape)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(idx)
                            }
                            .padding(vertical = 9.dp, horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = HgTextMuted,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * 4. carbon1.jpg (Forged Carbon) — Lớp đá carbon rèn phủ dưới gương cầu khói trắng
 * Đã cân bằng độ tối để nổi vân đá Forged Carbon mà chữ trắng nổi rõ 100% (.hg-btn-primary, .hg-tab-active, .hg-chat-item-active).
 */
@Composable
fun HgForgedSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    enabled: Boolean = true,
    forgedAlpha: Float = 0.42f,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (enabled) Color(0xFF191C22) else Color(0x8814161B))
            .then(
                if (onClick != null) {
                    Modifier.clickable(enabled = enabled, onClick = onClick)
                } else Modifier
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = if (enabled) {
                        listOf(Color(0x80FFFFFF), Color(0x2EFFFFFF), Color(0x42FFFFFF))
                    } else {
                        listOf(Color(0x28FFFFFF), Color(0x12FFFFFF))
                    }
                ),
                shape = shape
            )
            .hgSpecularTopRim(cornerRadius = cornerRadius, topAlpha = if (enabled) 0.45f else 0.15f)
    ) {
        Image(
            painter = painterResource(id = R.drawable.carbon1),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .matchParentSize()
                .alpha(if (enabled) forgedAlpha else 0.16f)
        )
        // Gương cầu khói trắng cân bằng độ tối (chữ trắng rõ 100%, không loang lổ)
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x36FFFFFF),
                            Color(0x52101216),
                            Color(0x7A0B0D11)
                        )
                    )
                )
        )
        content()
    }
}

@Composable
fun HgForgedPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
    leadingIcon: ImageVector? = null,
    height: Dp = 48.dp,
    cornerRadius: Dp = 16.dp
) {
    val haptic = LocalHapticFeedback.current
    HgForgedSurface(
        cornerRadius = cornerRadius,
        enabled = enabled && !busy,
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        modifier = modifier.height(height)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(19.dp),
                    color = Color.White,
                    strokeWidth = 2.dp
                )
            } else {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                }
                Text(
                    text = text,
                    color = if (enabled) Color.White else HgTextMuted,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Kính khói trắng thuần (Pure White-Smoke Frosted Glass — KHÔNG dính vân carbon dưới chữ nhỏ)
 * Dùng cho Card cài đặt, Hồ sơ, Card chào mừng, Header chat, Composer, Nút Secondary.
 */
@Composable
fun HgFrostedGlassSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    fillColor: Color = HgGlassSmokeFill,
    borderBrush: Brush = HgCardBorderBrush,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(fillColor)
            .background(HgGlassTopBrush)
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
            )
            .border(1.dp, borderBrush, shape)
            .hgSpecularTopRim(cornerRadius = cornerRadius, topAlpha = 0.34f)
    ) {
        content()
    }
}

/**
 * Công tắc Monochrome Ngọc trai / Bạch kim chuẩn Web:
 * Khi bật: rãnh trắng ngọc trai phát sáng dịu + hạt gạt đen carbon bên trong.
 */
@Composable
fun HgPearlSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val haptic = LocalHapticFeedback.current
    val trackColor by animateColorAsState(
        targetValue = if (checked) Color(0xFFF2F5FA) else Color(0x24FFFFFF),
        animationSpec = tween(200),
        label = "pearl_track"
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) Color(0xFF101216) else Color(0xFFA0A8B6),
        animationSpec = tween(200),
        label = "carbon_thumb"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = tween(200),
        label = "thumb_offset"
    )

    Box(
        modifier = modifier
            .width(48.dp)
            .height(28.dp)
            .then(
                if (checked) {
                    Modifier.shadow(10.dp, CircleShape, ambientColor = Color.White.copy(alpha = 0.45f), spotColor = Color.White)
                } else Modifier
            )
            .clip(CircleShape)
            .background(trackColor)
            .border(
                width = 1.dp,
                color = if (checked) Color.White else Color.White.copy(alpha = 0.22f),
                shape = CircleShape
            )
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            }
            .padding(vertical = 2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(22.dp)
                .shadow(3.dp, CircleShape)
                .clip(CircleShape)
                .background(thumbColor)
                .border(
                    width = 0.8.dp,
                    color = if (checked) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.35f),
                    shape = CircleShape
                )
        )
    }
}

@Composable
fun HgCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    HgFrostedGlassSurface(
        cornerRadius = 22.dp,
        onClick = onClick,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            content = content
        )
    }
}

@Composable
fun HgSectionHeader(
    icon: ImageVector,
    title: String,
    iconTint: Color = HgPearl,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text(title, color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
        trailing?.invoke()
    }
}

@Composable
fun HgSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        if (focused) Color.White.copy(alpha = 0.58f) else HgBorderSubtle,
        animationSpec = tween(180),
        label = "search_border"
    )
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(16.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(shape)
            .background(HgGlassInputFill)
            .background(HgGlassTopBrush)
            .border(1.dp, borderColor, shape)
            .hgSpecularTopRim(cornerRadius = 16.dp, topAlpha = 0.25f)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Rounded.Search,
            contentDescription = "Tìm kiếm",
            tint = if (focused) HgPearl else HgTextMuted,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(9.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = HgTextPrimary, fontSize = 14.sp),
            cursorBrush = SolidColor(HgPearl),
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { focused = it.isFocused },
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(placeholder, color = HgTextMuted, fontSize = 14.sp)
                }
                inner()
            }
        )
        if (value.isNotEmpty()) {
            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onValueChange("")
                },
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "Xóa tìm kiếm",
                    tint = HgTextMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
fun HgEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        HgFrostedGlassSurface(
            cornerRadius = 24.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 28.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.09f))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = HgPearl, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.height(16.dp))
                Text(title, color = HgTextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(6.dp))
                Text(subtitle, color = HgTextMuted, fontSize = 13.sp, lineHeight = 19.sp)
                if (actionLabel != null && onAction != null) {
                    Spacer(Modifier.height(18.dp))
                    HgForgedPrimaryButton(
                        text = actionLabel,
                        onClick = onAction,
                        modifier = Modifier.fillMaxWidth(),
                        height = 46.dp,
                        cornerRadius = 15.dp
                    )
                }
            }
        }
    }
}

@Composable
fun HgUnreadBadge(count: Int, modifier: Modifier = Modifier) {
    if (count <= 0) return
    Surface(
        color = HgPearl,
        shape = CircleShape,
        shadowElevation = 4.dp,
        modifier = modifier
            .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
            .semantics { contentDescription = "$count tin chưa đọc" }
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
            Text(
                text = if (count > 99) "99+" else count.toString(),
                color = Color(0xFF0A0C10),
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1
            )
        }
    }
}

@Composable
fun HgOnlineDot(
    online: Boolean,
    size: Dp = 12.dp,
    modifier: Modifier = Modifier
) {
    if (!online) return
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(HgBgDark)
            .padding(1.8.dp)
            .clip(CircleShape)
            .background(HgAccentEmerald)
    )
}

@Composable
fun HgIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color = HgPearl,
    bgColor: Color = Color(0x22FFFFFF),
    borderColor: Color = Color(0x36FFFFFF),
    size: Dp = 40.dp,
    iconSize: Dp = 18.dp
) {
    val haptic = LocalHapticFeedback.current
    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        shape = CircleShape,
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .size(size)
            .semantics { this.contentDescription = contentDescription }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
        }
    }
}
