package com.darylgroups.hgchat.call

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.darylgroups.hgchat.MainActivity
import com.darylgroups.hgchat.fcm.CallActionReceiver
import com.darylgroups.hgchat.fcm.HgCallNotifier

class CallRingActivity : AppCompatActivity() {

    companion object {
        const val ACTION_CLOSE_RING = "com.darylgroups.hgchat.ACTION_CLOSE_CALL_RING"
        @Volatile
        var activeCallId: String? = null
    }

    private var chatId: String = ""
    private var callId: String = ""
    private var callerName: String = "HG CHAT"
    private var isVideo: Boolean = false
    private var isGroup: Boolean = false
    private var notifId: Int = HgCallNotifier.CALL_NOTIF_ID
    private var handled = false
    private val timeoutHandler = Handler(Looper.getMainLooper())
    private var pulseAnim1: ObjectAnimator? = null
    private var pulseAnim2: ObjectAnimator? = null
    private var answerBounceAnim: ObjectAnimator? = null

    private val closeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val targetCid = intent?.getStringExtra("callId").orEmpty()
            val targetChat = intent?.getStringExtra("chatId").orEmpty()
            if ((targetCid.isNotEmpty() && targetCid == callId) ||
                (targetChat.isNotEmpty() && targetChat == chatId) ||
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

        chatId = intent.getStringExtra("chatId").orEmpty()
        callId = intent.getStringExtra("callId").orEmpty()
        callerName = intent.getStringExtra("callerName")?.takeIf { it.isNotBlank() } ?: "HG CHAT"
        isVideo = intent.getBooleanExtra("isVideo", intent.getBooleanExtra("video", false))
        isGroup = intent.getBooleanExtra("isGroup", intent.getBooleanExtra("is_group", false))
        notifId = intent.getIntExtra("notifId", HgCallNotifier.CALL_NOTIF_ID)
        activeCallId = callId.ifEmpty { chatId }

        timeoutHandler.postDelayed({
            if (!handled && !isFinishing) {
                stopAlerting()
                HgCallNotifier.cancelCall(this, chatId, callId, callerName, isVideo, markMissed = false)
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

        setContentView(buildUnifiedIncomingCallUi())
        startAlerting()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        chatId = intent.getStringExtra("chatId").orEmpty().ifEmpty { chatId }
        callId = intent.getStringExtra("callId").orEmpty().ifEmpty { callId }
        callerName = intent.getStringExtra("callerName")?.takeIf { it.isNotBlank() } ?: callerName
        isVideo = intent.getBooleanExtra("isVideo", intent.getBooleanExtra("video", isVideo))
        isGroup = intent.getBooleanExtra("isGroup", intent.getBooleanExtra("is_group", isGroup))
        activeCallId = callId.ifEmpty { chatId }
        setContentView(buildUnifiedIncomingCallUi())

        timeoutHandler.removeCallbacksAndMessages(null)
        timeoutHandler.postDelayed({
            if (!handled && !isFinishing) {
                stopAlerting()
                HgCallNotifier.cancelCall(this, chatId, callId, callerName, isVideo, markMissed = false)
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

    private fun buildUnifiedIncomingCallUi(): View {
        pulseAnim1?.cancel()
        pulseAnim2?.cancel()
        answerBounceAnim?.cancel()

        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#0B162E"),
                    Color.parseColor("#060A13"),
                    Color.parseColor("#04070F")
                )
            )
            setPadding(dp(24), dp(52), dp(24), dp(48))
        }

        val topPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(50).toFloat()
                setColor(Color.parseColor("#1A10B981"))
                setStroke(dp(1), Color.parseColor("#4410B981"))
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            )
        }

        val greenDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                rightMargin = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#10B981"))
            }
        }

        val pillText = TextView(this).apply {
            text = if (isGroup) "HG CHAT • CUỘC GỌI NHÓM SFU" else "HG CHAT • MÃ HÓA ĐẦU CUỐI P2P"
            setTextColor(Color.parseColor("#A7F3D0"))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.05f
        }

        topPill.addView(greenDot)
        topPill.addView(pillText)
        root.addView(topPill)

        val centerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply { bottomMargin = dp(36) }
        }

        val avatarContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(186), dp(186)).apply {
                bottomMargin = dp(22)
            }
        }

        val pulseRing1 = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(136), dp(136), Gravity.CENTER)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1438BDF8"))
                setStroke(dp(2), Color.parseColor("#38BDF8"))
            }
        }

        val pulseRing2 = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(136), dp(136), Gravity.CENTER)
            alpha = 0f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), Color.parseColor("#F5D061"))
            }
        }

        val avatar = TextView(this).apply {
            text = callerName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "H"
            setTextColor(Color.WHITE)
            textSize = 44f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(dp(116), dp(116), Gravity.CENTER)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#152038"), Color.parseColor("#0E1628"))
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), Color.parseColor("#F5D061"))
            }
        }

        avatarContainer.addView(pulseRing1)
        avatarContainer.addView(pulseRing2)
        avatarContainer.addView(avatar)

        pulseAnim1 = ObjectAnimator.ofPropertyValuesHolder(
            pulseRing1,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.85f, 1.38f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.85f, 1.38f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.8f, 0.0f)
        ).apply {
            duration = 1700L
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }

        pulseAnim2 = ObjectAnimator.ofPropertyValuesHolder(
            pulseRing2,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.85f, 1.38f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.85f, 1.38f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.65f, 0.0f)
        ).apply {
            startDelay = 850L
            duration = 1700L
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }

        val nameView = TextView(this).apply {
            text = callerName
            setTextColor(Color.WHITE)
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }

        val statusView = TextView(this).apply {
            text = if (isVideo) "Cuộc gọi video đang đổ chuông" else "Cuộc gọi thoại đang đổ chuông"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        centerBox.addView(avatarContainer)
        centerBox.addView(nameView)
        centerBox.addView(statusView)
        root.addView(centerBox)

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(24) }
        }

        fun makeActionButton(
            iconResId: Int,
            label: String,
            circleColorHex: String,
            ringColorHex: String,
            bounce: Boolean,
            onClick: () -> Unit
        ): LinearLayout {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(dp(128), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = dp(16)
                    rightMargin = dp(16)
                }
                setOnClickListener { onClick() }
            }

            val outerRing = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(86), dp(86))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(ringColorHex))
                }
            }

            val btn = ImageView(this).apply {
                setImageResource(iconResId)
                setColorFilter(Color.WHITE)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(20), dp(20), dp(20), dp(20))
                layoutParams = FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(circleColorHex))
                }
            }

            outerRing.addView(btn)

            if (bounce) {
                answerBounceAnim = ObjectAnimator.ofPropertyValuesHolder(
                    outerRing,
                    PropertyValuesHolder.ofFloat(View.SCALE_X, 0.96f, 1.07f),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.96f, 1.07f)
                ).apply {
                    duration = 750L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    interpolator = AccelerateDecelerateInterpolator()
                    start()
                }
            }

            val txt = TextView(this).apply {
                text = label
                setTextColor(Color.parseColor("#E2E8F0"))
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            col.addView(outerRing)
            col.addView(txt)
            return col
        }

        actionsRow.addView(
            makeActionButton(
                iconResId = android.R.drawable.ic_menu_close_clear_cancel,
                label = "Từ chối",
                circleColorHex = "#E11D48",
                ringColorHex = "#28E11D48",
                bounce = false
            ) { declineCall() }
        )
        actionsRow.addView(
            makeActionButton(
                iconResId = android.R.drawable.sym_action_call,
                label = "Trả lời",
                circleColorHex = "#10B981",
                ringColorHex = "#2810B981",
                bounce = true
            ) { answerCall() }
        )
        root.addView(actionsRow)

        return root
    }

    private fun answerCall() {
        if (handled) return
        handled = true
        stopAlerting()
        HgCallNotifier.markCallAnswered(this, chatId, callId)

        val openMain = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("incoming_chat_id", chatId)
            putExtra("incoming_call_id", callId)
            putExtra("incoming_video", isVideo)
            putExtra("chatId", chatId)
            putExtra("callId", callId)
            putExtra("video", isVideo)
            putExtra("isGroup", isGroup)
            putExtra("is_group", isGroup)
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
            putExtra("chatId", chatId)
            putExtra("callId", callId)
        })
        finish()
    }

    private fun startAlerting() {
        HgCallNotifier.startRinging(this)
    }

    private fun stopAlerting() {
        timeoutHandler.removeCallbacksAndMessages(null)
        pulseAnim1?.cancel()
        pulseAnim1 = null
        pulseAnim2?.cancel()
        pulseAnim2 = null
        answerBounceAnim?.cancel()
        answerBounceAnim = null
        HgCallNotifier.stopRinging()
    }

    override fun onDestroy() {
        stopAlerting()
        if (activeCallId == callId || activeCallId == chatId) {
            activeCallId = null
        }
        try {
            unregisterReceiver(closeReceiver)
        } catch (_: Exception) {}
        super.onDestroy()
    }
}
