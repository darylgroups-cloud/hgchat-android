package com.darylgroups.hgchat.call

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darylgroups.hgchat.R
import com.darylgroups.hgchat.ui.components.HgLiquidSmokeBackground
import com.darylgroups.hgchat.ui.theme.HgAccentEmerald
import com.darylgroups.hgchat.ui.theme.HgBorderSpecular
import com.darylgroups.hgchat.ui.theme.HgBorderSubtle
import com.darylgroups.hgchat.ui.theme.HgDangerBrush
import com.darylgroups.hgchat.ui.theme.HgDangerRose
import com.darylgroups.hgchat.ui.theme.HgEmeraldBrush
import com.darylgroups.hgchat.ui.theme.HgGlassSmokeFill
import com.darylgroups.hgchat.ui.theme.HgGoldBorderBrush
import com.darylgroups.hgchat.ui.theme.HgNeonText
import com.darylgroups.hgchat.ui.theme.HgPearl
import com.darylgroups.hgchat.ui.theme.HgPlatinum
import com.darylgroups.hgchat.ui.theme.HgSurfaceElevated
import com.darylgroups.hgchat.ui.theme.HgTextMuted
import com.darylgroups.hgchat.ui.theme.HgTextPrimary
import com.darylgroups.hgchat.ui.theme.hgSpecularTopRim

@Composable
fun HgIncomingCallScreen(
    callerName: String,
    isVideo: Boolean,
    isGroup: Boolean,
    onDecline: () -> Unit,
    onAnswer: () -> Unit
) {
    val pulseTransition = rememberInfiniteTransition(label = "hg_incoming_call_pulse")
    val ring1Progress by pulseTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring1"
    )
    val ring2Progress by pulseTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, delayMillis = 950, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring2"
    )
    val answerScale by pulseTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 820, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "answer_scale"
    )

    val initialChar = callerName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"

    HgLiquidSmokeBackground(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Frosted Glass E2EE / SFU Badge
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(HgGlassSmokeFill)
                    .border(1.dp, HgBorderSpecular, CircleShape)
                    .hgSpecularTopRim(cornerRadius = 50.dp, topAlpha = 0.34f)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(HgAccentEmerald)
                    )
                    Icon(
                        imageVector = if (isGroup) Icons.Rounded.Groups else Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = HgPlatinum,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = if (isGroup) "HG CHAT • CUỘC GỌI NHÓM SFU" else "HG CHAT • MÃ HÓA ĐẦU CUỐI P2P",
                        color = HgPearl,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp
                    )
                }
            }

            // Center Avatar + Platinum Radar Pulse + Caller Info
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(bottom = 16.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(204.dp)
                ) {
                    // Pulse Ring 1 (Pearl)
                    val s1 = 0.86f + ring1Progress * 0.54f
                    val a1 = (1f - ring1Progress) * 0.52f
                    Box(
                        modifier = Modifier
                            .size(138.dp)
                            .scale(s1)
                            .alpha(a1)
                            .clip(CircleShape)
                            .background(HgPearl.copy(alpha = 0.06f))
                            .border(1.5.dp, HgPearl.copy(alpha = 0.7f), CircleShape)
                    )
                    // Pulse Ring 2 (Platinum)
                    val s2 = 0.86f + ring2Progress * 0.54f
                    val a2 = (1f - ring2Progress) * 0.42f
                    Box(
                        modifier = Modifier
                            .size(138.dp)
                            .scale(s2)
                            .alpha(a2)
                            .clip(CircleShape)
                            .border(1.dp, HgPlatinum.copy(alpha = 0.65f), CircleShape)
                    )

                    // Brushed Titanium & Smoked Glass Avatar Disc
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(118.dp)
                            .shadow(22.dp, CircleShape, ambientColor = Color.Black, spotColor = Color.Black)
                            .clip(CircleShape)
                            .background(HgSurfaceElevated)
                            .border(1.5.dp, HgGoldBorderBrush, CircleShape)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.carbon4),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha(0.24f)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color(0x2EFFFFFF),
                                            Color(0x0AFFFFFF),
                                            Color(0x3D07080A)
                                        )
                                    )
                                )
                        )
                        HgNeonText(
                            text = initialChar,
                            fontSize = 44.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.sp
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                Text(
                    text = callerName,
                    color = HgTextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(Modifier.height(12.dp))

                Surface(
                    color = HgGlassSmokeFill,
                    shape = RoundedCornerShape(50.dp),
                    border = BorderStroke(1.dp, HgBorderSubtle)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                    ) {
                        Icon(
                            imageVector = if (isVideo) Icons.Rounded.Videocam else Icons.Rounded.Call,
                            contentDescription = null,
                            tint = HgPlatinum,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = if (isVideo) "Cuộc gọi video đang đổ chuông..." else "Cuộc gọi thoại đang đổ chuông...",
                            color = HgPlatinum,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Bottom Action Row (Decline / Answer)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(52.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(88.dp)
                            .clip(CircleShape)
                            .background(HgDangerRose.copy(alpha = 0.16f))
                            .border(1.dp, HgDangerRose.copy(alpha = 0.32f), CircleShape)
                            .clickable(onClick = onDecline)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(72.dp)
                                .clip(CircleShape)
                                .background(HgDangerBrush)
                                .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CallEnd,
                                contentDescription = "Từ chối",
                                tint = Color.White,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Từ chối",
                        color = HgTextMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(88.dp)
                            .scale(answerScale)
                            .clip(CircleShape)
                            .background(HgAccentEmerald.copy(alpha = 0.18f))
                            .border(1.dp, HgAccentEmerald.copy(alpha = 0.36f), CircleShape)
                            .clickable(onClick = onAnswer)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(72.dp)
                                .clip(CircleShape)
                                .background(HgEmeraldBrush)
                                .border(1.dp, Color.White.copy(alpha = 0.32f), CircleShape)
                        ) {
                            Icon(
                                imageVector = if (isVideo) Icons.Rounded.Videocam else Icons.Rounded.Call,
                                contentDescription = "Trả lời",
                                tint = Color.White,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Trả lời",
                        color = HgTextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
