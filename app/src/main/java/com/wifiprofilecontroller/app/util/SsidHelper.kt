package com.wifiprofilecontroller.app.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicReference

object SsidHelper {

    private val liveSsidRef = AtomicReference<String?>(null)

    fun normalize(rawSsid: String?): String? {
        if (rawSsid.isNullOrBlank()) return null
        val stripped = rawSsid.trim().removeSurrounding("\"").trim()
        if (stripped.isEmpty()) return null
        if (stripped.equals("<unknown ssid>", ignoreCase = true)) return null
        if (stripped == "0x") return null
        return stripped
    }

    fun updateLiveSsid(ssid: String?) {
        liveSsidRef.set(normalize(ssid))
    }

    fun getLiveSsid(): String? = liveSsidRef.get()

    /**
     * 取得目前連線的 Wi-Fi SSID：優先使用 Foreground Service NetworkCallback 即時追蹤值，
     * 若尚未收到回呼則回退查詢 ConnectivityManager 與 WifiManager。
     */
    @Suppress("DEPRECATION")
    fun resolveCurrentSsid(context: Context): String? {
        val appContext = context.applicationContext
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = cm.activeNetwork ?: run {
            liveSsidRef.set(null)
            return null
        }
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            liveSsidRef.set(null)
            return null
        }

        // 1. Foreground Service FLAG_INCLUDE_LOCATION_INFO 快取值
        liveSsidRef.get()?.let { return it }

        // 2. TransportInfo 嘗試讀取
        val transportWifiInfo = caps.transportInfo as? WifiInfo
        normalize(transportWifiInfo?.ssid)?.let {
            liveSsidRef.set(it)
            return it
        }

        // 3. WifiManager fallback（需具備定位權限且系統定位已開啟）
        val hasFineLoc = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (hasFineLoc) {
            val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            normalize(wifiManager.connectionInfo?.ssid)?.let {
                liveSsidRef.set(it)
                return it
            }
        }

        return null
    }

    fun isWifiConnected(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }
}
