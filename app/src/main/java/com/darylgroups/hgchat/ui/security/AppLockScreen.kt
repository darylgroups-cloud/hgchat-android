package com.darylgroups.hgchat.ui.security

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.darylgroups.hgchat.ui.components.HgCarbonMedallion
import com.darylgroups.hgchat.ui.components.HgForgedPrimaryButton
import com.darylgroups.hgchat.ui.components.HgLiquidSmokeBackground
import com.darylgroups.hgchat.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun AppLockScreen(
    expectedPin: String,
    biometricEnabled: Boolean,
    onUnlocked: () -> Unit,
    onDuressTriggered: () -> Unit = {}
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val windowInfo = LocalWindowInfo.current
    val scope = rememberCoroutineScope()

    val vaultHasPin = remember {
        com.darylgroups.hgchat.security.HgSecurityVault.migrateLegacyPinIfNeeded(context)
        com.darylgroups.hgchat.security.HgSecurityVault.hasPinLock(context)
    }
    val pinEnabled = expectedPin.length in 4..6 || vaultHasPin
    var enteredPin by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf("") }
    var isPromptActive by remember { mutableStateOf(false) }
    var userCancelledBio by remember { mutableStateOf(false) }
    val shakeOffset = remember { Animatable(0f) }

    val pulse = rememberInfiniteTransition(label = "lock_glow")
    val glowScale by pulse.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200),
            repeatMode = RepeatMode.Reverse
        ),
        label = "lock_scale"
    )

    fun triggerBiometric(manual: Boolean = false) {
        if (!biometricEnabled) return
        if (isPromptActive && !manual) return
        val bm = BiometricManager.from(context)
        val ok = bm.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK
        ) == BiometricManager.BIOMETRIC_SUCCESS
        if (!ok) {
            errorText = "Cảm biến vân tay chưa sẵn sàng trên thiết bị"
            return
        }
        val activity = context as? FragmentActivity ?: return
        if (activity.isFinishing || activity.isDestroyed) return

        isPromptActive = true
        if (manual) {
            userCancelledBio = false
            errorText = ""
        }

        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(context),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    isPromptActive = false
                    errorText = ""
                    onUnlocked()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    isPromptActive = false
                    if (errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON
                    ) {
                        userCancelledBio = true
                    } else if (errorCode == BiometricPrompt.ERROR_TIMEOUT) {
                        errorText = "Hết thời gian chờ vân tay. Chạm nút bên dưới để thử lại."
                    } else if (errorCode != BiometricPrompt.ERROR_CANCELED) {
                        errorText = errString.toString()
                    }
                }

                override fun onAuthenticationFailed() {
                    errorText = "Vân tay chưa khớp, vui lòng thử lại"
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Mở khóa HG CHAT")
            .setSubtitle("Xác thực vân tay hoặc khuôn mặt để tiếp tục")
            .setNegativeButtonText(if (pinEnabled) "Dùng mã PIN" else "Đóng")
            .build()
        try {
            prompt.authenticate(info)
        } catch (_: Exception) {
            isPromptActive = false
        }
    }

    LaunchedEffect(biometricEnabled, windowInfo.isWindowFocused) {
        if (biometricEnabled && windowInfo.isWindowFocused && !isPromptActive && !userCancelledBio) {
            delay(280L)
            if (windowInfo.isWindowFocused && !isPromptActive && !userCancelledBio) {
                triggerBiometric(manual = false)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                isPromptActive = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    HgLiquidSmokeBackground(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(114.dp)
                        .scale(glowScale)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(Color.White.copy(alpha = 0.18f), Color.Transparent)
                            )
                        )
                )
                HgCarbonMedallion(
                    size = 78.dp,
                    cornerRadius = 26.dp
                ) {
                    Icon(
                        Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = HgPearl,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("HG CHAT đang khóa", color = HgTextPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (pinEnabled) "Nhập mã PIN bảo vệ hoặc chạm vân tay" else "Chạm cảm biến vân tay để mở khóa",
                color = HgTextMuted,
                fontSize = 13.sp
            )

            if (errorText.isNotEmpty() && !pinEnabled) {
                Spacer(Modifier.height(10.dp))
                Text(errorText, color = HgDangerRose, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }

            if (pinEnabled) {
                Spacer(Modifier.height(22.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.offset { IntOffset(shakeOffset.value.roundToInt(), 0) }
                ) {
                    repeat(6) { index ->
                        val filled = index < enteredPin.length
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .then(
                                    if (filled) Modifier.shadow(8.dp, CircleShape, ambientColor = Color.White, spotColor = Color.White)
                                    else Modifier
                                )
                                .clip(CircleShape)
                                .background(if (filled) HgPearl else Color.White.copy(alpha = 0.12f))
                                .border(1.dp, if (filled) Color.White else Color.White.copy(alpha = 0.28f), CircleShape)
                        )
                    }
                }
                if (errorText.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(errorText, color = HgDangerRose, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(26.dp))
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("BIO", "0", "DEL")
                )
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    rows.forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            row.forEach { key ->
                                Surface(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        errorText = ""
                                        when (key) {
                                            "BIO" -> triggerBiometric(manual = true)
                                            "DEL" -> if (enteredPin.isNotEmpty()) enteredPin = enteredPin.dropLast(1)
                                            else -> if (enteredPin.length < 6) {
                                                val next = enteredPin + key
                                                enteredPin = next
                                                if (next.length in 4..6) {
                                                    val vaultRes = com.darylgroups.hgchat.security.HgSecurityVault.verifyPin(context, next)
                                                    if (vaultRes == com.darylgroups.hgchat.security.HgSecurityVault.PinVerifyResult.DURESS_TRIGGERED) {
                                                        onDuressTriggered()
                                                    } else if (vaultRes == com.darylgroups.hgchat.security.HgSecurityVault.PinVerifyResult.NORMAL_OK || (expectedPin.isNotEmpty() && next == expectedPin)) {
                                                        onUnlocked()
                                                    } else if (next.length == 6) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        errorText = "Mã PIN không chính xác"
                                                        enteredPin = ""
                                                        scope.launch {
                                                            listOf(-18f, 18f, -12f, 12f, -6f, 6f, 0f).forEach { target ->
                                                                shakeOffset.animateTo(target, tween(45))
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    color = HgGlassSmokeFill,
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, HgCardBorderBrush),
                                    shadowElevation = 8.dp,
                                    modifier = Modifier.size(72.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(HgGlassTopBrush)
                                    ) {
                                        when (key) {
                                            "BIO" -> Icon(
                                                Icons.Rounded.Fingerprint,
                                                contentDescription = "Vân tay",
                                                tint = if (biometricEnabled) HgPearl else HgTextMuted,
                                                modifier = Modifier.size(26.dp)
                                            )
                                            "DEL" -> Icon(
                                                Icons.AutoMirrored.Rounded.Backspace,
                                                contentDescription = "Xóa",
                                                tint = HgTextPrimary,
                                                modifier = Modifier.size(23.dp)
                                            )
                                            else -> Text(key, color = HgTextPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (biometricEnabled) {
                Spacer(Modifier.height(28.dp))
                HgForgedPrimaryButton(
                    text = "Mở khóa bằng vân tay",
                    leadingIcon = Icons.Rounded.Fingerprint,
                    onClick = { triggerBiometric(manual = true) },
                    height = 50.dp,
                    cornerRadius = 16.dp
                )
            }
        }
    }
}
