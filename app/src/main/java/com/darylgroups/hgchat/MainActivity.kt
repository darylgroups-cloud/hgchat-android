package com.darylgroups.hgchat

import com.darylgroups.hgchat.security.HgSecurityVault
import com.darylgroups.hgchat.security.HgSecurity2026Overlay
import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Rational
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.darylgroups.hgchat.bridge.HgWebBridge
import com.darylgroups.hgchat.call.CallHangupReceiver
import com.darylgroups.hgchat.call.HgCallForegroundService
import com.darylgroups.hgchat.crypto.HgZeroKnowledgeE2ee
import com.darylgroups.hgchat.data.api.HgApiClient
import com.darylgroups.hgchat.data.api.*
import com.darylgroups.hgchat.data.model.ChatSummary
import com.darylgroups.hgchat.data.ws.HgRealtimeBus
import com.darylgroups.hgchat.fcm.HgCallNotifier
import com.darylgroups.hgchat.security.EncryptedTokenStore
import com.darylgroups.hgchat.ui.auth.LoginScreen
import com.darylgroups.hgchat.ui.chat.ChatRoomScreen
import com.darylgroups.hgchat.ui.inbox.ChatListScreen
import com.darylgroups.hgchat.ui.security.AppLockScreen
import com.darylgroups.hgchat.ui.theme.*
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.json.JSONObject

private data class ActiveCallSession(
    val chatId: String,
    val video: Boolean,
    val callId: String = "",
    val autoAnswer: Boolean = false,
    val isGroup: Boolean = false
)

class MainActivity : AppCompatActivity() {

    companion object {
        @Volatile
        var isForeground: Boolean = false
        @Volatile var isAppInForeground: Boolean = false
    }

    private lateinit var tokenStore: EncryptedTokenStore
    private lateinit var bridge: HgWebBridge
    private lateinit var apiClient: HgApiClient

    private var activeCallWebView: WebView? = null
    private var pendingWebPermission: PermissionRequest? = null
    private var pendingCallLaunchState: ActiveCallSession? = null
    private var isInActiveCall = false
    private var isActiveVideoCall = false

    private var authTokenState by mutableStateOf("")
    private var currentUserIdState by mutableStateOf("")
    private var authBootingState by mutableStateOf(true)
    private var googleAuthBusyState by mutableStateOf(false)
    private var authErrorState by mutableStateOf("")
    data class IncomingCallPrompt(
        val chatId: String,
        val callId: String,
        val callerName: String,
        val video: Boolean,
        val isGroup: Boolean = false
    )

    private var activeCallState by mutableStateOf<ActiveCallSession?>(null)
    private var incomingCallPromptState by mutableStateOf<IncomingCallPrompt?>(null)

    private fun teardownActiveCallOverlay(clearNotifier: Boolean = true) {
        val prev = activeCallState
        isInActiveCall = false
        isActiveVideoCall = false
        activeCallState = null
        runCatching {
            activeCallWebView?.evaluateJavascript("window.__hgStopAllCallAudio && window.__hgStopAllCallAudio();", null)
            activeCallWebView?.stopLoading()
            activeCallWebView?.loadUrl("about:blank")
            activeCallWebView?.destroy()
        }
        activeCallWebView = null
        if (clearNotifier && prev != null) {
            HgCallNotifier.cancelCallNotification(applicationContext, prev.callId, prev.chatId)
        }
        updatePipParams()
    }

    private var fgCallReceiverRegistered = false
    private val fgCallReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            when (intent?.action) {
                HgCallNotifier.ACTION_SHOW_INCOMING_UI -> {
                    val cid = intent.getStringExtra("chatId").orEmpty()
                    val callId = intent.getStringExtra("callId").orEmpty()
                    val caller = intent.getStringExtra("callerName").orEmpty().ifEmpty { "Cuộc gọi đến HG CHAT" }
                    val isVid = intent.getBooleanExtra(
                        "incoming_video",
                        intent.getBooleanExtra("isVideo", intent.getBooleanExtra("video", false))
                    )
                    val isGrp = intent.getBooleanExtra("isGroup", intent.getBooleanExtra("is_group", false))
                    if (cid.isNotEmpty()) {
                        val existing = activeCallState
                        if (existing != null && !isInActiveCall && existing.callId != callId) {
                            teardownActiveCallOverlay(clearNotifier = false)
                        }
                        if (activeCallState == null) {
                            incomingCallPromptState = IncomingCallPrompt(cid, callId, caller, isVid, isGrp)
                        }
                    }
                }
                HgCallNotifier.ACTION_CLOSE_RING_UI -> {
                    try { activeCallWebView?.evaluateJavascript("window.__hgStopAllCallAudio && window.__hgStopAllCallAudio();", null) } catch (_: Exception) {}
                    incomingCallPromptState = null
                }
            }
        }
    }
    private var queuedIncomingCallState by mutableStateOf<ActiveCallSession?>(null)
    private var pendingOpenChatIdState by mutableStateOf("")

    private var activePermDialog: AlertDialog? = null
    private var snoozedPermThisSession = false
    private var runtimePromptedThisSession = false

    private val internalHangupReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == HgCallForegroundService.ACTION_NETWORK_CHANGED) {
                activeCallWebView?.evaluateJavascript(
                    "window.__hgForceReconnectSockets && window.__hgForceReconnectSockets();",
                    null
                )
                activeCallWebView?.postDelayed({
                    activeCallWebView?.evaluateJavascript(
                        "window.__hgTriggerIceRestart && window.__hgTriggerIceRestart();",
                        null
                    )
                }, 650L)
                return
            }
            activeCallWebView?.evaluateJavascript("window.__hgHangupCall && window.__hgHangupCall();", null)
            teardownActiveCallOverlay(clearNotifier = true)
        }
    }

    private val googleSignInLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(ApiException::class.java)
            val idToken = account?.idToken.orEmpty()
            if (idToken.isNotEmpty()) {
                googleAuthBusyState = true
                authErrorState = ""
                val cred = GoogleAuthProvider.getCredential(idToken, null)
                FirebaseAuth.getInstance().signInWithCredential(cred)
                    .addOnSuccessListener { authRes ->
                        val user = authRes.user
                        if (user != null) {
                            user.getIdToken(true).addOnSuccessListener { tokRes ->
                                val tok = tokRes.token.orEmpty()
                                applyAuthenticatedSession(tok, user.uid)
                                googleAuthBusyState = false
                            }.addOnFailureListener { e ->
                                authErrorState = e.localizedMessage ?: "Không lấy được token xác thực"
                                googleAuthBusyState = false
                            }
                        } else {
                            googleAuthBusyState = false
                        }
                    }
                    .addOnFailureListener { e ->
                        authErrorState = e.localizedMessage ?: "Đăng nhập Google thất bại"
                        googleAuthBusyState = false
                    }
            } else {
                authErrorState = "Không lấy được mã xác thực Google"
            }
        } catch (e: ApiException) {
            if (e.statusCode != 12501) {
                authErrorState = "Lỗi Google Sign-In (${e.statusCode})"
            }
        } catch (e: Exception) {
            authErrorState = e.localizedMessage ?: "Đăng nhập Google thất bại"
        }
    }

    private val runtimePermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        pendingWebPermission?.let { req ->
            req.grant(req.resources)
            pendingWebPermission = null
        }
        pendingCallLaunchState?.let { queued ->
            pendingCallLaunchState = null
            launchCallWithFreshToken(queued)
        }
        enforceCriticalPermissions(force = false)
    }

    private fun applyAuthenticatedSession(tok: String, uid: String) {
        if (tok.isNotEmpty()) {
            tokenStore.saveAuthToken(tok)
            bridge.setAuthToken(tok)
            bridge.syncFcmTokenToServer()
        }
        authTokenState = tok
        currentUserIdState = uid
        authErrorState = ""
    }

    private fun requestAndStartCall(session: ActiveCallSession) {
        incomingCallPromptState = null
        val existing = activeCallState
        if (existing != null && (!isInActiveCall || existing.callId != session.callId)) {
            teardownActiveCallOverlay(clearNotifier = false)
        }
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (session.video && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (needed.isEmpty()) {
            launchCallWithFreshToken(session)
        } else {
            pendingCallLaunchState = session
            runtimePermLauncher.launch(needed.toTypedArray())
        }
    }

    private fun launchCallWithFreshToken(session: ActiveCallSession) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user != null) {
            user.getIdToken(false)
                .addOnSuccessListener { res ->
                    val fresh = res.token.orEmpty()
                    if (fresh.isNotEmpty()) {
                        applyAuthenticatedSession(fresh, user.uid)
                    }
                    activeCallState = session
                }
                .addOnFailureListener {
                    activeCallState = session
                }
        } else {
            activeCallState = session
        }
    }

    private fun launchNativeGoogleSignIn() {
        val resId = resources.getIdentifier("default_web_client_id", "string", packageName)
        val webClientId = if (resId != 0) getString(resId) else ""
        if (webClientId.isBlank()) {
            authErrorState = "Thiếu cấu hình default_web_client_id trong google-services.json"
            return
        }
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(webClientId)
            .requestEmail()
            .build()
        val client = GoogleSignIn.getClient(this, gso)
        client.signOut().addOnCompleteListener {
            googleSignInLauncher.launch(client.signInIntent)
        }
    }

    private fun enableLockscreenCallDisplay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HgSecurityVault.applyWindowSecurity(this)
        if (!fgCallReceiverRegistered) {
            val f = IntentFilter().apply {
                addAction(HgCallNotifier.ACTION_SHOW_INCOMING_UI)
                addAction(HgCallNotifier.ACTION_CLOSE_RING_UI)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(fgCallReceiver, f, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(fgCallReceiver, f)
            }
            fgCallReceiverRegistered = true
        }

        val darkBg = AndroidColor.parseColor("#060B19")
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = AndroidColor.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = darkBg
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        tokenStore = EncryptedTokenStore(applicationContext)
        HgSecurityVault.migrateLegacyPinIfNeeded(applicationContext)
        tokenStore.getOrCreateDeviceId()
        apiClient = HgApiClient(tokenStore)
        bridge = HgWebBridge(
            context = applicationContext,
            store = tokenStore,
            onRequestPermissions = { runOnUiThread { requestAllNativePermissions() } },
            onKeepScreenOn = { keepOn ->
                runOnUiThread {
                    if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            },
            onHaptic = { style ->
                runOnUiThread {
                    val flag = when (style) {
                        1 -> HapticFeedbackConstants.LONG_PRESS
                        2 -> HapticFeedbackConstants.VIRTUAL_KEY
                        else -> HapticFeedbackConstants.KEYBOARD_TAP
                    }
                    window.decorView.performHapticFeedback(flag)
                }
            },
            onGoogleSignIn = { runOnUiThread { launchNativeGoogleSignIn() } },
            onCallStateChanged = { active, video ->
                runOnUiThread {
                    isInActiveCall = active
                    isActiveVideoCall = active && video
                    if (!active) {
                        val closing = activeCallState
                        if (closing != null) {
                            HgCallNotifier.cancelCallNotification(applicationContext, closing.callId, closing.chatId)
                        }
                        Handler(Looper.getMainLooper()).postDelayed({
                            if (!isInActiveCall && activeCallState?.callId == closing?.callId) {
                                teardownActiveCallOverlay(clearNotifier = false)
                            }
                        }, 180L)
                    }
                    updatePipParams()
                }
            },
            onRequestPip = {
                runOnUiThread { enterCallPipMode() }
            }
        )

        FirebaseMessaging.getInstance().token.addOnSuccessListener { fcmToken ->
            if (!fcmToken.isNullOrBlank()) {
                tokenStore.saveFcmToken(fcmToken)
                bridge.syncFcmTokenToServer()
            }
        }

        val hangupFilter = IntentFilter("com.darylgroups.hgchat.INTERNAL_WEB_HANGUP").apply {
            addAction(HgCallForegroundService.ACTION_NETWORK_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(internalHangupReceiver, hangupFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(internalHangupReceiver, hangupFilter)
        }

        handleIncomingIntent(intent)
        requestAllNativePermissions()

        setContent {
            androidx.compose.foundation.layout.Box(modifier = androidx.compose.ui.Modifier.fillMaxSize()) {
                HgChatTheme {
                    val vaultHasPin = remember { HgSecurityVault.hasPinLock(applicationContext) }
                    val bioEnabled = remember { tokenStore.isBiometricLockEnabled() }
                    var appUnlocked by remember {
                        mutableStateOf((!vaultHasPin || HgSecurityVault.isSessionUnlocked) && !bioEnabled)
                    }
                    val bypassLockForCall = activeCallState != null || queuedIncomingCallState != null || incomingCallPromptState != null
                    if (!appUnlocked && !bypassLockForCall) {
                        AppLockScreen(
                            expectedPin = "",
                            biometricEnabled = bioEnabled,
                            onUnlocked = {
                                HgSecurityVault.isSessionUnlocked = true
                                appUnlocked = true
                            },
                            onDuressTriggered = {
                                HgSecurityVault.executePanicWipe(this@MainActivity, activeCallWebView)
                            }
                        )
                    } else {
                        // ForegroundIncomingCallDialog
                        val fgPrompt = incomingCallPromptState
                        if (fgPrompt != null && activeCallState == null) {
                            androidx.compose.ui.window.Dialog(
                                onDismissRequest = { },
                                properties = androidx.compose.ui.window.DialogProperties(
                                    usePlatformDefaultWidth = false,
                                    dismissOnBackPress = false,
                                    dismissOnClickOutside = false
                                )
                            ) {
                                androidx.compose.foundation.layout.Box(
                                    modifier = androidx.compose.ui.Modifier
                                        .fillMaxSize()
                                        .background(androidx.compose.ui.graphics.Color(0xFA020617)),
                                    contentAlignment = androidx.compose.ui.Alignment.Center
                                ) {
                                    androidx.compose.foundation.layout.Column(
                                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
                                        modifier = androidx.compose.ui.Modifier.padding(24.dp)
                                    ) {
                                        androidx.compose.material3.Surface(
                                            shape = androidx.compose.foundation.shape.CircleShape,
                                            color = androidx.compose.ui.graphics.Color(0xFF0F172A),
                                            border = androidx.compose.foundation.BorderStroke(2.dp, androidx.compose.ui.graphics.Color(0xFF38BDF8)),
                                            modifier = androidx.compose.ui.Modifier.size(112.dp)
                                        ) {
                                            androidx.compose.foundation.layout.Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                                                androidx.compose.material3.Text(
                                                    text = fgPrompt.callerName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H",
                                                    color = androidx.compose.ui.graphics.Color.White,
                                                    fontSize = 40.sp,
                                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                                )
                                            }
                                        }
                                        androidx.compose.material3.Text(
                                            text = fgPrompt.callerName,
                                            color = androidx.compose.ui.graphics.Color.White,
                                            fontSize = 26.sp,
                                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                        )
                                        androidx.compose.material3.Text(
                                            text = if (fgPrompt.video) "Cuộc gọi video đến..." else "Cuộc gọi thoại đến...",
                                            color = androidx.compose.ui.graphics.Color(0xFF38BDF8),
                                            fontSize = 16.sp
                                        )
                                        androidx.compose.foundation.layout.Row(
                                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(44.dp),
                                            modifier = androidx.compose.ui.Modifier.padding(top = 32.dp)
                                        ) {
                                            androidx.compose.material3.Surface(
                                                onClick = {
                                                    val p = fgPrompt
                                                    incomingCallPromptState = null
                                                    HgCallNotifier.cancelCall(this@MainActivity, p.chatId, p.callId, markMissed = false)
                                                    HgWebBridge(this@MainActivity, tokenStore).notifyCallDeclined(p.chatId, p.callId)
                                                },
                                                shape = androidx.compose.foundation.shape.CircleShape,
                                                color = androidx.compose.ui.graphics.Color(0xFFE11D48),
                                                modifier = androidx.compose.ui.Modifier.size(74.dp)
                                            ) {
                                                androidx.compose.foundation.layout.Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                                                    androidx.compose.material3.Text("✕", color = androidx.compose.ui.graphics.Color.White, fontSize = 28.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                                                }
                                            }
                                            androidx.compose.material3.Surface(
                                                onClick = {
                                                    val p = fgPrompt
                                                    incomingCallPromptState = null
                                                    HgCallNotifier.markCallAnswered(this@MainActivity, p.chatId, p.callId)
                                                    requestAndStartCall(
                                                        ActiveCallSession(
                                                            chatId = p.chatId,
                                                            video = p.video,
                                                            callId = p.callId,
                                                            autoAnswer = true,
                                                            isGroup = p.isGroup
                                                        )
                                                    )
                                                },
                                                shape = androidx.compose.foundation.shape.CircleShape,
                                                color = androidx.compose.ui.graphics.Color(0xFF10B981),
                                                modifier = androidx.compose.ui.Modifier.size(74.dp)
                                            ) {
                                                androidx.compose.foundation.layout.Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                                                    androidx.compose.material3.Text("✓", color = androidx.compose.ui.graphics.Color.White, fontSize = 28.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        var selectedChat by remember { mutableStateOf<ChatSummary?>(null) }
                        val scope = rememberCoroutineScope()

                        LaunchedEffect(Unit) {
                            val cachedTok = tokenStore.getAuthToken()
                            val user = FirebaseAuth.getInstance().currentUser
                            if (user != null && cachedTok.isNotEmpty()) {
                                applyAuthenticatedSession(cachedTok, user.uid)
                                authBootingState = false
                            } else if (user != null) {
                                try {
                                    val tok = user.getIdToken(false).await().token.orEmpty()
                                    if (tok.isNotEmpty()) {
                                        applyAuthenticatedSession(tok, user.uid)
                                    }
                                    apiClient.claimSession()
                                } catch (_: Exception) {}
                                authBootingState = false
                            } else {
                                if (cachedTok.isNotEmpty()) {
                                    applyAuthenticatedSession(cachedTok, "")
                                }
                                authBootingState = false
                            }
                        }

                        LaunchedEffect(authBootingState, authTokenState, queuedIncomingCallState) {
                            val queued = queuedIncomingCallState
                            if (!authBootingState && queued != null && authTokenState.isNotEmpty()) {
                                queuedIncomingCallState = null
                                requestAndStartCall(queued)
                            }
                        }

                        LaunchedEffect(pendingOpenChatIdState, authTokenState) {
                            val targetId = pendingOpenChatIdState
                            if (targetId.isNotEmpty() && authTokenState.isNotEmpty()) {
                                pendingOpenChatIdState = ""
                                scope.launch {
                                    val list = apiClient.fetchChats()
                                    list.find { it.id == targetId }?.let { selectedChat = it }
                                }
                            }
                        }

                        LaunchedEffect(Unit) {
                            HgRealtimeBus.sessionKickedFlow.collect { kickMsg ->
                                if (authTokenState.isNotEmpty() || FirebaseAuth.getInstance().currentUser != null) {
                                    teardownActiveCallOverlay(clearNotifier = true)
                                    incomingCallPromptState = null
                                    tokenStore.clearSessionCache()
                                    HgZeroKnowledgeE2ee.clearMemoryCache()
                                    com.darylgroups.hgchat.data.ws.HgOfflineOutboxStore.clearAll()
                                    apiClient.clearE2eeSessionState()
                                    bridge.onLogout()
                                    FirebaseAuth.getInstance().signOut()
                                    authTokenState = ""
                                    currentUserIdState = ""
                                    selectedChat = null
                                    authErrorState = kickMsg
                                }
                            }
                        }

                        // main-inbox-call-socket
                        LaunchedEffect(authTokenState) {
                            if (authTokenState.isEmpty()) {
                                HgRealtimeBus.setInboxConnected(false)
                                return@LaunchedEffect
                            }
                            val sock = apiClient.openInboxSocket(
                                onState = { connected -> HgRealtimeBus.setInboxConnected(connected) },
                                onPacket = { pkt ->
                                    HgRealtimeBus.emitInboxPacket(pkt)
                                    val ev = pkt.optString("event").ifBlank { pkt.optString("type") }
                                    if (ev == "session_kicked") {
                                        val myDev = tokenStore.getOrCreateDeviceId()
                                        val revDev = pkt.optString("revoked_device_id")
                                        val actDev = pkt.optString("active_device_id")
                                        val kicked = when {
                                            revDev.isNotBlank() -> revDev == myDev
                                            actDev.isNotBlank() -> actDev != myDev
                                            else -> true
                                        }
                                        if (kicked) {
                                            HgRealtimeBus.emitSessionKicked()
                                            return@openInboxSocket
                                        }
                                    }
                                    val cid = pkt.optString("chat_id", pkt.optString("chatId"))
                                    if (ev == "e2ee_key_rotation" && cid.isNotEmpty()) {
                                        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                                            apiClient.rotateChatE2eeKey(cid)
                                        }
                                    } else if (ev == "e2ee_key_request" && cid.isNotEmpty() && pkt.optString("sender_id") != currentUserIdState) {
                                        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                                            apiClient.ensureChatE2eeReady(cid, forceResync = true)
                                        }
                                    }
                                    if (cid.isNotEmpty()) {
                                        HgRealtimeBus.notifyChatUpdated(cid)
                                    }
                                    val callId = pkt.optString("call_id", pkt.optString("callId"))
                                    val senderId = pkt.optString("sender_id", pkt.optString("user_id"))
                                    val sender = pkt.optString("sender_name", pkt.optString("callerName"))
                                        .ifBlank { "Cuộc gọi đến HG CHAT" }
                                    val videoRaw = pkt.opt("video") ?: pkt.opt("isVideo")
                                    val isVid = videoRaw == true ||
                                            videoRaw?.toString() == "1" ||
                                            videoRaw?.toString()?.equals("true", ignoreCase = true) == true
                                    val grpRaw = pkt.opt("is_group") ?: pkt.opt("isGroup")
                                    val chatTypeRaw = pkt.optString("chat_type", pkt.optString("chatType", ""))
                                    val isGrp = grpRaw == true ||
                                            grpRaw?.toString() == "1" ||
                                            grpRaw?.toString()?.equals("true", ignoreCase = true) == true ||
                                            (chatTypeRaw.isNotEmpty() && chatTypeRaw != "direct")
                                    if (ev == "incoming_call" && cid.isNotEmpty() && senderId != currentUserIdState) {
                                        val existingCall = activeCallState
                                        if (existingCall != null && !isInActiveCall && existingCall.callId != callId) {
                                            teardownActiveCallOverlay(clearNotifier = false)
                                        }
                                        if (activeCallState == null) {
                                            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                                            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                                            val screenUnlocked = pm.isInteractive && !km.isKeyguardLocked
                                            if (isForeground && screenUnlocked) {
                                                if (HgCallNotifier.registerForegroundIncomingCall(this@MainActivity, cid, callId)) {
                                                    incomingCallPromptState = IncomingCallPrompt(cid, callId, sender, isVid, isGrp)
                                                }
                                            } else {
                                                HgCallNotifier.showIncomingCall(this@MainActivity, cid, callId, sender, isVid, isGrp)
                                            }
                                        }
                                    } else if (ev == "call_ended" || ev == "call_declined" || ev == "call_busy") {
                                        val cur = incomingCallPromptState
                                        val activeCall = activeCallState
                                        val isGroupEvt = isGrp ||
                                                (cur != null && cur.chatId == cid && cur.isGroup) ||
                                                (activeCall != null && activeCall.chatId == cid && activeCall.isGroup)
                                        if (isGroupEvt && (ev == "call_declined" || ev == "call_busy")) {
                                            // Giữ chuông và phòng nhóm cho thành viên khác khi 1 người từ chối/bận
                                        } else {
                                            val matchesPrompt = cur != null &&
                                                    (cid.isEmpty() || cur.chatId == cid) &&
                                                    (callId.isEmpty() || cur.callId.isEmpty() || cur.callId == callId)
                                            val matchesActive = activeCall != null &&
                                                    (cid.isEmpty() || activeCall.chatId == cid) &&
                                                    (callId.isEmpty() || activeCall.callId.isEmpty() || activeCall.callId == callId)
                                            if (matchesPrompt) {
                                                incomingCallPromptState = null
                                            }
                                            if (matchesPrompt || matchesActive || (cur == null && activeCall == null)) {
                                                if (cid.isNotEmpty() || callId.isNotEmpty()) {
                                                    HgCallNotifier.cancelCall(this@MainActivity, cid, callId, markMissed = false)
                                                }
                                            }
                                            if (matchesActive && activeCall != null) {
                                                activeCallWebView?.evaluateJavascript("window.__hgHangupCall && window.__hgHangupCall()", null)
                                                Handler(Looper.getMainLooper()).postDelayed({
                                                    if (activeCallState?.callId == activeCall.callId && activeCallState?.chatId == activeCall.chatId) {
                                                        teardownActiveCallOverlay(clearNotifier = false)
                                                    }
                                                }, 250L)
                                            }
                                        }
                                    }
                                }
                            )
                            sock.connect()
                            try {
                                kotlinx.coroutines.awaitCancellation()
                            } finally {
                                sock.close()
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(HgBgDark)
                        ) {
                            Crossfade(
                                targetState = Triple(authBootingState, authTokenState.isNotEmpty(), selectedChat),
                                label = "hg_root_nav"
                            ) { (booting, loggedIn, openChat) ->
                                when {
                                    booting -> {
                                        NativeSplashScreen()
                                    }
                                    !loggedIn -> {
                                        LoginScreen(
                                            externalBusy = googleAuthBusyState,
                                            externalError = authErrorState,
                                            onGoogleSignInClick = { launchNativeGoogleSignIn() },
                                            onAuthenticated = { tok, uid ->
                                                applyAuthenticatedSession(tok, uid)
                                                scope.launch { apiClient.claimSession() }
                                            }
                                        )
                                    }
                                    openChat != null -> {
                                        ChatRoomScreen(
                                            chat = openChat,
                                            currentUserId = currentUserIdState,
                                            apiClient = apiClient,
                                            onBack = { selectedChat = null },
                                            onStartCall = { chatId, video ->
                                                requestAndStartCall(
                                                    ActiveCallSession(
                                                        chatId = chatId,
                                                        video = video,
                                                        callId = "call_${System.currentTimeMillis()}_${(1000..9999).random()}",
                                                        autoAnswer = false,
                                                        isGroup = openChat.isGroup
                                                    )
                                                )
                                            }
                                        )
                                    }
                                    else -> {
                                        ChatListScreen(
                                            apiClient = apiClient,
                                            onOpenChat = { chat -> selectedChat = chat },
                                            onStartCall = { chatId, video ->
                                                val generatedCallId = "call_${System.currentTimeMillis()}_${(1000..9999).random()}"
                                                requestAndStartCall(
                                                    ActiveCallSession(
                                                        chatId = chatId,
                                                        callId = generatedCallId,
                                                        video = video,
                                                        autoAnswer = false
                                                    )
                                                )
                                            },
                                            onRequestPermissions = { requestAllNativePermissions() },
                                            onLogout = {
                                                scope.launch {
                                                    kotlinx.coroutines.withTimeoutOrNull(2500L) {
                                                        apiClient.logoutSession()
                                                    }
                                                    tokenStore.clearSessionCache()
                                                    HgZeroKnowledgeE2ee.clearMemoryCache()
                                                    com.darylgroups.hgchat.data.ws.HgOfflineOutboxStore.clearAll()
                                                    apiClient.clearE2eeSessionState()
                                                    bridge.onLogout()
                                                    FirebaseAuth.getInstance().signOut()
                                                    authTokenState = ""
                                                    currentUserIdState = ""
                                                    selectedChat = null
                                                }
                                            }
                                        )
                                    }
                                }
                            }

                            activeCallState?.let { callSession ->
                                NativeWebRtcCallOverlay(
                                    session = callSession,
                                    authToken = authTokenState,
                                    deviceId = tokenStore.getOrCreateDeviceId(),
                                    fcmToken = tokenStore.getFcmToken(),
                                    bridge = bridge,
                                    onWebViewReady = { wv -> activeCallWebView = wv },
                                    onRequestMediaPerms = { req ->
                                        pendingWebPermission?.deny()
                                        pendingWebPermission = req
                                        runtimePermLauncher.launch(
                                            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
                                        )
                                    },
                                    onClose = {
                                        teardownActiveCallOverlay(clearNotifier = true)
                                    }
                                )
                            }
                        }
                    }
                }

                HgSecurity2026Overlay(activity = this@MainActivity, webViewProvider = { activeCallWebView })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        HgSecurityVault.applyWindowSecurity(this)
        isForeground = true
        isAppInForeground = true
        activeCallWebView?.onResume()
        if (authTokenState.isNotEmpty()) {
            bridge.syncFcmTokenToServer()
        }
        if (authTokenState.isNotEmpty() && FirebaseAuth.getInstance().currentUser != null) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                runCatching { apiClient.claimSession() }
            }
        }
        if (!snoozedPermThisSession) {
            Handler(Looper.getMainLooper()).postDelayed({
                if (!isFinishing && !isDestroyed) {
                    enforceCriticalPermissions(force = false)
                }
            }, 350L)
        }
    }

    override fun onPause() {
        isForeground = false
        isAppInForeground = false
        super.onPause()
        if (isInActiveCall) {
            activeCallWebView?.onResume()
            activeCallWebView?.resumeTimers()
        }
    }

    override fun onStop() {
        isForeground = false
        isAppInForeground = false
        super.onStop()
        if (isInActiveCall) {
            activeCallWebView?.onResume()
            activeCallWebView?.resumeTimers()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        enableLockscreenCallDisplay()
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val cancelId = intent?.getIntExtra("cancel_notif_id", 0) ?: 0
        if (cancelId != 0) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(cancelId)
        }
        val chatId = extractIncomingChatId(intent)
        val callId = (intent?.getStringExtra("incoming_call_id") ?: intent?.getStringExtra("callId") ?: "").trim()
        if (chatId.isNotEmpty()) {
            HgCallNotifier.markCallAnswered(this, chatId, callId)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                    if (km.isKeyguardLocked) km.requestDismissKeyguard(this, null)
                } catch (_: Exception) {
                }
            }
            val isVideo = intent?.getBooleanExtra("incoming_video", intent.getBooleanExtra("isVideo", intent.getBooleanExtra("video", false))) == true
            val isGroup = intent?.getBooleanExtra("isGroup", intent.getBooleanExtra("is_group", false)) == true
            val incomingSession = ActiveCallSession(
                chatId = chatId,
                video = isVideo,
                callId = callId,
                autoAnswer = true,
                isGroup = isGroup
            )
            if (!authBootingState && authTokenState.isNotEmpty()) {
                requestAndStartCall(incomingSession)
            } else {
                queuedIncomingCallState = incomingSession
            }
            intent?.removeExtra("incoming_chat_id")
            intent?.removeExtra("chatId")
            return
        }
        val openChat = intent?.getStringExtra("open_chat_id").orEmpty()
        if (openChat.isNotEmpty()) {
            pendingOpenChatIdState = openChat
        }
    }

    private fun extractIncomingChatId(intent: Intent?): String {
        val direct = intent?.getStringExtra("incoming_chat_id")
            ?: intent?.getStringExtra("chatId")
            ?: ""
        if (direct.isNotBlank()) return direct.trim()
        val path = intent?.data?.path.orEmpty()
        if (path.startsWith("/call/")) {
            return path.removePrefix("/call/").trim()
        }
        return ""
    }

    private fun buildPipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(9, 16))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(isInActiveCall && isActiveVideoCall)
            builder.setSeamlessResizeEnabled(true)
        }
        try {
            val hangupIntent = Intent(this, CallHangupReceiver::class.java).apply {
                action = CallHangupReceiver.ACTION_HANGUP_ACTIVE_CALL
            }
            val pi = PendingIntent.getBroadcast(
                this, 9199, hangupIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val icon = Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel)
            builder.setActions(listOf(RemoteAction(icon, "Kết thúc", "Kết thúc cuộc gọi", pi)))
        } catch (_: Exception) {
        }
        return builder.build()
    }

    private fun updatePipParams() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            try {
                buildPipParams()?.let { setPictureInPictureParams(it) }
            } catch (_: Exception) {
            }
        }
    }

    private fun enterCallPipMode() {
        if (!isInActiveCall || !isActiveVideoCall) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            try {
                if (!isInPictureInPictureMode) {
                    buildPipParams()?.let { enterPictureInPictureMode(it) }
                }
            } catch (_: Exception) {
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isInActiveCall && isActiveVideoCall) {
            enterCallPipMode()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        activeCallWebView?.let { wv ->
            wv.onResume()
            wv.resumeTimers()
            val js = """
                (function() {
                    window.__HG_IS_PIP__ = $isInPictureInPictureMode;
                    document.documentElement.classList.toggle('hg-pip-mode', $isInPictureInPictureMode);
                    window.dispatchEvent(new CustomEvent('hg-pip-mode', { detail: { pip: $isInPictureInPictureMode } }));
                })();
            """.trimIndent()
            wv.evaluateJavascript(js, null)
        }
    }

    override fun onDestroy() {
        isForeground = false
        if (fgCallReceiverRegistered) {
            runCatching { unregisterReceiver(fgCallReceiver) }
            fgCallReceiverRegistered = false
        }
        try {
            unregisterReceiver(internalHangupReceiver)
        } catch (_: Exception) {
        }
        activeCallWebView?.destroy()
        activeCallWebView = null
        HgCallForegroundService.stop(applicationContext)
        super.onDestroy()
    }

    private fun getMissingRuntimePermissions(): List<String> {
        val missing = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return missing
    }

    private fun showBlockingPermDialog(title: String, message: String, onOpenSettings: () -> Unit) {
        if (isFinishing || isDestroyed) return
        if (activePermDialog?.isShowing == true) return
        activePermDialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton("Cấp quyền ngay") { d, _ ->
                d.dismiss()
                activePermDialog = null
                snoozedPermThisSession = false
                onOpenSettings()
            }
            .setNegativeButton("Để sau") { d, _ ->
                d.dismiss()
                activePermDialog = null
                snoozedPermThisSession = true
            }
            .show()
    }

    private fun enforceCriticalPermissions(force: Boolean) {
        if (force) {
            snoozedPermThisSession = false
            runtimePromptedThisSession = false
        }
        if (snoozedPermThisSession && !force) return
        if (activePermDialog?.isShowing == true) return

        val missingRuntime = getMissingRuntimePermissions()
        if (missingRuntime.isNotEmpty()) {
            if (!runtimePromptedThisSession) {
                runtimePromptedThisSession = true
                runtimePermLauncher.launch(missingRuntime.toTypedArray())
            } else {
                val labels = missingRuntime.map {
                    when (it) {
                        Manifest.permission.CAMERA -> "Camera"
                        Manifest.permission.RECORD_AUDIO -> "Micro"
                        else -> "Thông báo"
                    }
                }.joinToString(", ")
                showBlockingPermDialog(
                    "Thiếu quyền thiết bị ($labels)",
                    "HG CHAT cần quyền $labels để gọi thoại, gọi video và đổ chuông khi có cuộc gọi đến."
                ) { bridge.openAppDetailsSettings() }
            }
            return
        }

        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            showBlockingPermDialog(
                "Thông báo HG CHAT đang bị tắt",
                "Bạn cần bật cho phép Thông báo để nhận cuộc gọi đến và tin nhắn khi thoát ứng dụng."
            ) { bridge.openAppNotificationSettings() }
            return
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !nm.canUseFullScreenIntent()) {
            showBlockingPermDialog(
                "Bật thông báo toàn màn hình",
                "Cấp quyền Thông báo toàn màn hình để cuộc gọi HG CHAT tự bật sáng màn hình khi khóa máy."
            ) { bridge.openFullScreenCallSettings() }
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            showBlockingPermDialog(
                "Bật hiển thị trên ứng dụng khác",
                "Cấp quyền Hiển thị trên ứng dụng khác để màn hình cuộc gọi đến nổi lên khi ở ngoài ứng dụng."
            ) { bridge.openOverlaySettings() }
            return
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            showBlockingPermDialog(
                "Tắt giới hạn pin chạy ngầm",
                "Chọn Cho phép không hạn chế pin để Android không ngắt kết nối cuộc gọi đến."
            ) { bridge.openBatteryOptimizationSettings() }
        }
    }

    private fun requestAllNativePermissions() {
        enforceCriticalPermissions(force = true)
    }
}

@Composable
private fun NativeSplashScreen() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HgBgDark),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = HgSurfaceDark,
            border = BorderStroke(1.5.dp, HgPrimarySky.copy(alpha = 0.45f)),
            modifier = Modifier.size(92.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.logo),
                contentDescription = "HG CHAT",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(26.dp))
            )
        }
        Spacer(Modifier.height(18.dp))
        Text("HG CHAT", color = HgTextPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(4.dp))
        Text("Kết nối bảo mật đầu cuối", color = HgTextMuted, fontSize = 13.sp)
        Spacer(Modifier.height(24.dp))
        CircularProgressIndicator(
            color = HgPrimarySky,
            strokeWidth = 2.5.dp,
            modifier = Modifier.size(24.dp)
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun NativeWebRtcCallOverlay(
    session: ActiveCallSession,
    authToken: String,
    deviceId: String,
    fcmToken: String,
    bridge: HgWebBridge,
    onWebViewReady: (WebView) -> Unit,
    onRequestMediaPerms: (PermissionRequest) -> Unit,
    onClose: () -> Unit
) {
    val v = if (session.video) "1" else "0"
    val ans = if (session.autoAnswer) "&ans=1" else ""
    val cid = if (session.callId.isNotEmpty()) "&cid=${session.callId}" else ""
    val outParam = if (!session.autoAnswer) "&out=1" else ""
    val grpParam = if (session.isGroup) "&g=1" else ""
    val callUrl = "${BuildConfig.BASE_URL}/call/${session.chatId}?v=$v$ans$cid$outParam$grpParam"
    var overlayWebView by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(session.chatId, session.callId) {
        onDispose {
            runCatching {
                overlayWebView?.evaluateJavascript("window.__hgStopAllCallAudio && window.__hgStopAllCallAudio();", null)
                overlayWebView?.stopLoading()
                overlayWebView?.loadUrl("about:blank")
                overlayWebView?.destroy()
            }
            overlayWebView = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HgBgDark)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(AndroidColor.parseColor("#060B19"))
                    keepScreenOn = true
                    setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
                    val cleanUa = settings.userAgentString.replace("; wv", "")
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        userAgentString = "$cleanUa HGChatAndroid/${BuildConfig.VERSION_NAME}"
                    }
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    addJavascriptInterface(bridge, "HgAndroid")

                    val safeTok = JSONObject.quote(authToken)
                    val safeDev = JSONObject.quote(deviceId)
                    val safeFcm = JSONObject.quote(fcmToken)
                    val safeChat = JSONObject.quote(session.chatId)
                    val safeCall = JSONObject.quote(session.callId)
                    val safeCallUrl = JSONObject.quote(callUrl)

                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            if (url == null || !url.contains("/call/")) return
                            val js = """
                                (function(){
                                    window.__IS_HG_ANDROID__ = true;
                                    window.__HG_FCM_TOKEN__ = $safeFcm;
                                    try {
                                        if ($safeTok) {
                                            window.__HG_NATIVE_TOKEN__ = $safeTok;
                                            localStorage.setItem('hg_token', $safeTok);
                                            if ($safeDev) {
                                                localStorage.setItem('hg_session_id', $safeDev);
                                                localStorage.setItem('rg_device_id', $safeDev);
                                            }
                                            window.dispatchEvent(new Event('hg-native-token-ready'));
                                        }
                                        if ($safeDev) localStorage.setItem('hg_device_id', $safeDev);
                                    } catch(e) {}
                                    if ($safeTok) {
                                        window.HgAndroid && window.HgAndroid.setAuthToken($safeTok);
                                    }
                                    if (${session.autoAnswer} && typeof window.__hgAcceptCall === 'function') {
                                        window.__hgAcceptCall($safeChat, ${session.video}, $safeCall);
                                    }
                                    if (!window.__hgNativeCallTheme) {
                                        window.__hgNativeCallTheme = true;
                                        var st = document.createElement('style');
                                        st.id = 'hg-native-call-theme';
                                        st.textContent = [
                                          'html,body,#root{background:#050912!important;}',
                                          '.fixed.inset-0{background:#050912!important;}',
                                          '[class*="bg-\\[\\#020617\\]"],[class*="bg-[#020617]"]{background-color:#050912!important;}',
                                          '[class*="bg-slate-950"]{background-color:rgba(5,9,18,0.92)!important;}',
                                          '.absolute.top-0{backdrop-filter:blur(12px);-webkit-backdrop-filter:blur(12px);}',
                                          '.absolute.bottom-0{backdrop-filter:blur(14px);-webkit-backdrop-filter:blur(14px);}',
                                          'button{border-radius:16px!important;transition:transform .15s ease,opacity .15s ease;}',
                                          'button:active{transform:scale(0.96);opacity:0.92;}',
                                          'button[class*="rounded-full"]{border-radius:9999px!important;}',
                                          'button[class*="bg-rose"],button[class*="bg-emerald"]{box-shadow:0 8px 24px -6px rgba(0,0,0,0.45)!important;}',
                                          'video{background:#0A1220!important;border-radius:0!important;}',
                                          'video[class*="object-"]{border-radius:0!important;}',
                                          'video[muted],video[class*="absolute"]{border-radius:14px!important;border:1px solid rgba(56,189,248,0.28)!important;box-shadow:0 8px 28px -8px rgba(0,0,0,0.55)!important;}',
                                          '.ai-neon-pill{border-radius:9999px!important;}',
                                          '.ai-neon-text{-webkit-background-clip:text!important;background-clip:text!important;}',
                                          '[class*="bg-amber-500"]{border-radius:9999px!important;}',
                                          '::-webkit-scrollbar{width:0!important;height:0!important;}'
                                        ].join('');
                                        (document.head||document.documentElement).appendChild(st);
                                    }
                                })();
                            """.trimIndent()
                            view?.evaluateJavascript(js, null)
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun getDefaultVideoPoster(): Bitmap {
                            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                        }

                        override fun onPermissionRequest(request: PermissionRequest) {
                            val res = request.resources ?: emptyArray()
                            val needsVideo = res.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                            val hasAudio = ContextCompat.checkSelfPermission(
                                ctx, Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            val hasVideo = !needsVideo || ContextCompat.checkSelfPermission(
                                ctx, Manifest.permission.CAMERA
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasAudio && hasVideo) {
                                request.grant(res)
                            } else {
                                onRequestMediaPerms(request)
                            }
                        }

                        override fun onCloseWindow(window: WebView?) {
                            onClose()
                        }
                    }

                    overlayWebView = this
                    onWebViewReady(this)

                    val bootstrapHtml = """
                        <!doctype html>
                        <html><head><meta charset="utf-8"></head>
                        <body style="background:#060B19;margin:0;">
                        <script>
                          window.__IS_HG_ANDROID__ = true;
                          try {
                            if ($safeTok) {
                              window.__HG_NATIVE_TOKEN__ = $safeTok;
                              localStorage.setItem('hg_token', $safeTok);
                              if ($safeDev) {
                                localStorage.setItem('hg_session_id', $safeDev);
                                localStorage.setItem('rg_device_id', $safeDev);
                              }
                              window.dispatchEvent(new Event('hg-native-token-ready'));
                            }
                            if ($safeDev) localStorage.setItem('hg_device_id', $safeDev);
                            if ($safeFcm) localStorage.setItem('hg_fcm_token', $safeFcm);
                          } catch (e) {}
                          window.location.replace($safeCallUrl);
                        </script>
                        </body></html>
                    """.trimIndent()
                    loadDataWithBaseURL("${BuildConfig.BASE_URL}/", bootstrapHtml, "text/html", "UTF-8", null)
                }
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}