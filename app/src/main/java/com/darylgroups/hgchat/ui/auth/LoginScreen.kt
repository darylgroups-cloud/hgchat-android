package com.darylgroups.hgchat.ui.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darylgroups.hgchat.R
import com.darylgroups.hgchat.ui.components.*
import com.darylgroups.hgchat.ui.theme.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.UserProfileChangeRequest
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

@Composable
fun LoginScreen(
    externalBusy: Boolean = false,
    externalError: String = "",
    onGoogleSignInClick: () -> Unit = {},
    onAuthenticated: (String, String) -> Unit
) {
    var isRegisterMode by remember { mutableStateOf(false) }
    var displayName by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var localBusy by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf("") }

    val busy = localBusy || externalBusy
    val errorMsg = localError.ifBlank { externalError }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    val infiniteTransition = rememberInfiniteTransition(label = "logo_halo")
    val haloScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(2400),
            repeatMode = RepeatMode.Reverse
        ),
        label = "halo_scale"
    )

    fun submitAuth() {
        focusManager.clearFocus()
        if (email.isBlank() || password.isBlank()) {
            localError = "Vui lòng nhập đầy đủ email và mật khẩu"
            return
        }
        if (isRegisterMode && displayName.trim().length < 2) {
            localError = "Vui lòng nhập tên hiển thị tối thiểu 2 ký tự"
            return
        }
        localBusy = true
        localError = ""
        scope.launch {
            try {
                val auth = FirebaseAuth.getInstance()
                val res = if (isRegisterMode) {
                    val created = auth.createUserWithEmailAndPassword(email.trim(), password).await()
                    created.user?.updateProfile(
                        UserProfileChangeRequest.Builder()
                            .setDisplayName(displayName.trim())
                            .build()
                    )?.await()
                    created
                } else {
                    auth.signInWithEmailAndPassword(email.trim(), password).await()
                }
                val user = res.user ?: throw IllegalStateException("Không lấy được thông tin tài khoản")
                val token = user.getIdToken(true).await().token.orEmpty()
                onAuthenticated(token, user.uid)
            } catch (e: Exception) {
                localError = e.localizedMessage ?: "Xác thực thất bại, vui lòng thử lại"
            } finally {
                localBusy = false
            }
        }
    }

    HgLiquidSmokeBackground(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Spacer(Modifier.height(8.dp))

            // Đế huy hiệu carbon3 (.hg-carbon-medallion) đặt Logo vương miện HG
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(134.dp)
                        .scale(haloScale)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.18f),
                                    HgPlatinum.copy(alpha = 0.06f),
                                    Color.Transparent
                                )
                            )
                        )
                )
                HgCarbonMedallion(
                    size = 94.dp,
                    cornerRadius = 28.dp
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.logo),
                        contentDescription = "HG CHAT Logo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(5.dp)
                            .clip(RoundedCornerShape(23.dp))
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            HgNeonText(
                text = "HG CHAT",
                fontSize = 29.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.4.sp
            )
            Spacer(Modifier.height(8.dp))

            // Huy hiệu E2EE kính khói trắng tinh tế
            HgFrostedGlassSurface(
                cornerRadius = 999.dp,
                fillColor = Color(0xB813161C)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = HgAccentEmerald,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Nhắn tin & Gọi Video mã hóa đầu cuối",
                        color = HgPlatinum,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            // Đảo kính nổi Brushed Titanium (carbon4) + Kính khói trắng
            HgTitaniumSurface(
                cornerRadius = 28.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(22.dp)) {
                    // Rãnh chuyển Tab carbon3 (.hg-segmented) + Tab chọn carbon1 (.hg-tab-active)
                    HgSegmentedControl(
                        options = listOf("Đăng nhập", "Đăng ký"),
                        selectedIndex = if (isRegisterMode) 1 else 0,
                        onSelect = { idx ->
                            isRegisterMode = (idx == 1)
                            localError = ""
                        },
                        cornerRadius = 16.dp,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(18.dp))

                    val fieldColors = hgFrostedFieldColors()

                    AnimatedVisibility(
                        visible = isRegisterMode,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Column {
                            OutlinedTextField(
                                value = displayName,
                                onValueChange = { displayName = it },
                                label = { Text("Tên hiển thị") },
                                leadingIcon = { Icon(Icons.Rounded.Person, contentDescription = null, tint = HgPlatinum) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                shape = RoundedCornerShape(16.dp),
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                    }

                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("Email") },
                        leadingIcon = { Icon(Icons.Rounded.Email, contentDescription = null, tint = HgPlatinum) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Email,
                            imeAction = ImeAction.Next
                        ),
                        shape = RoundedCornerShape(16.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(12.dp))

                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Mật khẩu") },
                        leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null, tint = HgPlatinum) },
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "Ẩn/hiện mật khẩu",
                                    tint = HgTextMuted
                                )
                            }
                        },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { submitAuth() }),
                        shape = RoundedCornerShape(16.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    AnimatedVisibility(visible = errorMsg.isNotEmpty()) {
                        Column {
                            Spacer(Modifier.height(12.dp))
                            Surface(
                                color = HgDangerRose.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(13.dp),
                                border = BorderStroke(1.dp, HgDangerRose.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = errorMsg,
                                    color = Color(0xFFFDA4AF),
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(20.dp))

                    // Nút hành động chính: carbon1 Forged Carbon (.hg-btn-primary)
                    HgForgedPrimaryButton(
                        text = if (isRegisterMode) "Tạo tài khoản mới" else "Đăng nhập ngay",
                        onClick = { submitAuth() },
                        enabled = !busy,
                        busy = busy,
                        height = 52.dp,
                        cornerRadius = 16.dp,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(16.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        HorizontalDivider(modifier = Modifier.weight(1f), color = HgBorderSubtle)
                        Text(
                            text = "  hoặc tiếp tục với  ",
                            color = HgTextMuted,
                            fontSize = 12.sp
                        )
                        HorizontalDivider(modifier = Modifier.weight(1f), color = HgBorderSubtle)
                    }

                    Spacer(Modifier.height(16.dp))

                    // Nút Secondary: Kính khói trắng thuần (không dính vân carbon)
                    HgFrostedGlassSurface(
                        cornerRadius = 16.dp,
                        fillColor = Color(0x22FFFFFF),
                        onClick = if (!busy) onGoogleSignInClick else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(HgPearl),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "G",
                                    color = Color(0xFF0E1014),
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 14.sp
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "Đăng nhập bằng Google",
                                color = HgTextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
