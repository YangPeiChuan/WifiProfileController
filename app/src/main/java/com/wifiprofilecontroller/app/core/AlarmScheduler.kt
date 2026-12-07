package com.wifiprofilecontroller.app.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.wifiprofilecontroller.app.data.PrefsManager
import com.wifiprofilecontroller.app.receiver.ScheduleAlarmReceiver
import java.util.Calendar

object AlarmScheduler {

    const val EXTRA_SLOT_ID = "extra_slot_id"
    const val SLOT_SAVER_START = 1001
    const val SLOT_SAVER_END = 1002
    const val SLOT_DAY_START = 1003
    const val SLOT_NIGHT_START = 1004

    fun scheduleAll(context: Context) {
        val appContext = context.applicationContext
        val prefs = PrefsManager(appContext)
        scheduleSlot(appContext, SLOT_SAVER_START, prefs.saverStartMinutes)
        scheduleSlot(appContext, SLOT_SAVER_END, prefs.saverEndMinutes)
        scheduleSlot(appContext, SLOT_DAY_START, prefs.dayStartMinutes)
        scheduleSlot(appContext, SLOT_NIGHT_START, prefs.nightStartMinutes)
    }

    fun scheduleSlot(context: Context, slotId: Int, minutesOfDay: Int) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAtMillis = computeNextTriggerMillis(minutesOfDay)

        val intent = Intent(appContext, ScheduleAlarmReceiver::class.java).apply {
            action = "com.wifiprofilecontroller.app.ACTION_DAILY_ALARM_$slotId"
            putExtra(EXTRA_SLOT_ID, slotId)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            slotId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            if (alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
        }
    }

    fun slotLabel(slotId: Int): String = when (slotId) {
        SLOT_SAVER_START -> "凌晨省電開啟排程"
        SLOT_SAVER_END -> "凌晨省電結束排程"
        SLOT_DAY_START -> "日間響鈴排程"
        SLOT_NIGHT_START -> "夜間震動排程"
        else -> "每日排程($slotId)"
    }

    fun slotMinutes(prefs: PrefsManager, slotId: Int): Int = when (slotId) {
        SLOT_SAVER_START -> prefs.saverStartMinutes
        SLOT_SAVER_END -> prefs.saverEndMinutes
        SLOT_DAY_START -> prefs.dayStartMinutes
        SLOT_NIGHT_START -> prefs.nightStartMinutes
        else -> prefs.dayStartMinutes
    }

    private fun computeNextTriggerMillis(minutesOfDay: Int): Long {
        val now = System.currentTimeMillis()
        val hour = (minutesOfDay / 60).coerceIn(0, 23)
        val minute = (minutesOfDay % 60).coerceIn(0, 59)

        val calendar = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        // 若目標時間小於或等於當下（預留 1.5 秒緩衝避免同秒重複觸發），排定為隔天同一時間
        if (calendar.timeInMillis <= now + 1500L) {
            calendar.add(Calendar.DAY_OF_YEAR, 1)
        }
        return calendar.timeInMillis
    }
}
