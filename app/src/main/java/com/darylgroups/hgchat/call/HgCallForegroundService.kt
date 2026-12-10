package com.darylgroups.hgchat.call

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.darylgroups.hgchat.MainActivity
import com.darylgroups.hgchat.R

class HgCallForegroundService : Service() {

    companion object {
        const val ACTION_NETWORK_CHANGED = "VN_HGCHAT_NETWORK_CHANGED"
        private const val CHANNEL_ONGOING = "hgchat_ongoing_call_v2"
        private const val NOTIF_ID = 9108
        private const val DEFAULT_PEER_NAME = "Cuộc gọi HG CHAT"

        @Volatile var isCallActive: Boolean = false
        @Volatile var isVideoCall: Boolean = false
        @Volatile var isGroupCall: Boolean = false
        @Volatile var currentChatId: String = ""
        @Volatile var currentCallId: String = ""
        @Volatile var currentPeerName: String = DEFAULT_PEER_NAME
        @Volatile var callStartedAtMs: Long = 0L

        fun start(
            context: Context,
            chatId: String,
            callId: String,
            peerName: String,
            video: Boolean,
            isGroup: Boolean = false
        ) {
            val isSameCall = isCallActive && currentChatId == chatId && currentCallId == callId
            if (!isSameCall || callStartedAtMs <= 0L) {
                callStartedAtMs = System.currentTimeMillis()
            }

            isCallActive = true
            isVideoCall = video
            isGroupCall = isGroup
            currentChatId = chatId
            currentCallId = callId
            currentPeerName = peerName.takeIf { it.isNotBlank() } ?: DEFAULT_PEER_NAME

            val intent = Intent(context, HgCallForegroundService::class.java).apply {
                putExtra("chatId", chatId)
                putExtra("callId", callId)
                putExtra("peerName", currentPeerName)
                putExtra("video", video)
                putExtra("isGroup", isGroup)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            isCallActive = false
            isVideoCall = false
            isGroupCall = false
            currentChatId = ""
            currentCallId = ""
            currentPeerName = DEFAULT_PEER_NAME
            callStartedAtMs = 0L
            try {
                context.stopService(Intent(context, HgCallForegroundService::class.java))
            } catch (_: Exception) {
            }
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(NOTIF_ID)
            } catch (_: Exception) {
            }
        }
    }

    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var lastNetworkSig: String = ""
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingNetNotifyRunnable: Runnable? = null

    private fun networkSignature(cm: ConnectivityManager, network: Network?): String {
        val target = network
            ?: (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) cm.activeNetwork else null)
            ?: return ""
        val caps = cm.getNetworkCapabilities(target) ?: return ""
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return ""
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        ) {
            // Vẫn ghi nhận nếu chưa có mạng validated nào, nhưng ưu tiên chờ mạng validated
        }
        val kind = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
            else -> "other"
        }
        val handle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            target.networkHandle.toString()
        } else {
            target.toString()
        }
        return "$kind:$handle"
    }

    private fun scheduleNetworkShiftCheck(cm: ConnectivityManager, network: Network?) {
        pendingNetNotifyRunnable?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            if (!isCallActive) return@Runnable
            val active = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) cm.activeNetwork else network
            val sig = networkSignature(cm, active ?: network)
            if (sig.isNotEmpty() && sig != lastNetworkSig) {
                if (lastNetworkSig.isNotEmpty()) {
                    sendBroadcast(Intent(ACTION_NETWORK_CHANGED).setPackage(packageName))
                }
                lastNetworkSig = sig
            }
        }
        pendingNetNotifyRunnable = task
        // Đợi 700ms để Android hoàn tất chuyển bảng định tuyến Wi-Fi <-> 4G trước khi ICE restart
        mainHandler.postDelayed(task, 700L)
    }

    private fun registerNetworkMonitor() {
        if (netCallback != null) return
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            lastNetworkSig = networkSignature(cm, null)
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scheduleNetworkShiftCheck(cm, network)
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        scheduleNetworkShiftCheck(cm, network)
                    }
                }

                override fun onLost(network: Network) {
                    // Chỉ lên lịch kiểm tra lại mạng thay thế, không bắn broadcast ngay lúc vừa rớt mạng
                    scheduleNetworkShiftCheck(cm, null)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(cb)
            } else {
                val req = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(req, cb)
            }
            netCallback = cb
        } catch (_: Exception) {
        }
    }

    private fun unregisterNetworkMonitor() {
        pendingNetNotifyRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingNetNotifyRunnable = null
        val cb = netCallback ?: return
        netCallback = null
        lastNetworkSig = ""
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun resolveForegroundServiceTypes(isVideo: Boolean): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
        }
        var fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        if (isVideo) {
            val hasCam = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            if (hasCam) {
                fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
        }
        return fgsType
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val chatId = intent?.getStringExtra("chatId") ?: currentChatId
        val callId = intent?.getStringExtra("callId") ?: currentCallId
        val peerName = intent?.getStringExtra("peerName")?.takeIf { it.isNotBlank() } ?: currentPeerName
        val isVideo = intent?.getBooleanExtra("video", isVideoCall) ?: isVideoCall
        val isGroup = intent?.getBooleanExtra("isGroup", isGroupCall) ?: isGroupCall
        isGroupCall = isGroup
        if (callStartedAtMs <= 0L) callStartedAtMs = System.currentTimeMillis()

        acquireCallLocks()
        registerNetworkMonitor()
        val notif = buildOngoingNotification(chatId, callId, peerName, isVideo, isGroup)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, resolveForegroundServiceTypes(isVideo))
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: Exception) {
            // Fallback an toàn trên Android 14+ nếu app đang chạy nền chưa được cấp quyền camera/mic runtime
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
                } else {
                    startForeground(NOTIF_ID, notif)
                }
            } catch (_: Exception) {
            }
        }

        return START_NOT_STICKY
    }

    private fun buildOngoingNotification(
        chatId: String,
        callId: String,
        peerName: String,
        isVideo: Boolean,
        isGroup: Boolean
    ): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ONGOING,
                "Cuộc gọi đang diễn ra HG CHAT",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Giữ kết nối âm thanh và video ổn định trong suốt cuộc gọi"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(ch)
        }

        val returnIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("focus_active_call", true)
        }
        val returnPi = PendingIntent.getActivity(
            this,
            NOTIF_ID + 1,
            returnIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val hangupIntent = Intent(this, CallHangupReceiver::class.java).apply {
            action = CallHangupReceiver.ACTION_HANGUP_ACTIVE_CALL
            putExtra("chatId", chatId)
            putExtra("callId", callId)
            putExtra("video", isVideo)
            putExtra("isGroup", isGroup)
            putExtra("is_group", isGroup)
        }
        val hangupPi = PendingIntent.getBroadcast(
            this,
            NOTIF_ID + 2,
            hangupIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val startTime = callStartedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val caller = Person.Builder()
                .setName(peerName)
                .setImportant(true)
                .build()
            val style = Notification.CallStyle.forOngoingCall(caller, hangupPi)
                .setIsVideo(isVideo)
            Notification.Builder(this, CHANNEL_ONGOING)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setStyle(style)
                .addPerson(caller)
                .setContentIntent(returnPi)
                .setCategory(Notification.CATEGORY_CALL)
                .setWhen(startTime)
                .setUsesChronometer(true)
                .setOngoing(true)
                .build()
        } else {
            NotificationCompat.Builder(this, CHANNEL_ONGOING)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(peerName)
                .setContentText(if (isVideo) "Đang gọi Video • Chạm để quay lại" else "Đang gọi Thoại • Chạm để quay lại")
                .setContentIntent(returnPi)
                .setCategory(Notification.CATEGORY_CALL)
                .setWhen(startTime)
                .setUsesChronometer(true)
                .setOngoing(true)
                .setSilent(true)
                .addAction(0, "Kết thúc", hangupPi)
                .build()
        }
    }

    private fun acquireCallLocks() {
        try {
            if (cpuWakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                cpuWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hgchat:active_call_cpu").apply {
                    setReferenceCounted(false)
                    acquire(4 * 60 * 60 * 1000L)
                }
            }
        } catch (_: Exception) {
        }
        try {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "hgchat:active_call_wifi").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseCallLocks() {
        try {
            cpuWakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        cpuWakeLock = null
        try {
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wifiLock = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (isCallActive) {
            sendBroadcast(Intent(CallHangupReceiver.ACTION_HANGUP_ACTIVE_CALL).apply {
                setPackage(packageName)
                putExtra("chatId", currentChatId)
                putExtra("callId", currentCallId)
                putExtra("video", isVideoCall)
                putExtra("isGroup", isGroupCall)
                putExtra("is_group", isGroupCall)
            })
        }
        unregisterNetworkMonitor()
        releaseCallLocks()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        unregisterNetworkMonitor()
        isCallActive = false
        callStartedAtMs = 0L
        releaseCallLocks()
        super.onDestroy()
    }
}