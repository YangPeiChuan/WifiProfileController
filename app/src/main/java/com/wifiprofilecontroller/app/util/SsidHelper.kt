package com.wifiprofilecontroller.app.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

object SsidHelper {

    private val liveSsidRef = AtomicReference<String?>(null)
    /** 依單次 Wi-Fi 連線 networkHandle 快取已解析之 SSID，直到該次 Wi-Fi 斷線前皆免開定位直接命中 */
    private val cachedSsidByHandle = ConcurrentHashMap<Long, String>()
    private val attemptedPeekHandles = ConcurrentHashMap.newKeySet<Long>()

    fun normalize(rawSsid: String?): String? {
        if (rawSsid.isNullOrBlank()) return null
        val stripped = rawSsid.trim().removeSurrounding("\"").trim()
        if (stripped.isEmpty()) return null
        if (stripped.equals("<unknown ssid>", ignoreCase = true)) return null
        if (stripped == "0x") return null
        return stripped
    }

    fun updateLiveSsid(networkHandle: Long?, ssid: String?) {
        val norm = normalize(ssid)
        liveSsidRef.set(norm)
        if (networkHandle != null && norm != null) {
            cachedSsidByHandle[networkHandle] = norm
        }
    }

    fun recordPeekResult(networkHandle: Long, ssid: String?) {
        attemptedPeekHandles.add(networkHandle)
        val norm = normalize(ssid)
        if (norm != null) {
            cachedSsidByHandle[networkHandle] = norm
            liveSsidRef.set(norm)
        }
    }

    fun hasAttemptedPeekForNetwork(networkHandle: Long): Boolean =
        attemptedPeekHandles.contains(networkHandle)

    fun getCachedSsidForNetwork(networkHandle: Long): String? =
        cachedSsidByHandle[networkHandle]

    fun clearNetworkCache(networkHandle: Long) {
        cachedSsidByHandle.remove(networkHandle)
        attemptedPeekHandles.remove(networkHandle)
        if (cachedSsidByHandle.isEmpty()) {
            liveSsidRef.set(null)
        }
    }

    fun clearAllCaches() {
        cachedSsidByHandle.clear()
        attemptedPeekHandles.clear()
        liveSsidRef.set(null)
    }

    /**
     * 在不觸發借開定位的前提下，取得目前連線的 Wi-Fi SSID（優先使用 networkHandle 快取，其次即時系統狀態）。
     */
    fun resolveCurrentSsid(context: Context): String? {
        val appContext = context.applicationContext
        val wifiNet = NetworkFingerprintHelper.getActiveWifiNetwork(appContext) ?: run {
            liveSsidRef.set(null)
            return null
        }

        // 1. 該次連線 networkHandle 快取（即使系統定位已關回，仍可穩定取得該次連線的 SSID）
        cachedSsidByHandle[wifiNet.networkHandle]?.let { return it }

        // 2. 即時讀取（若系統定位剛好處於開啟狀態）
        readLiveRawSsidOnce(appContext, wifiNet)?.let {
            cachedSsidByHandle[wifiNet.networkHandle] = it
            liveSsidRef.set(it)
            return it
        }

        // 3. Foreground Service 最新快取值
        liveSsidRef.get()?.let { return it }

        return null
    }

    /**
     * 直接向系統查詢一次當下的真實 SSID（供瞬開定位輪詢與一般即時查詢使用）。
     */
    @Suppress("DEPRECATION")
    fun readLiveRawSsidOnce(context: Context, wifiNetwork: Network? = null): String? {
        val appContext = context.applicationContext
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val targetNet = wifiNetwork ?: NetworkFingerprintHelper.getActiveWifiNetwork(appContext) ?: return null
        val caps = cm.getNetworkCapabilities(targetNet) ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null

        val transportWifiInfo = caps.transportInfo as? WifiInfo
        normalize(transportWifiInfo?.ssid)?.let { return it }

        val hasFineLoc = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (hasFineLoc) {
            val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            normalize(wifiManager.connectionInfo?.ssid)?.let { return it }
        }
        return null
    }

    fun isWifiConnected(context: Context): Boolean {
        return NetworkFingerprintHelper.getActiveWifiNetwork(context.applicationContext) != null
    }
}
