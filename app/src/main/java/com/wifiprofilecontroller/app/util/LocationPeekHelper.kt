package com.wifiprofilecontroller.app.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Network
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.wifiprofilecontroller.app.core.ProfileController
import com.wifiprofilecontroller.app.data.PrefsManager
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object LocationPeekHelper {

    private val executor = Executors.newSingleThreadExecutor()
    private val peekInProgress = AtomicBoolean(false)

    /**
     * 在背景執行緒短暫開啟系統定位（約 0.3 ~ 0.9 秒），一旦讀到真實 SSID 立即在 finally 區塊關閉定位，
     * 並將結果綁定至該次 Wi-Fi 連線的 networkHandle 快取，同一連線絕不重複開關第二次。
     *
     * 若使用者原本就手動開著系統定位，則直接讀取，絕不關閉使用者的定位。
     */
    fun peekSsidAsyncIfNeeded(
        context: Context,
        network: Network?,
        forceEvenIfSwitchOff: Boolean = false,
        onComplete: ((String?) -> Unit)? = null
    ) {
        val appContext = context.applicationContext
        val prefs = PrefsManager(appContext)
        val targetNet = network ?: NetworkFingerprintHelper.getActiveWifiNetwork(appContext)
        if (targetNet == null) {
            onComplete?.invoke(null)
            return
        }

        val handle = targetNet.networkHandle
        // 若該次連線已嘗試過借開定位或已有快取，直接回傳不重複觸發
        if (!forceEvenIfSwitchOff && SsidHelper.hasAttemptedPeekForNetwork(handle)) {
            onComplete?.invoke(SsidHelper.getCachedSsidForNetwork(handle))
            return
        }

        if (!forceEvenIfSwitchOff && !prefs.allowTempLocationPeek) {
            onComplete?.invoke(null)
            return
        }

        if (!canToggleLocation(appContext)) {
            onComplete?.invoke(null)
            return
        }

        if (!peekInProgress.compareAndSet(false, true)) {
            return
        }

        executor.execute {
            var resolvedSsid: String? = null
            var turnedOnByApp = false
            val cr = appContext.contentResolver
            try {
                val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
                @Suppress("DEPRECATION")
                val prevMode = Settings.Secure.getInt(
                    cr,
                    Settings.Secure.LOCATION_MODE,
                    if (lm.isLocationEnabled) Settings.Secure.LOCATION_MODE_HIGH_ACCURACY else Settings.Secure.LOCATION_MODE_OFF
                )
                val wasAlreadyEnabled = lm.isLocationEnabled || prevMode != Settings.Secure.LOCATION_MODE_OFF

                if (!wasAlreadyEnabled) {
                    @Suppress("DEPRECATION")
                    turnedOnByApp = Settings.Secure.putInt(
                        cr,
                        Settings.Secure.LOCATION_MODE,
                        Settings.Secure.LOCATION_MODE_HIGH_ACCURACY
                    )
                }

                // 每 150ms 輪詢一次系統 WifiInfo，一旦系統解除 <unknown ssid> 遮蔽（通常 300~450ms）即刻跳出並關閉定位
                val deadline = System.currentTimeMillis() + 1000L
                while (System.currentTimeMillis() < deadline) {
                    resolvedSsid = SsidHelper.readLiveRawSsidOnce(appContext, targetNet)
                    if (resolvedSsid != null) break
                    Thread.sleep(150L)
                }

                SsidHelper.recordPeekResult(handle, resolvedSsid)
                if (turnedOnByApp) {
                    prefs.appendLog(
                        "自動借開定位讀取 SSID 完成 (${resolvedSsid ?: "未取得"}) -> 已立即關閉系統定位"
                    )
                }
            } catch (e: Exception) {
                prefs.appendLog("借開定位讀取 SSID 發生例外：${e.message}")
            } finally {
                if (turnedOnByApp) {
                    try {
                        @Suppress("DEPRECATION")
                        Settings.Secure.putInt(
                            cr,
                            Settings.Secure.LOCATION_MODE,
                            Settings.Secure.LOCATION_MODE_OFF
                        )
                    } catch (_: Exception) {
                    }
                }
                peekInProgress.set(false)
            }

            if (onComplete != null) {
                onComplete.invoke(resolvedSsid)
            } else {
                ProfileController.evaluateAll(
                    context = appContext,
                    reason = "自動瞬開定位完成 SSID 辨識",
                    manualTrigger = false
                )
            }
        }
    }

    fun canToggleLocation(context: Context): Boolean {
        val hasSecure = ProfileController.hasWriteSecureSettings(context)
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return hasSecure && hasFine
    }
}
