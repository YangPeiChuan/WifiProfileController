package com.wifiprofilecontroller.app.data

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import com.wifiprofilecontroller.app.util.SsidHelper
import com.wifiprofilecontroller.app.util.UiStateNotifier
import org.json.JSONArray
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class PrefsManager(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var targetSsid: String
        get() = prefs.getString(KEY_TARGET_SSID, "") ?: ""
        set(value) {
            val normalized = SsidHelper.normalize(value) ?: value.trim().removeSurrounding("\"")
            prefs.edit().putString(KEY_TARGET_SSID, normalized).apply()
        }

    /** 目標路由器 IPv6 Link-Local 唯一指紋 (例如 fe80::xxxx:xxff:fexx:xxxx)，存在時可 100% 零開 GPS 辨識 */
    var targetIpv6Gateway: String
        get() = prefs.getString(KEY_TARGET_IPV6_GATEWAY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_TARGET_IPV6_GATEWAY, value.trim().lowercase()).apply()

    /** 目標路由器 IPv4 預設閘道 (例如 192.168.1.1)，用於無 IPv6 時的免開 GPS 前置過濾 */
    var targetIpv4Gateway: String
        get() = prefs.getString(KEY_TARGET_IPV4_GATEWAY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_TARGET_IPV4_GATEWAY, value.trim()).apply()

    /** 目標路由器 IPv4 網段 (例如 192.168.1.0/24)，用於無 IPv6 時的免開 GPS 前置過濾 */
    var targetIpv4Subnet: String
        get() = prefs.getString(KEY_TARGET_IPV4_SUBNET, "") ?: ""
        set(value) = prefs.edit().putString(KEY_TARGET_IPV4_SUBNET, value.trim()).apply()

    /**
     * 當目標路由器無 IPv6 指紋、系統定位關閉且目前 Wi-Fi 通過 IPv4 閘道/網段過濾時，
     * 是否允許自動借開系統定位約 0.5 秒讀取 SSID 後立即自動關回。
     */
    var allowTempLocationPeek: Boolean
        get() = prefs.getBoolean(KEY_ALLOW_TEMP_LOCATION_PEEK, true)
        set(value) = prefs.edit().putBoolean(KEY_ALLOW_TEMP_LOCATION_PEEK, value).apply()

    fun clearRouterFingerprint() {
        prefs.edit()
            .remove(KEY_TARGET_IPV6_GATEWAY)
            .remove(KEY_TARGET_IPV4_GATEWAY)
            .remove(KEY_TARGET_IPV4_SUBNET)
            .apply()
    }

    fun hasTargetConfigured(): Boolean {
        return targetSsid.isNotBlank() || targetIpv6Gateway.isNotBlank()
    }

    /**
     * false = 斷開目標 Wi-Fi 時維持目前鈴聲模式
     * true  = 斷開目標 Wi-Fi 時自動切換為僅震動
     */
    var vibrateOnDisconnect: Boolean
        get() = prefs.getBoolean(KEY_VIBRATE_ON_DISCONNECT, false)
        set(value) = prefs.edit().putBoolean(KEY_VIBRATE_ON_DISCONNECT, value).apply()

    var minRingVolumePercent: Int
        get() = prefs.getInt(KEY_MIN_RING_VOLUME_PERCENT, 70).coerceIn(10, 100)
        set(value) = prefs.edit().putInt(KEY_MIN_RING_VOLUME_PERCENT, value.coerceIn(10, 100)).apply()

    /** 預設 07:20 (440 分鐘) */
    var dayStartMinutes: Int
        get() = prefs.getInt(KEY_DAY_START_MINUTES, 7 * 60 + 20)
        set(value) = prefs.edit().putInt(KEY_DAY_START_MINUTES, value.coerceIn(0, 1439)).apply()

    /** 預設 22:30 (1350 分鐘) */
    var nightStartMinutes: Int
        get() = prefs.getInt(KEY_NIGHT_START_MINUTES, 22 * 60 + 30)
        set(value) = prefs.edit().putInt(KEY_NIGHT_START_MINUTES, value.coerceIn(0, 1439)).apply()

    /** 預設 02:00 (120 分鐘) */
    var saverStartMinutes: Int
        get() = prefs.getInt(KEY_SAVER_START_MINUTES, 2 * 60)
        set(value) = prefs.edit().putInt(KEY_SAVER_START_MINUTES, value.coerceIn(0, 1439)).apply()

    /** 預設 07:00 (420 分鐘) */
    var saverEndMinutes: Int
        get() = prefs.getInt(KEY_SAVER_END_MINUTES, 7 * 60)
        set(value) = prefs.edit().putInt(KEY_SAVER_END_MINUTES, value.coerceIn(0, 1439)).apply()

    var wasConnectedToTargetWifi: Boolean
        get() = prefs.getBoolean(KEY_WAS_CONNECTED_TARGET_WIFI, false)
        set(value) = prefs.edit().putBoolean(KEY_WAS_CONNECTED_TARGET_WIFI, value).apply()

    var tempUnmutedForVip: Boolean
        get() = prefs.getBoolean(KEY_TEMP_UNMUTED_FOR_VIP, false)
        set(value) = prefs.edit().putBoolean(KEY_TEMP_UNMUTED_FOR_VIP, value).apply()

    var vipUnmuteTimestampMs: Long
        get() = prefs.getLong(KEY_VIP_UNMUTE_TIMESTAMP_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_VIP_UNMUTE_TIMESTAMP_MS, value).apply()

    var vipPreviousRingerMode: Int
        get() = prefs.getInt(KEY_VIP_PREV_RINGER_MODE, AudioManager.RINGER_MODE_VIBRATE)
        set(value) = prefs.edit().putInt(KEY_VIP_PREV_RINGER_MODE, value).apply()

    var vipPreviousInterruptionFilter: Int
        get() = prefs.getInt(KEY_VIP_PREV_INTERRUPTION_FILTER, NotificationManager.INTERRUPTION_FILTER_ALL)
        set(value) = prefs.edit().putInt(KEY_VIP_PREV_INTERRUPTION_FILTER, value).apply()

    var batterySaverEnabledByApp: Boolean
        get() = prefs.getBoolean(KEY_BATTERY_SAVER_ENABLED_BY_APP, false)
        set(value) = prefs.edit().putBoolean(KEY_BATTERY_SAVER_ENABLED_BY_APP, value).apply()

    fun getVipNumbers(): List<String> {
        val rawJson = prefs.getString(KEY_VIP_NUMBERS_JSON, "[]") ?: "[]"
        return try {
            val arr = JSONArray(rawJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun setVipNumbers(numbers: List<String>) {
        val arr = JSONArray()
        numbers.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { arr.put(it) }
        prefs.edit().putString(KEY_VIP_NUMBERS_JSON, arr.toString()).apply()
    }

    @Synchronized
    fun appendLog(message: String) {
        val ts = LocalDateTime.now().format(LOG_TIME_FORMATTER)
        val newEntry = "[$ts] $message"
        val existing = getLogs().lines().filter { it.isNotBlank() && it != "尚無觸發紀錄" && it != "紀錄已清除" }
        val updated = (listOf(newEntry) + existing).take(MAX_LOG_LINES).joinToString("\n")
        prefs.edit().putString(KEY_EVENT_LOGS, updated).apply()
        UiStateNotifier.notifyUpdated()
    }

    fun getLogs(): String {
        return prefs.getString(KEY_EVENT_LOGS, "尚無觸發紀錄") ?: "尚無觸發紀錄"
    }

    fun clearLogs() {
        prefs.edit().putString(KEY_EVENT_LOGS, "紀錄已清除").apply()
        UiStateNotifier.notifyUpdated()
    }

    companion object {
        private const val PREFS_NAME = "wifi_profile_controller_prefs"
        private const val KEY_TARGET_SSID = "target_ssid"
        private const val KEY_TARGET_IPV6_GATEWAY = "target_ipv6_gateway"
        private const val KEY_TARGET_IPV4_GATEWAY = "target_ipv4_gateway"
        private const val KEY_TARGET_IPV4_SUBNET = "target_ipv4_subnet"
        private const val KEY_ALLOW_TEMP_LOCATION_PEEK = "allow_temp_location_peek"

        private const val KEY_VIBRATE_ON_DISCONNECT = "vibrate_on_disconnect"
        private const val KEY_MIN_RING_VOLUME_PERCENT = "min_ring_volume_percent"
        private const val KEY_DAY_START_MINUTES = "day_start_minutes"
        private const val KEY_NIGHT_START_MINUTES = "night_start_minutes"
        private const val KEY_SAVER_START_MINUTES = "saver_start_minutes"
        private const val KEY_SAVER_END_MINUTES = "saver_end_minutes"
        private const val KEY_VIP_NUMBERS_JSON = "vip_numbers_json"

        private const val KEY_WAS_CONNECTED_TARGET_WIFI = "was_connected_target_wifi"
        private const val KEY_TEMP_UNMUTED_FOR_VIP = "temp_unmuted_for_vip"
        private const val KEY_VIP_UNMUTE_TIMESTAMP_MS = "vip_unmute_timestamp_ms"
        private const val KEY_VIP_PREV_RINGER_MODE = "vip_prev_ringer_mode"
        private const val KEY_VIP_PREV_INTERRUPTION_FILTER = "vip_prev_interruption_filter"
        private const val KEY_BATTERY_SAVER_ENABLED_BY_APP = "battery_saver_enabled_by_app"
        private const val KEY_EVENT_LOGS = "event_logs"

        private const val MAX_LOG_LINES = 40
        private val LOG_TIME_FORMATTER = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

        fun formatMinutes(totalMinutes: Int): String {
            val h = (totalMinutes / 60).coerceIn(0, 23)
            val m = (totalMinutes % 60).coerceIn(0, 59)
            return "%02d:%02d".format(h, m)
        }
    }
}
