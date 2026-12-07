package com.wifiprofilecontroller.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.wifiprofilecontroller.app.MainActivity
import com.wifiprofilecontroller.app.R
import com.wifiprofilecontroller.app.core.ProfileController
import com.wifiprofilecontroller.app.core.VipCallStateMonitor
import com.wifiprofilecontroller.app.data.PrefsManager
import com.wifiprofilecontroller.app.util.SsidHelper
import com.wifiprofilecontroller.app.util.UiStateNotifier
import java.util.concurrent.ConcurrentHashMap

class WifiMonitorService : Service() {

    private var networkCallbackRegistered = false
    private var powerReceiverRegistered = false
    private val wifiNetworks = ConcurrentHashMap<Network, String>()
    @Volatile
    private var lastObservedSsid: String? = "__UNINITIALIZED__"

    private val wifiCallback = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (!networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return

            val transportInfo = networkCapabilities.transportInfo as? WifiInfo
            var ssid = SsidHelper.normalize(transportInfo?.ssid)
            if (ssid == null) {
                ssid = fallbackWifiManagerSsid()
            }
            wifiNetworks[network] = ssid ?: ""
            handleWifiSsidSnapshot(reason = "Wi-Fi 連線狀態更新")
        }

        override fun onLost(network: Network) {
            wifiNetworks.remove(network)
            handleWifiSsidSnapshot(reason = "Wi-Fi 連線中斷")
        }
    }

    private val powerDisconnectedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action == Intent.ACTION_POWER_DISCONNECTED) {
                ProfileController.evaluateAll(
                    context = applicationContext,
                    reason = "拔除充電線觸發檢查",
                    manualTrigger = false
                )
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!hasLocationPermission(this)) {
            PrefsManager(this).appendLog("尚未授予定位權限，暫緩啟動 Wi-Fi 前景監聽服務")
            stopSelf()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildSilentNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
            isRunning = true
        } catch (e: Exception) {
            PrefsManager(this).appendLog("啟動前景服務受限：${e.javaClass.simpleName} ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }

        registerWifiCallbackIfNeeded()
        registerPowerDisconnectedReceiverIfNeeded()
        VipCallStateMonitor.ensureRegistered(applicationContext)

        UiStateNotifier.notifyUpdated()
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        unregisterWifiCallbackIfNeeded()
        unregisterPowerReceiverIfNeeded()
        UiStateNotifier.notifyUpdated()
        super.onDestroy()
    }

    private fun handleWifiSsidSnapshot(reason: String) {
        val currentSsid = wifiNetworks.values.firstOrNull { it.isNotEmpty() }
        SsidHelper.updateLiveSsid(currentSsid)

        // 僅在 SSID / 連線狀態實際改變時才評估，避免 Wi-Fi 訊號強弱(RSSI)波動重複喚醒設定寫入
        if (currentSsid != lastObservedSsid) {
            lastObservedSsid = currentSsid
            ProfileController.evaluateAll(
                context = applicationContext,
                reason = reason,
                manualTrigger = false
            )
        } else {
            UiStateNotifier.notifyUpdated()
        }
    }

    @Suppress("DEPRECATION")
    private fun fallbackWifiManagerSsid(): String? {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        return SsidHelper.normalize(wm.connectionInfo?.ssid)
    }

    private fun registerWifiCallbackIfNeeded() {
        if (networkCallbackRegistered) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        try {
            cm.registerNetworkCallback(request, wifiCallback)
            networkCallbackRegistered = true
        } catch (e: Exception) {
            PrefsManager(this).appendLog("註冊 Wi-Fi 監聽失敗：${e.message}")
        }
    }

    private fun unregisterWifiCallbackIfNeeded() {
        if (!networkCallbackRegistered) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        try {
            cm.unregisterNetworkCallback(wifiCallback)
        } catch (_: Exception) {
        }
        wifiNetworks.clear()
        networkCallbackRegistered = false
    }

    private fun registerPowerDisconnectedReceiverIfNeeded() {
        if (powerReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_POWER_DISCONNECTED)
        ContextCompat.registerReceiver(
            this,
            powerDisconnectedReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        powerReceiverRegistered = true
    }

    private fun unregisterPowerReceiverIfNeeded() {
        if (!powerReceiverRegistered) return
        try {
            unregisterReceiver(powerDisconnectedReceiver)
        } catch (_: Exception) {
        }
        powerReceiverRegistered = false
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Wi-Fi 情境背景監聽",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "靜音最小化常駐通知，用於即時偵測目標 Wi-Fi 連線變化"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildSilentNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_wifi)
            .setContentTitle("Wi-Fi 情境控制運行中")
            .setContentText("正在背景靜音監聽目標 Wi-Fi 與排程時段")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setSilent(true)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "wifi_profile_monitor_min"
        private const val NOTIFICATION_ID = 7001

        @Volatile
        var isRunning: Boolean = false
            private set

        fun hasLocationPermission(context: Context): Boolean {
            val fine = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            return fine || coarse
        }

        fun startIfPermitted(context: Context) {
            val appContext = context.applicationContext
            if (!hasLocationPermission(appContext)) return
            val intent = Intent(appContext, WifiMonitorService::class.java)
            try {
                ContextCompat.startForegroundService(appContext, intent)
            } catch (e: Exception) {
                PrefsManager(appContext).appendLog("背景啟動前景服務失敗：${e.javaClass.simpleName}")
            }
        }
    }
}
