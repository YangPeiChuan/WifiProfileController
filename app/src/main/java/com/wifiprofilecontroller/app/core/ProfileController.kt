package com.wifiprofilecontroller.app.core

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.wifiprofilecontroller.app.data.PrefsManager
import com.wifiprofilecontroller.app.util.UiStateNotifier
import java.time.LocalTime
import kotlin.math.ceil

object ProfileController {

    fun isInTimeWindow(nowMinutes: Int, startMinutes: Int, endMinutes: Int): Boolean {
        if (startMinutes == endMinutes) return false
        return if (startMinutes < endMinutes) {
            nowMinutes in startMinutes until endMinutes
        } else {
            // 跨日區間，例如 22:30 ～ 隔日 07:19 (now >= 22:30 || now < 07:20)
            nowMinutes >= startMinutes || nowMinutes < endMinutes
        }
    }

    @Synchronized
    fun evaluateAll(
        context: Context,
        reason: String,
        manualTrigger: Boolean = false
    ) {
        val appContext = context.applicationContext
        val prefs = PrefsManager(appContext)
        val now = LocalTime.now()
        val nowMinutes = now.hour * 60 + now.minute

        val wifiEval = TargetWifiMatcher.evaluate(
            context = appContext,
            allowTriggerAsyncPeek = true
        )

        // 若剛連上通過前置過濾的 Wi-Fi、正在等待 DHCP 完成或 0.5 秒瞬開定位回呼，暫不誤判為斷線
        if (wifiEval.isPendingAsyncResolution && !manualTrigger) {
            UiStateNotifier.notifyUpdated()
            return
        }

        val isConnectedToTarget = wifiEval.isConnectedToTarget
        val wasConnected = prefs.wasConnectedToTargetWifi
        val justDisconnectedFromTarget = wasConnected && !isConnectedToTarget
        prefs.wasConnectedToTargetWifi = isConnectedToTarget

        val actions = mutableListOf<String>()

        // 1. 鈴聲與震動評估
        if (prefs.tempUnmutedForVip) {
            actions.add("VIP 通話強制響鈴中（暫不變更鈴聲）")
        } else if (isConnectedToTarget) {
            val isNightVibrate = isInTimeWindow(
                nowMinutes = nowMinutes,
                startMinutes = prefs.nightStartMinutes,
                endMinutes = prefs.dayStartMinutes
            )
            if (isNightVibrate) {
                if (setRingerModeSafe(appContext, AudioManager.RINGER_MODE_VIBRATE, prefs)) {
                    actions.add("夜間時段切為震動")
                }
            } else {
                val changedMode = setRingerModeSafe(appContext, AudioManager.RINGER_MODE_NORMAL, prefs)
                val adjustedVol = ensureMinRingVolume(appContext, prefs.minRingVolumePercent)
                if (changedMode || adjustedVol) {
                    actions.add("日間時段切為響鈴(>=${prefs.minRingVolumePercent}%)")
                }
            }
        } else if (justDisconnectedFromTarget || (manualTrigger && prefs.hasTargetConfigured())) {
            if (prefs.vibrateOnDisconnect) {
                if (setRingerModeSafe(appContext, AudioManager.RINGER_MODE_VIBRATE, prefs)) {
                    actions.add("未連線目標 Wi-Fi -> 切為僅震動")
                }
            } else if (justDisconnectedFromTarget) {
                actions.add("斷開目標 Wi-Fi -> 維持目前鈴聲")
            }
        }

        // 2. 凌晨自動省電模式評估（限連上目標 Wi-Fi 時生效）
        val inSaverWindow = isInTimeWindow(
            nowMinutes = nowMinutes,
            startMinutes = prefs.saverStartMinutes,
            endMinutes = prefs.saverEndMinutes
        )
        if (isConnectedToTarget && inSaverWindow) {
            val charging = isDeviceCharging(appContext)
            if (!charging) {
                if (setLowPowerMode(appContext, enable = true, prefs = prefs)) {
                    prefs.batterySaverEnabledByApp = true
                    actions.add("凌晨未充電 -> 已開啟省電模式")
                }
            } else if (manualTrigger) {
                actions.add("充電中（暫不開啟凌晨省電）")
            }
        } else {
            if (prefs.batterySaverEnabledByApp) {
                if (setLowPowerMode(appContext, enable = false, prefs = prefs)) {
                    prefs.batterySaverEnabledByApp = false
                    actions.add("離開凌晨時段或斷開目標 Wi-Fi -> 已關閉省電模式")
                } else if (!isBatterySaverActive(appContext)) {
                    prefs.batterySaverEnabledByApp = false
                }
            }
        }

        if (actions.isNotEmpty() || manualTrigger) {
            val matchDesc = when (wifiEval.source) {
                WifiMatchSource.MATCHED_IPV6_FINGERPRINT ->
                    "命中IPv6指紋(${wifiEval.currentSsid ?: prefs.targetSsid.ifBlank { "免GPS" }})"
                WifiMatchSource.MATCHED_SSID ->
                    "命中SSID(${wifiEval.currentSsid})"
                WifiMatchSource.REJECTED_IPV4_PREFILTER ->
                    "非目標網段(${wifiEval.fingerprint?.ipv4Gateway ?: "未知"}，零開GPS排除)"
                WifiMatchSource.REJECTED_IPV6_MISMATCH ->
                    "非目標IPv6指紋(零開GPS排除)"
                WifiMatchSource.REJECTED_SSID_MISMATCH ->
                    "非目標Wi-Fi(${wifiEval.currentSsid})"
                WifiMatchSource.DISCONNECTED ->
                    "未連Wi-Fi"
                WifiMatchSource.UNIDENTIFIED_LOCATION_OFF ->
                    "定位關閉且未啟用借開定位"
                WifiMatchSource.PENDING_HANDSHAKE_OR_PEEK ->
                    "正在辨識Wi-Fi..."
                WifiMatchSource.NOT_CONFIGURED ->
                    "尚未設定目標Wi-Fi"
            }
            val summary = if (actions.isEmpty()) "狀態已符合規則，無須切換" else actions.joinToString("；")
            prefs.appendLog("[$reason | $matchDesc] $summary")
        } else {
            UiStateNotifier.notifyUpdated()
        }
    }

    @Synchronized
    fun restoreAfterVipCall(context: Context) {
        val appContext = context.applicationContext
        val prefs = PrefsManager(appContext)
        if (!prefs.tempUnmutedForVip) return

        prefs.tempUnmutedForVip = false
        prefs.vipUnmuteTimestampMs = 0L

        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val prevFilter = prefs.vipPreviousInterruptionFilter
        if (nm.isNotificationPolicyAccessGranted &&
            prevFilter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL
        ) {
            try {
                nm.setInterruptionFilter(prevFilter)
            } catch (_: Exception) {
            }
        }

        val wifiEval = TargetWifiMatcher.evaluate(appContext, allowTriggerAsyncPeek = false)
        if (wifiEval.isConnectedToTarget) {
            prefs.appendLog("VIP 通話結束 -> 依目前時段與目標 Wi-Fi 重新評估模式")
            evaluateAll(appContext, reason = "VIP通話結束恢復", manualTrigger = false)
        } else {
            val prevMode = prefs.vipPreviousRingerMode
            setRingerModeSafe(appContext, prevMode, prefs)
            prefs.appendLog("VIP 通話結束 -> 已切回原本模式(${ringerModeLabel(prevMode)})")
        }
    }

    fun setRingerModeSafe(context: Context, targetMode: Int, prefs: PrefsManager): Boolean {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (audioManager.ringerMode == targetMode) return false

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted &&
            (audioManager.ringerMode == AudioManager.RINGER_MODE_SILENT || targetMode == AudioManager.RINGER_MODE_SILENT)
        ) {
            prefs.appendLog("缺少「勿擾存取權」，無法從靜音/勿擾切換鈴聲模式")
            return false
        }

        return try {
            audioManager.ringerMode = targetMode
            true
        } catch (se: SecurityException) {
            prefs.appendLog("切換鈴聲失敗（請確認勿擾存取權）：${se.message}")
            false
        }
    }

    fun ensureMinRingVolume(context: Context, minPercent: Int, forceExact: Boolean = false): Boolean {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_RING)
        if (maxVol <= 0) return false
        val targetVol = ceil(maxVol * (minPercent.coerceIn(10, 100) / 100.0))
            .toInt()
            .coerceIn(1, maxVol)
        val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_RING)
        if (forceExact && currentVol != targetVol || (!forceExact && currentVol < targetVol)) {
            return try {
                audioManager.setStreamVolume(AudioManager.STREAM_RING, targetVol, 0)
                true
            } catch (_: SecurityException) {
                false
            }
        }
        return false
    }

    fun isDeviceCharging(context: Context): Boolean {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return false
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        return status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            plugged != 0
    }

    fun isBatterySaverActive(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isPowerSaveMode) return true
        return try {
            Settings.Global.getInt(context.contentResolver, "low_power", 0) == 1
        } catch (_: Exception) {
            false
        }
    }

    fun hasWriteSecureSettings(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun setLowPowerMode(context: Context, enable: Boolean, prefs: PrefsManager): Boolean {
        if (!hasWriteSecureSettings(context)) {
            prefs.appendLog("缺少 WRITE_SECURE_SETTINGS 權限，無法自動切換省電模式")
            return false
        }
        val targetVal = if (enable) 1 else 0
        val currentVal = try {
            Settings.Global.getInt(context.contentResolver, "low_power", 0)
        } catch (_: Exception) {
            -1
        }
        if (currentVal == targetVal) return false

        return try {
            Settings.Global.putInt(context.contentResolver, "low_power", targetVal)
        } catch (e: SecurityException) {
            prefs.appendLog("寫入省電模式失敗：${e.message}")
            false
        }
    }

    fun ringerModeLabel(mode: Int): String = when (mode) {
        AudioManager.RINGER_MODE_NORMAL -> "一般響鈴 (NORMAL)"
        AudioManager.RINGER_MODE_VIBRATE -> "僅震動 (VIBRATE)"
        AudioManager.RINGER_MODE_SILENT -> "靜音 (SILENT)"
        else -> "未知 ($mode)"
    }
}
