package com.darylgroups.hgchat.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.darylgroups.hgchat.MainActivity
import com.darylgroups.hgchat.R

class HgCallForegroundService : Service() {

    companion object {
        const val ACTION_NETWORK_CHANGED = "VN_HGCHAT_NETWORK_CHANGED"
        private const val CHANNEL_ONGOING = "hgchat_ongoing_call_v1"
        private const val NOTIF_ID = 9108

        @Volatile var isCallActive: Boolean = false
        @Volatile var isVideoCall: Boolean = false
        @Volatile var currentChatId: String = ""
        @Volatile var currentCallId: String = ""
        @Volatile var currentPeerName: String = "Cuộc gọi HG CHAT"

        fun start(context: Context, chatId: String, callId: String, peerName: String, video: Boolean) {
            isCallActive = true
            isVideoCall = video
            currentChatId = chatId
            currentCallId = callId
            if (peerName.isNotBlank()) currentPeerName = peerName

            val intent = Intent(context, HgCallForegroundService::class.java).apply {
                putExtra("chatId", chatId)
                putExtra("callId", callId)
                putExtra("peerName", currentPeerName)
                putExtra("video", video)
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
            currentChatId = ""
            currentCallId = ""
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

    private fun networkSignature(cm: ConnectivityManager, network: Network?): String {
        val target = network ?: (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) cm.activeNetwork else null) ?: return ""
        val caps = cm.getNetworkCapabilities(target) ?: return target.toString()
        val kind = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
            else -> "other"
        }
        return "$kind:${target}"
    }

    private fun notifyNetworkShift(cm: ConnectivityManager, network: Network?) {
        val sig = networkSignature(cm, network)
        if (sig.isNotEmpty() && lastNetworkSig.isNotEmpty() && sig != lastNetworkSig && isCallActive) {
            sendBroadcast(Intent(ACTION_NETWORK_CHANGED).setPackage(packageName))
        }
        if (sig.isNotEmpty()) lastNetworkSig = sig
    }

    private fun registerNetworkMonitor() {
        if (netCallback != null) return
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            lastNetworkSig = networkSignature(cm, null)
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    notifyNetworkShift(cm, network)
                }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    notifyNetworkShift(cm, network)
                }
                override fun onLost(network: Network) {
                    if (isCallActive) {
                        sendBroadcast(Intent(ACTION_NETWORK_CHANGED).setPackage(packageName))
                    }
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

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val chatId = intent?.getStringExtra("chatId") ?: currentChatId
        val callId = intent?.getStringExtra("callId") ?: currentCallId
        val peerName = intent?.getStringExtra("peerName")?.takeIf { it.isNotBlank() } ?: currentPeerName
        val isVideo = intent?.getBooleanExtra("video", isVideoCall) ?: isVideoCall

        acquireCallLocks()
        registerNetworkMonitor()
        val notif = buildOngoingNotification(chatId, callId, peerName, isVideo)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val fgsType = if (isVideo) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
                startForeground(NOTIF_ID, notif, fgsType)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: Exception) {
            try {
                startForeground(NOTIF_ID, notif)
            } catch (_: Exception) {
            }
        }

        return START_NOT_STICKY
    }

    private fun buildOngoingNotification(chatId: String, callId: String, peerName: String, isVideo: Boolean): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ONGOING,
                "Cuộc gọi đang diễn ra HG CHAT",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Giữ kết nối âm thanh và video ổn định trong suốt cuộc gọi"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }

        val returnIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("focus_active_call", true)
        }
        val returnPi = PendingIntent.getActivity(
            this, NOTIF_ID + 1, returnIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val hangupIntent = Intent(this, CallHangupReceiver::class.java).apply {
            action = CallHangupReceiver.ACTION_HANGUP_ACTIVE_CALL
            putExtra("chatId", chatId)
            putExtra("callId", callId)
            putExtra("video", isVideo)
        }
        val hangupPi = PendingIntent.getBroadcast(
            this, NOTIF_ID + 2, hangupIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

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
                .setOngoing(true)
                .build()
        } else {
            NotificationCompat.Builder(this, CHANNEL_ONGOING)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(peerName)
                .setContentText(if (isVideo) "Đang gọi Video • Chạm để quay lại" else "Đang gọi Thoại • Chạm để quay lại")
                .setContentIntent(returnPi)
                .setCategory(Notification.CATEGORY_CALL)
                .setOngoing(true)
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
            })
        }
        releaseCallLocks()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        unregisterNetworkMonitor()
        isCallActive = false
        releaseCallLocks()
        super.onDestroy()
    }
}
