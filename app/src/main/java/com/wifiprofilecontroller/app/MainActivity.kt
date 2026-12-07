package com.wifiprofilecontroller.app

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.button.MaterialButton
import com.wifiprofilecontroller.app.core.AlarmScheduler
import com.wifiprofilecontroller.app.core.ProfileController
import com.wifiprofilecontroller.app.core.VipCallStateMonitor
import com.wifiprofilecontroller.app.data.PrefsManager
import com.wifiprofilecontroller.app.databinding.ActivityMainBinding
import com.wifiprofilecontroller.app.service.WifiMonitorService
import com.wifiprofilecontroller.app.util.PhoneNormalizer
import com.wifiprofilecontroller.app.util.SsidHelper
import com.wifiprofilecontroller.app.util.UiStateNotifier

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrefsManager

    private val uiRefreshListener: () -> Unit = {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                refreshStatusAndLogs()
            }
        }
    }

    private val requestFineLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            WifiMonitorService.startIfPermitted(this)
            if (!hasBackgroundLocation()) {
                Toast.makeText(this, "請接著在設定中選擇「永遠允許」定位權限", Toast.LENGTH_LONG).show()
                requestBackgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
        }
        refreshPermissionsUi()
        refreshStatusAndLogs()
    }

    private val requestBackgroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        WifiMonitorService.startIfPermitted(this)
        refreshPermissionsUi()
        refreshStatusAndLogs()
    }

    private val requestPhoneAndNotifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        VipCallStateMonitor.ensureRegistered(this)
        refreshPermissionsUi()
    }

    private val requestCallScreeningRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshPermissionsUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PrefsManager(this)

        applyEdgeToEdgeInsets()
        initFormValues()
        bindActions()

        // 啟動時確保排程與背景服務（若已授權）就緒
        AlarmScheduler.scheduleAll(this)
        WifiMonitorService.startIfPermitted(this)
        VipCallStateMonitor.ensureRegistered(this)
    }

    override fun onResume() {
        super.onResume()
        UiStateNotifier.addListener(uiRefreshListener)
        WifiMonitorService.startIfPermitted(this)
        VipCallStateMonitor.ensureRegistered(this)
        AlarmScheduler.scheduleAll(this)
        refreshPermissionsUi()
        refreshStatusAndLogs()
    }

    override fun onPause() {
        UiStateNotifier.removeListener(uiRefreshListener)
        super.onPause()
    }

    private fun applyEdgeToEdgeInsets() {
        val basePadding = (16 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.contentContainer) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.updatePadding(
                left = basePadding + bars.left,
                top = basePadding + bars.top,
                right = basePadding + bars.right,
                bottom = basePadding + bars.bottom
            )
            insets
        }
    }

    private fun initFormValues() {
        binding.etTargetSsid.setText(prefs.targetSsid)
        binding.switchVibrateOnDisconnect.isChecked = prefs.vibrateOnDisconnect
        updateDisconnectPolicyDesc(prefs.vibrateOnDisconnect)

        val vol = prefs.minRingVolumePercent
        binding.sliderRingVolume.value = ((vol / 5) * 5).coerceIn(10, 100).toFloat()
        binding.tvVolumeLabel.text = "切回響鈴最低音量保障：$vol%"

        refreshScheduleButtonsText()
        renderVipList()
    }

    private fun bindActions() {
        // 立即重新評估狀態
        binding.btnEvaluateNow.setOnClickListener {
            saveTargetSsidFromInput(silent = true)
            AlarmScheduler.scheduleAll(this)
            WifiMonitorService.startIfPermitted(this)
            VipCallStateMonitor.ensureRegistered(this)
            ProfileController.evaluateAll(
                context = this,
                reason = "手動點擊立即重新評估",
                manualTrigger = true
            )
            refreshPermissionsUi()
            refreshStatusAndLogs()
            Toast.makeText(this, "已完成狀態評估與排程同步", Toast.LENGTH_SHORT).show()
        }

        // 1. 權限按鈕
        binding.btnPermDnd.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }

        binding.btnPermExactAlarm.setOnClickListener {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!am.canScheduleExactAlarms()) {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } else {
                Toast.makeText(this, "精準鬧鐘權限已授權", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnPermBgLocation.setOnClickListener {
            if (!hasFineLocation()) {
                requestFineLocationLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            } else if (!hasBackgroundLocation()) {
                requestBackgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            } else {
                openAppDetailsSettings()
            }
        }

        binding.btnPermCallRole.setOnClickListener {
            val rm = getSystemService(Context.ROLE_SERVICE) as RoleManager
            if (rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) &&
                !rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
            ) {
                requestCallScreeningRoleLauncher.launch(
                    rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
                )
            } else {
                Toast.makeText(this, "已持有來電過濾角色", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnPermPhoneAndNotif.setOnClickListener {
            if (!hasPhoneAndNotifPermissions()) {
                requestPhoneAndNotifLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_PHONE_STATE,
                        Manifest.permission.POST_NOTIFICATIONS
                    )
                )
            } else {
                openAppDetailsSettings()
            }
        }

        binding.btnCopyAdb.setOnClickListener {
            val cmd = "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("adb_grant", cmd))
            Toast.makeText(this, "已複製 ADB 授權指令", Toast.LENGTH_SHORT).show()
        }

        // 2. Wi-Fi SSID 設定
        binding.btnFetchCurrentWifi.setOnClickListener {
            if (!hasFineLocation()) {
                Toast.makeText(this, "Android 讀取 Wi-Fi SSID 需先授予精確定位權限", Toast.LENGTH_LONG).show()
                requestFineLocationLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
                return@setOnClickListener
            }
            if (!isSystemLocationEnabled()) {
                Toast.makeText(this, "請開啟手機系統「定位服務 (Location)」，否則 Android 會隱藏 SSID", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                return@setOnClickListener
            }

            val currentSsid = SsidHelper.resolveCurrentSsid(this)
            if (currentSsid != null) {
                binding.etTargetSsid.setText(currentSsid)
                prefs.targetSsid = currentSsid
                ProfileController.evaluateAll(this, reason = "抓取並設定目標 Wi-Fi", manualTrigger = true)
                refreshStatusAndLogs()
                Toast.makeText(this, "已帶入並儲存目前 Wi-Fi：$currentSsid", Toast.LENGTH_SHORT).show()
            } else if (!SsidHelper.isWifiConnected(this)) {
                Toast.makeText(this, "目前未連上任何 Wi-Fi", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "暫無法讀取 SSID，請確認已授予定位權限且系統定位已開啟", Toast.LENGTH_LONG).show()
            }
        }

        binding.btnSaveSsid.setOnClickListener {
            saveTargetSsidFromInput(silent = false)
        }

        binding.switchVibrateOnDisconnect.setOnCheckedChangeListener { _, isChecked ->
            prefs.vibrateOnDisconnect = isChecked
            updateDisconnectPolicyDesc(isChecked)
            prefs.appendLog(
                if (isChecked) "設定變更：斷開目標 Wi-Fi 時自動切換為僅震動"
                else "設定變更：斷開目標 Wi-Fi 時維持目前鈴聲模式"
            )
        }

        // 3. 時段與音量設定
        binding.btnPickDayStart.setOnClickListener {
            showMinutesPicker("日間響鈴起始時間", prefs.dayStartMinutes) { newMinutes ->
                prefs.dayStartMinutes = newMinutes
                refreshScheduleButtonsText()
                AlarmScheduler.scheduleAll(this)
                ProfileController.evaluateAll(this, "更新日間響鈴時間(${PrefsManager.formatMinutes(newMinutes)})", true)
            }
        }

        binding.btnPickNightStart.setOnClickListener {
            showMinutesPicker("夜間震動起始時間", prefs.nightStartMinutes) { newMinutes ->
                prefs.nightStartMinutes = newMinutes
                refreshScheduleButtonsText()
                AlarmScheduler.scheduleAll(this)
                ProfileController.evaluateAll(this, "更新夜間震動時間(${PrefsManager.formatMinutes(newMinutes)})", true)
            }
        }

        binding.btnPickSaverStart.setOnClickListener {
            showMinutesPicker("凌晨自動省電開啟時間", prefs.saverStartMinutes) { newMinutes ->
                prefs.saverStartMinutes = newMinutes
                refreshScheduleButtonsText()
                AlarmScheduler.scheduleAll(this)
                ProfileController.evaluateAll(this, "更新省電開啟時間(${PrefsManager.formatMinutes(newMinutes)})", true)
            }
        }

        binding.btnPickSaverEnd.setOnClickListener {
            showMinutesPicker("凌晨自動省電結束時間", prefs.saverEndMinutes) { newMinutes ->
                prefs.saverEndMinutes = newMinutes
                refreshScheduleButtonsText()
                AlarmScheduler.scheduleAll(this)
                ProfileController.evaluateAll(this, "更新省電結束時間(${PrefsManager.formatMinutes(newMinutes)})", true)
            }
        }

        binding.sliderRingVolume.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                val pct = value.toInt()
                prefs.minRingVolumePercent = pct
                binding.tvVolumeLabel.text = "切回響鈴最低音量保障：$pct%"
            }
        }

        // 4. VIP 白名單管理
        binding.btnAddVip.setOnClickListener {
            val raw = binding.etVipNumber.text?.toString()?.trim().orEmpty()
            val normalizedKey = PhoneNormalizer.normalizeKey(raw)
            if (normalizedKey.isEmpty()) {
                Toast.makeText(this, "請輸入有效的電話號碼（至少 6 碼數字）", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val currentList = prefs.getVipNumbers().toMutableList()
            if (currentList.any { PhoneNormalizer.normalizeKey(it) == normalizedKey }) {
                Toast.makeText(this, "此號碼（比對碼 $normalizedKey）已在白名單中", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            currentList.add(raw)
            prefs.setVipNumbers(currentList)
            binding.etVipNumber.setText("")
            renderVipList()
            prefs.appendLog("新增 VIP 白名單號碼：$raw (比對末碼: $normalizedKey)")
        }

        // 5. 清除紀錄
        binding.btnClearLogs.setOnClickListener {
            prefs.clearLogs()
            refreshStatusAndLogs()
        }
    }

    private fun saveTargetSsidFromInput(silent: Boolean) {
        val input = binding.etTargetSsid.text?.toString()?.trim().orEmpty()
        prefs.targetSsid = input
        binding.etTargetSsid.setText(prefs.targetSsid)
        if (!silent) {
            ProfileController.evaluateAll(this, reason = "儲存目標 SSID (${prefs.targetSsid})", manualTrigger = true)
            Toast.makeText(this, "已儲存目標 Wi-Fi：${prefs.targetSsid.ifEmpty { "(未設定)" }}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateDisconnectPolicyDesc(vibrateOnDisconnect: Boolean) {
        binding.tvDisconnectPolicyDesc.text = if (vibrateOnDisconnect) {
            "目前策略：斷開目標 Wi-Fi 時 -> 自動切換為僅震動"
        } else {
            "目前策略：斷開目標 Wi-Fi 時 -> 維持目前鈴聲模式"
        }
    }

    private fun refreshScheduleButtonsText() {
        binding.btnPickDayStart.text = "日間響鈴：${PrefsManager.formatMinutes(prefs.dayStartMinutes)}"
        binding.btnPickNightStart.text = "夜間震動：${PrefsManager.formatMinutes(prefs.nightStartMinutes)}"
        binding.btnPickSaverStart.text = "省電開啟：${PrefsManager.formatMinutes(prefs.saverStartMinutes)}"
        binding.btnPickSaverEnd.text = "省電關閉：${PrefsManager.formatMinutes(prefs.saverEndMinutes)}"
    }

    private fun showMinutesPicker(title: String, currentMinutes: Int, onPicked: (Int) -> Unit) {
        val h = (currentMinutes / 60).coerceIn(0, 23)
        val m = (currentMinutes % 60).coerceIn(0, 59)
        TimePickerDialog(
            this,
            { _, selectedHour, selectedMinute ->
                onPicked(selectedHour * 60 + selectedMinute)
            },
            h,
            m,
            true
        ).apply {
            setTitle(title)
            show()
        }
    }

    private fun renderVipList() {
        binding.vipListContainer.removeAllViews()
        val numbers = prefs.getVipNumbers()
        if (numbers.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "尚未新增任何 VIP 白名單號碼"
                alpha = 0.6f
                setPadding(0, 8, 0, 4)
            }
            binding.vipListContainer.addView(emptyTv)
            return
        }

        val density = resources.displayMetrics.density
        numbers.forEach { number ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (4 * density).toInt(), 0, (4 * density).toInt())
            }
            val normKey = PhoneNormalizer.normalizeKey(number)
            val label = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = "$number   (比對碼: $normKey)"
            }
            val delBtn = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = "刪除"
                setOnClickListener {
                    val updated = prefs.getVipNumbers().filterNot { it == number }
                    prefs.setVipNumbers(updated)
                    renderVipList()
                    prefs.appendLog("移除 VIP 白名單號碼：$number")
                }
            }
            row.addView(label)
            row.addView(delBtn)
            binding.vipListContainer.addView(row)
        }
    }

    private fun refreshStatusAndLogs() {
        val currentSsid = SsidHelper.resolveCurrentSsid(this)
        val targetSsid = prefs.targetSsid
        val wifiConnected = SsidHelper.isWifiConnected(this)
        val locationOn = isSystemLocationEnabled()

        val wifiDesc = when {
            currentSsid != null && targetSsid.isNotBlank() && currentSsid == targetSsid ->
                "$currentSsid ✅ (已連上目標 Wi-Fi)"
            currentSsid != null ->
                "$currentSsid (非目標 Wi-Fi，目標: ${targetSsid.ifBlank { "未設定" }})"
            wifiConnected && !locationOn ->
                "已連 Wi-Fi，但系統「定位」未開啟（無法讀取 SSID）"
            wifiConnected ->
                "已連 Wi-Fi，等待定位權限讀取 SSID"
            else ->
                "未連線 Wi-Fi"
        }
        binding.tvCurrentWifi.text = "連線 Wi-Fi：$wifiDesc"

        binding.tvServiceStatus.text = if (WifiMonitorService.isRunning) {
            "背景監聽服務：✅ 運行中（靜音最小化常駐）"
        } else {
            "背景監聽服務：⚠️ 未啟動（授予定位權限後自動啟動）"
        }

        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val curVol = am.getStreamVolume(AudioManager.STREAM_RING)
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_RING).coerceAtLeast(1)
        val volPct = (curVol * 100) / maxVol
        val vipFlag = if (prefs.tempUnmutedForVip) " [VIP來電強制響鈴中]" else ""
        binding.tvRingerStatus.text =
            "目前鈴聲模式：${ProfileController.ringerModeLabel(am.ringerMode)} (音量 $curVol/$maxVol, 約 $volPct%)$vipFlag"

        val saverActive = ProfileController.isBatterySaverActive(this)
        val charging = ProfileController.isDeviceCharging(this)
        val byAppTag = if (prefs.batterySaverEnabledByApp) " [由本 App 凌晨自動開啟]" else ""
        val chargeTag = if (charging) " (充電中)" else " (未充電)"
        binding.tvBatterySaverStatus.text =
            "省電模式狀態：${if (saverActive) "開啟" else "關閉"}$byAppTag$chargeTag"

        binding.tvEventLogs.text = prefs.getLogs()
    }

    private fun refreshPermissionsUi() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val dndOk = nm.isNotificationPolicyAccessGranted
        binding.tvPermDnd.text = "1. 勿擾存取權：${statusBadge(dndOk)}"
        binding.btnPermDnd.isEnabled = !dndOk
        binding.btnPermDnd.text = if (dndOk) "已授權" else "前往設定"

        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val exactOk = alarmManager.canScheduleExactAlarms()
        binding.tvPermExactAlarm.text = "2. 精準鬧鐘權限：${statusBadge(exactOk)}"
        binding.btnPermExactAlarm.isEnabled = !exactOk
        binding.btnPermExactAlarm.text = if (exactOk) "已授權" else "前往設定"

        val fineOk = hasFineLocation()
        val bgOk = fineOk && hasBackgroundLocation()
        binding.tvPermBgLocation.text = when {
            bgOk -> "3. 永遠允許定位：✅ 已授權"
            fineOk -> "3. 永遠允許定位：⚠️ 僅前景（請選永遠允許）"
            else -> "3. 永遠允許定位：❌ 未授權"
        }
        binding.btnPermBgLocation.isEnabled = !bgOk
        binding.btnPermBgLocation.text = when {
            bgOk -> "已授權"
            fineOk -> "設為永遠允許"
            else -> "授予定位"
        }

        val rm = getSystemService(Context.ROLE_SERVICE) as RoleManager
        val roleOk = rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        binding.tvPermCallRole.text = "4. 來電過濾角色：${statusBadge(roleOk)}"
        binding.btnPermCallRole.isEnabled = !roleOk
        binding.btnPermCallRole.text = if (roleOk) "已授權" else "設為預設"

        val phoneNotifOk = hasPhoneAndNotifPermissions()
        binding.tvPermPhoneAndNotif.text = "5. 通話狀態與通知權限：${statusBadge(phoneNotifOk)}"
        binding.btnPermPhoneAndNotif.isEnabled = !phoneNotifOk
        binding.btnPermPhoneAndNotif.text = if (phoneNotifOk) "已授權" else "請求授權"

        val secureOk = ProfileController.hasWriteSecureSettings(this)
        binding.tvPermSecureSettings.text = "6. 安全設定寫入權限：${statusBadge(secureOk)}"
        if (secureOk) {
            binding.tvAdbCommandHint.visibility = View.GONE
            binding.btnCopyAdb.isEnabled = false
            binding.btnCopyAdb.text = "已授權"
        } else {
            val cmd = "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
            binding.tvAdbCommandHint.text = "請連接電腦執行 deploy.ps1 或以下 ADB 指令：\n$cmd"
            binding.tvAdbCommandHint.visibility = View.VISIBLE
            binding.btnCopyAdb.isEnabled = true
            binding.btnCopyAdb.text = "複製ADB指令"
        }
    }

    private fun statusBadge(granted: Boolean): String = if (granted) "✅ 已授權" else "❌ 未授權"

    private fun hasFineLocation(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasBackgroundLocation(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasPhoneAndNotifPermissions(): Boolean {
        val phoneOk = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        val notifOk = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        return phoneOk && notifOk
    }

    private fun isSystemLocationEnabled(): Boolean {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return lm.isLocationEnabled
    }

    private fun openAppDetailsSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        startActivity(intent)
    }
}
