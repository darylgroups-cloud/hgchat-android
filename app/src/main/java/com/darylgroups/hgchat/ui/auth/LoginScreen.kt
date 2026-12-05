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
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.shadow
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
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200),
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HgAmbientBgBrush)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Spacer(Modifier.height(8.dp))

            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(126.dp)
                        .scale(haloScale)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    HgPrimarySky.copy(alpha = 0.28f),
                                    HgGoldAccent.copy(alpha = 0.08f),
                                    Color.Transparent
                                )
                            )
                        )
                )
                Surface(
                    shape = RoundedCornerShape(30.dp),
                    color = HgSurfaceDark,
                    border = BorderStroke(1.5.dp, HgGoldBorderBrush),
                    modifier = Modifier
                        .size(92.dp)
                        .shadow(24.dp, RoundedCornerShape(30.dp), spotColor = HgPrimarySky)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.logo),
                        contentDescription = "HG CHAT Logo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(30.dp))
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            HgNeonText(
                text = "HG CHAT",
                fontSize = 29.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.2.sp
            )
            Spacer(Modifier.height(6.dp))
            Surface(
                color = HgAccentEmerald.copy(alpha = 0.12f),
                shape = CircleShape,
                border = BorderStroke(1.dp, HgAccentEmerald.copy(alpha = 0.3f))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = HgAccentEmerald,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Nhắn tin & Gọi Video mã hóa đầu cuối",
                        color = Color(0xFFA7F3D0),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            Surface(
                shape = RoundedCornerShape(30.dp),
                color = HgSurfaceDark,
                border = BorderStroke(1.dp, HgCardBorderBrush),
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(18.dp, RoundedCornerShape(30.dp), spotColor = Color.Black)
            ) {
                Column(
                    modifier = Modifier
                        .background(HgGlassTopBrush)
                        .padding(22.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(HgBgDark)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(false to "Đăng nhập", true to "Đăng ký").forEach { (regTab, label) ->
                            val selected = isRegisterMode == regTab
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) HgSurfaceElevated else Color.Transparent)
                                    .clickable {
                                        isRegisterMode = regTab
                                        localError = ""
                                    }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) HgPrimarySky else HgTextMuted,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(18.dp))

                    val fieldColors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = HgBgDark,
                        unfocusedContainerColor = HgBgDark,
                        focusedBorderColor = HgPrimarySky,
                        unfocusedBorderColor = HgBorderSubtle,
                        focusedLabelColor = HgPrimarySky,
                        unfocusedLabelColor = HgTextMuted
                    )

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
                                leadingIcon = { Icon(Icons.Rounded.Person, contentDescription = null, tint = HgPrimarySky) },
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
                        leadingIcon = { Icon(Icons.Rounded.Email, contentDescription = null, tint = HgPrimarySky) },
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
                        leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null, tint = HgPrimarySky) },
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
                                shape = RoundedCornerShape(12.dp),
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

                    Button(
                        onClick = { submitAuth() },
                        enabled = !busy,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = HgPrimaryDeep),
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(HgOutgoingBubbleBrush),
                            contentAlignment = Alignment.Center
                        ) {
                            if (busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text(
                                    text = if (isRegisterMode) "Tạo tài khoản mới" else "Đăng nhập ngay",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                    }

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

                    OutlinedButton(
                        onClick = onGoogleSignInClick,
                        enabled = !busy,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, HgBorderSubtle),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = HgSurfaceElevated,
                            contentColor = HgTextPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "G",
                                color = Color(0xFF0284C7),
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.sp
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Đăng nhập bằng Google",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
