package com.wifiprofilecontroller.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wifiprofilecontroller.app.core.AlarmScheduler
import com.wifiprofilecontroller.app.core.ProfileController
import com.wifiprofilecontroller.app.data.PrefsManager
import com.wifiprofilecontroller.app.service.WifiMonitorService

class ScheduleAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val appContext = context.applicationContext
        val slotId = intent?.getIntExtra(AlarmScheduler.EXTRA_SLOT_ID, -1) ?: -1
        val prefs = PrefsManager(appContext)

        if (slotId != -1) {
            // 自動排定隔天同一時間
            AlarmScheduler.scheduleSlot(
                context = appContext,
                slotId = slotId,
                minutesOfDay = AlarmScheduler.slotMinutes(prefs, slotId)
            )
        } else {
            AlarmScheduler.scheduleAll(appContext)
        }

        WifiMonitorService.startIfPermitted(appContext)
        ProfileController.evaluateAll(
            context = appContext,
            reason = AlarmScheduler.slotLabel(slotId),
            manualTrigger = false
        )
    }
}
