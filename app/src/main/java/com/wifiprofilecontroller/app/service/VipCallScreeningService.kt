package com.wifiprofilecontroller.app.service

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.telecom.Call
import android.telecom.CallScreeningService
import com.wifiprofilecontroller.app.core.ProfileController
import com.wifiprofilecontroller.app.core.VipCallStateMonitor
import com.wifiprofilecontroller.app.data.PrefsManager
import com.wifiprofilecontroller.app.util.PhoneNormalizer

class VipCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        val isIncoming = callDetails.callDirection == Call.Details.DIRECTION_INCOMING
        val rawNumber = callDetails.handle?.schemeSpecificPart

        // 立即放行來電，不阻塞正常系統響鈴流程
        respondToCall(callDetails, CallResponse.Builder().build())

        if (!isIncoming || rawNumber.isNullOrBlank()) return

        val prefs = PrefsManager(applicationContext)
        val whitelist = prefs.getVipNumbers()
        if (whitelist.isEmpty()) return

        if (!PhoneNormalizer.isVipMatch(rawNumber, whitelist)) {
            return
        }

        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val currentMode = audioManager.ringerMode
        if (currentMode == AudioManager.RINGER_MODE_VIBRATE ||
            currentMode == AudioManager.RINGER_MODE_SILENT
        ) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            prefs.vipPreviousRingerMode = currentMode
            prefs.vipPreviousInterruptionFilter = nm.currentInterruptionFilter
            prefs.vipUnmuteTimestampMs = System.currentTimeMillis()
            prefs.tempUnmutedForVip = true

            // 若目前開啟了系統勿擾模式，先暫時解除勿擾過濾以確保來電可正常響鈴
            if (nm.isNotificationPolicyAccessGranted &&
                nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
            ) {
                try {
                    nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                } catch (_: Exception) {
                }
            }

            val switched = ProfileController.setRingerModeSafe(
                context = applicationContext,
                targetMode = AudioManager.RINGER_MODE_NORMAL,
                prefs = prefs
            )
            ProfileController.ensureMinRingVolume(
                context = applicationContext,
                minPercent = prefs.minRingVolumePercent,
                forceExact = true
            )

            VipCallStateMonitor.onVipUnmuted(applicationContext)

            val masked = maskPhoneNumber(rawNumber)
            if (switched) {
                prefs.appendLog("VIP 來電命中 ($masked) -> 已暫時強制切換為響鈴 (${prefs.minRingVolumePercent}%)")
            } else {
                prefs.tempUnmutedForVip = false
                prefs.appendLog("VIP 來電命中 ($masked)，但切換響鈴失敗（請確認勿擾存取權）")
            }
        } else {
            val masked = maskPhoneNumber(rawNumber)
            prefs.appendLog("VIP 來電命中 ($masked) -> 目前已是一般響鈴模式")
        }
    }

    private fun maskPhoneNumber(number: String): String {
        val clean = number.trim()
        if (clean.length <= 4) return clean
        return "*".repeat((clean.length - 4).coerceAtMost(6)) + clean.takeLast(4)
    }
}
