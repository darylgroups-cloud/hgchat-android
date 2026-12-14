package com.darylgroups.hgchat.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.darylgroups.hgchat.MainActivity
import com.darylgroups.hgchat.fcm.CallActionReceiver
import com.darylgroups.hgchat.fcm.HgCallNotifier
import com.darylgroups.hgchat.ui.theme.HgChatTheme

class CallRingActivity : AppCompatActivity() {

    companion object {
        const val ACTION_CLOSE_RING = "com.darylgroups.hgchat.ACTION_CLOSE_CALL_RING"
        @Volatile
        var activeCallId: String? = null
    }

    private var chatIdState by mutableStateOf("")
    private var callIdState by mutableStateOf("")
    private var callerNameState by mutableStateOf("HG CHAT")
    private var isVideoState by mutableStateOf(false)
    private var isGroupState by mutableStateOf(false)
    private var notifId: Int = HgCallNotifier.CALL_NOTIF_ID
    private var handled = false
    private val timeoutHandler = Handler(Looper.getMainLooper())

    private val closeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val targetCid = intent?.getStringExtra("callId").orEmpty()
            val targetChat = intent?.getStringExtra("chatId").orEmpty()
            if ((targetCid.isNotEmpty() && targetCid == callIdState) ||
                (targetChat.isNotEmpty() && targetChat == chatIdState) ||
                (targetCid.isEmpty() && targetChat.isEmpty())
            ) {
                stopAlerting()
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        timeoutHandler.removeCallbacksAndMessages(null)
        applyLockscreenFlags()
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = AndroidColor.TRANSPARENT
        window.navigationBarColor = AndroidColor.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        chatIdState = intent.getStringExtra("chatId").orEmpty()
        callIdState = intent.getStringExtra("callId").orEmpty()
        callerNameState = intent.getStringExtra("callerName")?.takeIf { it.isNotBlank() } ?: "HG CHAT"
        isVideoState = intent.getBooleanExtra("isVideo", intent.getBooleanExtra("video", false))
        isGroupState = intent.getBooleanExtra("isGroup", intent.getBooleanExtra("is_group", false))
        notifId = intent.getIntExtra("notifId", HgCallNotifier.CALL_NOTIF_ID)
        activeCallId = callIdState.ifEmpty { chatIdState }

        timeoutHandler.postDelayed({
            if (!handled && !isFinishing) {
                stopAlerting()
                HgCallNotifier.cancelCall(this, chatIdState, callIdState, callerNameState, isVideoState, markMissed = false)
                finishAndRemoveTask()
            }
        }, 45_000L)

        val filter = IntentFilter().apply {
            addAction(ACTION_CLOSE_RING)
            addAction(HgCallNotifier.ACTION_CLOSE_RING_UI)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(closeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(closeReceiver, filter)
        }

        setContent {
            HgChatTheme {
                HgIncomingCallScreen(
                    callerName = callerNameState,
                    isVideo = isVideoState,
                    isGroup = isGroupState,
                    onDecline = { declineCall() },
                    onAnswer = { answerCall() }
                )
            }
        }
        startAlerting()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        chatIdState = intent.getStringExtra("chatId").orEmpty().ifEmpty { chatIdState }
        callIdState = intent.getStringExtra("callId").orEmpty().ifEmpty { callIdState }
        callerNameState = intent.getStringExtra("callerName")?.takeIf { it.isNotBlank() } ?: callerNameState
        isVideoState = intent.getBooleanExtra("isVideo", intent.getBooleanExtra("video", isVideoState))
        isGroupState = intent.getBooleanExtra("isGroup", intent.getBooleanExtra("is_group", isGroupState))
        activeCallId = callIdState.ifEmpty { chatIdState }

        timeoutHandler.removeCallbacksAndMessages(null)
        timeoutHandler.postDelayed({
            if (!handled && !isFinishing) {
                stopAlerting()
                HgCallNotifier.cancelCall(this, chatIdState, callIdState, callerNameState, isVideoState, markMissed = false)
                finish()
            }
        }, 45_000L)
    }

    private fun applyLockscreenFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
        )
    }

    private fun answerCall() {
        if (handled) return
        handled = true
        stopAlerting()
        HgCallNotifier.markCallAnswered(this, chatIdState, callIdState)

        val openMain = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("incoming_chat_id", chatIdState)
            putExtra("incoming_call_id", callIdState)
            putExtra("incoming_video", isVideoState)
            putExtra("chatId", chatIdState)
            putExtra("callId", callIdState)
            putExtra("video", isVideoState)
            putExtra("isGroup", isGroupState)
            putExtra("is_group", isGroupState)
            putExtra("auto_answer", true)
            putExtra("autoAnswer", true)
            putExtra("cancel_notif_id", notifId)
        }
        startActivity(openMain)
        finish()
    }

    private fun declineCall() {
        if (handled) return
        handled = true
        stopAlerting()
        sendBroadcast(Intent(this, CallActionReceiver::class.java).apply {
            action = "VN_HGCHAT_DECLINE_CALL"
            putExtra("notifId", notifId)
            putExtra("chatId", chatIdState)
            putExtra("callId", callIdState)
        })
        finish()
    }

    private fun startAlerting() {
        HgCallNotifier.startRinging(this)
    }

    private fun stopAlerting() {
        timeoutHandler.removeCallbacksAndMessages(null)
        HgCallNotifier.stopRinging()
    }

    override fun onDestroy() {
        stopAlerting()
        if (activeCallId == callIdState || activeCallId == chatIdState) {
            activeCallId = null
        }
        try {
            unregisterReceiver(closeReceiver)
        } catch (_: Exception) {}
        super.onDestroy()
    }
}
