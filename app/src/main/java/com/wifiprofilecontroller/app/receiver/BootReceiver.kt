package com.wifiprofilecontroller.app.receiver

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wifiprofilecontroller.app.core.AlarmScheduler
import com.wifiprofilecontroller.app.core.ProfileController
import com.wifiprofilecontroller.app.data.PrefsManager
import com.wifiprofilecontroller.app.service.WifiMonitorService

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appContext = context.applicationContext

        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                AlarmScheduler.scheduleAll(appContext)
                WifiMonitorService.startIfPermitted(appContext)
                PrefsManager(appContext).appendLog("系統啟動/套件更新 -> 已重新啟動服務與每日四組排程")
                ProfileController.evaluateAll(
                    context = appContext,
                    reason = "開機/更新自動恢復評估",
                    manualTrigger = false
                )
            }
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                AlarmScheduler.scheduleAll(appContext)
                PrefsManager(appContext).appendLog("精準鬧鐘權限變更 -> 已重新排定每日四組排程")
            }
        }
    }
}
