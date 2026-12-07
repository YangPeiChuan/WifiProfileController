package com.wifiprofilecontroller.app.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.wifiprofilecontroller.app.data.PrefsManager

object VipCallStateMonitor {

    private var isRegistered = false
    private var callbackInstance: CallStateCallback? = null
    @Volatile
    private var sawRingingOrOffhook = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var fallbackIdleCheckRunnable: Runnable? = null

    private class CallStateCallback(
        private val appContext: Context
    ) : TelephonyCallback(), TelephonyCallback.CallStateListener {

        override fun onCallStateChanged(state: Int) {
            val prefs = PrefsManager(appContext)
            when (state) {
                TelephonyManager.CALL_STATE_RINGING,
                TelephonyManager.CALL_STATE_OFFHOOK -> {
                    if (prefs.tempUnmutedForVip) {
                        sawRingingOrOffhook = true
                    }
                }
                TelephonyManager.CALL_STATE_IDLE -> {
                    if (!prefs.tempUnmutedForVip) {
                        sawRingingOrOffhook = false
                        return
                    }
                    val elapsed = System.currentTimeMillis() - prefs.vipUnmuteTimestampMs
                    // 避免在 CallScreeningService 剛標記旗標、系統尚未進入 RINGING 時被首次 IDLE 回呼誤還原
                    if (sawRingingOrOffhook || elapsed > 5000L) {
                        cancelFallbackCheck()
                        sawRingingOrOffhook = false
                        ProfileController.restoreAfterVipCall(appContext)
                    }
                }
            }
        }
    }

    @Synchronized
    fun ensureRegistered(context: Context) {
        val appContext = context.applicationContext
        if (isRegistered) return
        val hasPerm = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) return

        val tm = appContext.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        val cb = CallStateCallback(appContext)
        try {
            tm.registerTelephonyCallback(appContext.mainExecutor, cb)
            callbackInstance = cb
            isRegistered = true
        } catch (_: SecurityException) {
            isRegistered = false
        }
    }

    @Synchronized
    fun onVipUnmuted(context: Context) {
        val appContext = context.applicationContext
        sawRingingOrOffhook = false
        ensureRegistered(appContext)

        // 若極短未接來電未觸發 RINGING 狀態轉換，於 8 秒後確認通話狀態是否已回 IDLE
        cancelFallbackCheck()
        val runnable = Runnable {
            val prefs = PrefsManager(appContext)
            if (!prefs.tempUnmutedForVip) return@Runnable
            val hasPerm = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.READ_PHONE_STATE
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPerm) return@Runnable
            val tm = appContext.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            @Suppress("DEPRECATION")
            if (tm.callState == TelephonyManager.CALL_STATE_IDLE) {
                sawRingingOrOffhook = false
                ProfileController.restoreAfterVipCall(appContext)
            }
        }
        fallbackIdleCheckRunnable = runnable
        mainHandler.postDelayed(runnable, 8000L)
    }

    @Synchronized
    fun unregister(context: Context) {
        cancelFallbackCheck()
        if (!isRegistered) return
        val appContext = context.applicationContext
        val tm = appContext.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        callbackInstance?.let {
            try {
                tm.unregisterTelephonyCallback(it)
            } catch (_: Exception) {
            }
        }
        callbackInstance = null
        isRegistered = false
    }

    private fun cancelFallbackCheck() {
        fallbackIdleCheckRunnable?.let { mainHandler.removeCallbacks(it) }
        fallbackIdleCheckRunnable = null
    }
}
