# WifiProfileController

專為 **Pixel 7 Pro（Android 13 ～ Android 15，`minSdk 33` / `targetSdk 35`）** 設計的極簡、超低耗電 Wi-Fi 情境自動化控制 App。

透過系統原生事件推播監聽指定 Wi-Fi（例如住家或辦公室 SSID），自動依時段切換鈴聲與震動、在夜間允許 VIP 白名單來電強制響鈴，並於凌晨未充電時自動開啟系統省電模式。

---

## 一、核心功能

1. **指定 Wi-Fi 即時監聽**
   - 支援手動輸入目標 SSID，或點擊「抓取目前連線 Wi-Fi」一鍵帶入。
   - 採用 `IMPORTANCE_MIN` 靜音最小化 Foreground Service 搭配 `ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO)` 即時偵測連線與斷線。
   - 可選擇斷開目標 Wi-Fi 時的策略：**維持目前鈴聲模式** 或 **自動切換為僅震動**。
2. **鈴聲與震動時段控制（限連上目標 Wi-Fi 時生效）**
   - **日間時段（預設 `07:20 ～ 22:29`）**：自動切換為一般響鈴（`RINGER_MODE_NORMAL`），並確保鈴聲音量不低於設定百分比（預設 `70%`）。
   - **夜間時段（預設 `22:30 ～ 隔日 07:19`）**：自動切換為僅震動（`RINGER_MODE_VIBRATE`），完整支援跨午夜時間區間判斷。
3. **VIP 號碼來電強制響鈴（白名單）**
   - 透過 Android 原生 `CallScreeningService` 在系統響鈴前即時比對來電號碼。
   - 自動清理空白、`-`、`(`、`)` 並正規化台灣門號 `+886`、`886` 與 `09` 開頭格式（統一比對末 9 碼，亦相容市話長度）。
   - 命中白名單且手機處於震動或靜音（含勿擾過濾）時，立即暫時解除勿擾並強制切換為響鈴；搭配 `TelephonyCallback.CallStateListener` 於通話結束或未接掛斷（`CALL_STATE_IDLE`）後自動還原原本模式。
4. **凌晨自動省電模式（限連上目標 Wi-Fi 時生效）**
   - **凌晨時段（預設 `02:00 ～ 06:59`）**：若連上目標 Wi-Fi 且**未在充電中**，自動寫入 `Settings.Global` (`low_power = 1`) 開啟系統省電模式；若在該時段內拔除充電線（`ACTION_POWER_DISCONNECTED`）也會即時補觸發。
   - **離開時段（預設 `07:00`）或斷開目標 Wi-Fi**：僅在省電模式是由本 App 自動開啟（`batterySaverEnabledByApp == true`）時才自動關閉，絕不誤關使用者平時手動開啟的省電模式。
5. **精準排程與重開機自動恢復**
   - 使用 `AlarmManager.setExactAndAllowWhileIdle()` 針對每日四個時間點建立精準排程，每次觸發後自動排定隔日同一時間。
   - 支援 `BOOT_COMPLETED` 與 `MY_PACKAGE_REPLACED`，手機重開機或更新 APK 後自動恢復前景監聽、四組排程與當下狀態評估。

---

## 二、耗電量與省電設計說明

本專案以「整日背景常駐幾乎零耗電（預估 `< 0.3% ～ 0.8%` / 日）」為設計原則：

1. **零 GPS 硬體喚醒**：雖然宣告 `foregroundServiceType="location"` 與定位權限，但這僅是 Android 12+ 讀取背景 Wi-Fi SSID 的系統權限門檻，程式內**完全沒有請求任何 GPS / Location Provider 定位更新**。
2. **純事件驅動與 RSSI 防抖去重**：不跑任何背景輪詢（Polling）或 `WakeLock`；且在 `WifiMonitorService` 針對 SSID 做狀態去重，避免 Wi-Fi 訊號強弱（RSSI）跳動時重複喚醒規則評估。
3. **每日僅 4 次毫秒級排程喚醒**：`AlarmManager` 每日僅在四個時間切換點喚醒 CPU，單次執行小於 20ms，其餘時間手機正常進入 Doze 深度休眠。

---

## 三、編譯、安裝與首次設定

### 1. 環境需求
- **JDK 17**（例如 Microsoft OpenJDK 17）
- **Android SDK Platform 35**、Build-Tools 35.0.0 與 Platform-Tools（`adb`）

### 2. 本地編譯指令
```powershell
# 執行單元測試並編譯 Debug APK
.\gradlew.bat testDebugUnitTest assembleDebug
```
編譯產物路徑：`app\build\outputs\apk\debug\app-debug.apk`

### 3. 一鍵部署與 ADB 自動授權
將 Pixel 7 Pro 開啟「開發人員選項 -> USB 偵錯」並接上電腦後執行：

```powershell
powershell -ExecutionPolicy Bypass -File .\deploy.ps1
```
（或直接執行 `deploy.bat`）

腳本會自動完成 APK 安裝，並透過 ADB 一次授予以下權限：
- `WRITE_SECURE_SETTINGS`（自動切換系統省電模式必備）
- `ACCESS_COARSE_LOCATION`、`ACCESS_FINE_LOCATION`、`ACCESS_BACKGROUND_LOCATION`（永遠允許背景讀取 SSID）
- `READ_PHONE_STATE`、`POST_NOTIFICATIONS`
- `SCHEDULE_EXACT_ALARM`（精準鬧鐘）
- 加入 `deviceidle whitelist`（不受限電池最佳化白名單，防止深夜被系統回收）

### 4. 手機端首次啟用必做檢查（3 步驟）
因 Android 安全限制，以下兩項系統權限無法由 ADB 代點，請在手機開啟 App 後於「必要權限檢查清單」點擊按鈕完成：
1. **勿擾存取權**：點擊「1. 勿擾存取權 -> 前往設定」，允許 `WifiProfileController`。
2. **來電過濾角色**：點擊「4. 來電過濾角色 -> 設為預設」，將 `WifiProfileController` 設為預設來電過濾應用程式。
3. **保持系統「定位（Location）」總開關開啟**：Android 系統規定若關閉下拉快捷列的定位總開關，所有 App 皆只會讀到 `<unknown ssid>`。確認開啟後，連上目標 Wi-Fi 點擊「抓取目前連線 Wi-Fi」即可完成設定。

---

## 四、常見問題排解（Troubleshooting）

1. **畫面顯示 `<無法讀取SSID>` 或抓不到目前 Wi-Fi 名稱**
   - 請確認「3. 永遠允許定位」已顯示 `✅ 已授權`，且手機系統的**定位服務總開關**處於開啟狀態。
2. **凌晨沒有自動切換省電模式**
   - 請確認「6. 安全設定寫入權限」是否顯示 `✅ 已授權`（若未授權，請接電腦跑一次 `deploy.ps1` 或複製畫面上的 `adb shell pm grant` 指令執行），並確認測試當下手機**未插著充電線**。
3. **VIP 來電在震動/勿擾下沒有強制響鈴**
   - 請確認「1. 勿擾存取權」、「4. 來電過濾角色」與「5. 通話狀態與通知權限」三項皆為 `✅ 已授權`，且白名單號碼比對碼（末 9 碼）與來電號碼一致。

---

## 五、AI 維護友善指南（AI Agent Maintenance Guide）

本章節專為後續接手維護、擴充或修改本專案的 AI Coding Agent（如 Gemini、Claude、Codex、Cursor）撰寫。修改程式碼前請先閱讀以下架構契約與 Android 14/15 防呆紅線。

### 1. 專案目錄與單一職責映射（File Ownership Map）

所有套件皆位於 `app/src/main/java/com/wifiprofilecontroller/app/`，採扁平化分層、零第三方複雜框架（無 Dagger/Hilt、無資料庫、單一 Activity + ViewBinding）：

| 檔案路徑 | 核心職責 | 修改原則 |
| :--- | :--- | :--- |
| `MainActivity.kt` + `res/layout/activity_main.xml` | 唯一 UI 畫面、6 項權限狀態檢查與跳轉、使用者參數編輯、即時狀態與除錯 Log 呈現 | 僅處理 UI 互動與權限請求；**禁止**在 Activity 內直接寫業務判斷邏輯，變更設定後一律呼叫 `AlarmScheduler.scheduleAll()` 與 `ProfileController.evaluateAll()` |
| `data/PrefsManager.kt` | `SharedPreferences` 單一存取封裝（含使用者設定、執行期狀態保護旗標、最多 40 行環狀 Debug Log） | 所有新增的持久化欄位或旗標一律集中定義於此，寫入 Log 時會自動觸發 `UiStateNotifier.notifyUpdated()` |
| `core/ProfileController.kt` | **核心規則決策中樞（SSOT）**：集中評估 Wi-Fi 比對、日夜鈴聲/音量、斷線策略、凌晨省電與 VIP 通話後還原 | 所有系統狀態寫入（`AudioManager`、`NotificationManager`、`Settings.Global` low_power）皆須透過此處的 `@Synchronized` 方法執行，避免多事件競態 |
| `core/AlarmScheduler.kt` | 管理每日 4 個時間點（`1001`～`1004`）的 `setExactAndAllowWhileIdle` 排程計算 | 新增或刪除每日定時任務時修改此檔，並確保下次觸發時間永遠 `> now + 1500ms` 避免同秒無限迴圈 |
| `core/VipCallStateMonitor.kt` | 封裝 `TelephonyCallback.CallStateListener`，監聽 VIP 來電進入響鈴/通話並在回到 `CALL_STATE_IDLE` 時觸發還原 | 內含防競態狀態機（`sawRingingOrOffhook` 與 8 秒保底檢查），修改前必讀下方紅線第 3 條 |
| `service/WifiMonitorService.kt` | `location` 型態靜音前景服務：註冊 `NetworkCallback(FLAG_INCLUDE_LOCATION_INFO)` 與動態 `ACTION_POWER_DISCONNECTED` 廣播 | 僅負責收集目前連線 SSID 更新至 `SsidHelper` 並在 SSID 實際改變時呼叫 `ProfileController.evaluateAll()` |
| `service/VipCallScreeningService.kt` | 系統來電過濾入口：攔截 `DIRECTION_INCOMING` 來電、比對 VIP 白名單、暫時解除靜音/勿擾並強制響鈴 | `respondToCall()` 必須第一時間呼叫放行，不可阻塞主來電流程 |
| `receiver/ScheduleAlarmReceiver.kt` | 接收 `AlarmScheduler` 到期廣播，自動排定隔日同一時間並觸發 `ProfileController.evaluateAll()` | 保持無狀態（Stateless），耗時不得超過數十毫秒 |
| `receiver/BootReceiver.kt` | 處理 `BOOT_COMPLETED`、`MY_PACKAGE_REPLACED` 與 `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` | 負責重啟排程、嘗試啟動前景服務並執行初始狀態評估 |
| `util/PhoneNormalizer.kt` | 電話號碼清理與台灣 `+886`/`886`/`09` 末 9 碼正規化比對（純 Kotlin，無 Android SDK 相依） | 任何號碼規則變更皆必須同步更新 `app/src/test/.../PhoneAndTimeLogicTest.kt` |
| `util/SsidHelper.kt` | SSID 字串去引號/`<unknown ssid>` 過濾，以及前景快取 + `ConnectivityManager` / `WifiManager` 多重回退解析 | 統一將有效 SSID 正規化為不含雙引號之純字串，無效或未知一律回傳 `null` |
| `util/UiStateNotifier.kt` | 極簡執行緒安全觀察者（`CopyOnWriteArraySet`），讓背景 Service/Receiver 即時通知 `MainActivity` 刷新畫面 | 背景狀態改變但未寫入 Log 時，呼叫 `UiStateNotifier.notifyUpdated()` 即可同步 UI |

### 2. 執行期狀態保護旗標契約（State Invariants）

在 `PrefsManager` 中有三個關鍵執行期布林旗標，AI 修改邏輯時**必須維持其不變量**：

1. `wasConnectedToTargetWifi`：
   - 記錄「上一次評估時是否連著目標 Wi-Fi」。
   - 「斷開目標 Wi-Fi 自動切為僅震動」**只能在 `wasConnectedToTargetWifi == true && !isConnectedToTarget`（剛斷線轉換瞬間）或使用者手動點擊按鈕測試時觸發**。禁止改為「只要沒連上目標 Wi-Fi 每次排程都強制切震動」，否則使用者出門在外手動切回響鈴後，會被背景排程誤改回震動。
2. `tempUnmutedForVip`：
   - 當 VIP 來電強制切為響鈴期間為 `true`，通話結束還原後重置為 `false`。
   - 當 `tempUnmutedForVip == true` 時，`ProfileController.evaluateAll()` **必須跳過常規鈴聲/震動切換**，避免 VIP 響鈴途中剛好遇到 Wi-Fi 波動或整點排程而把鈴聲切回震動。
3. `batterySaverEnabledByApp`：
   - 只有在本 App 寫入 `low_power = 1` 成功時才設為 `true`。
   - 早上 `07:00` 或斷開目標 Wi-Fi 時，**只有當 `batterySaverEnabledByApp == true` 才允許寫入 `low_power = 0`**，避免誤關使用者在白天因為低電量手動開啟的省電模式。

### 3. 常見增刪修任務食譜（Modification Playbooks）

- **情境 A：新增一項受「目標 Wi-Fi / 時段」控制的自動化動作（例如自動開關藍牙或調整媒體音量）**
  1. 在 `PrefsManager.kt` 新增設定開關與預設值（若需跨狀態還原，一併新增 `xxxEnabledByApp` 旗標）。
  2. 在 `AndroidManifest.xml`、`MainActivity.kt`（權限清單）與 `deploy.ps1` / `deploy.bat` 補齊所需權限。
  3. 在 `ProfileController.evaluateAll()` 內依 `isConnectedToTarget` 與 `isInTimeWindow(...)` 加入執行與還原邏輯，並將動作摘要加入 `actions` 清單（會自動寫入 Debug Log）。
  4. 在 `activity_main.xml` 與 `MainActivity.kt` 綁定對應的控制元件。

- **情境 B：新增或刪除一組每日定時時間點**
  1. 在 `PrefsManager.kt` 新增/移除對應的 `Minutes` 屬性（以 `0..1439` 的當日分鐘數儲存）。
  2. 在 `AlarmScheduler.kt` 新增對應的 `SLOT_*` 常數（唯一 `requestCode`），並同步更新 `scheduleAll()`、`slotLabel()` 與 `slotMinutes()`。
  3. 在 `MainActivity.kt` 透過 `showMinutesPicker(...)` 綁定時間選擇按鈕，回呼內呼叫 `AlarmScheduler.scheduleAll(this)`。

- **情境 C：修改電話號碼比對規則（例如支援其他國碼或短碼）**
  1. 修改 `util/PhoneNormalizer.kt` 中的 `normalizeKey()`。
  2. 在 `app/src/test/java/com/wifiprofilecontroller/app/PhoneAndTimeLogicTest.kt` 補上正反例單元測試並確認通過。

### 4. Android 13 ～ 15 (`targetSdk 35`) 關鍵防呆紅線（Critical Guardrails）

1. **前景服務 `SecurityException` 防護**：
   在 Android 14+ (`targetSdk >= 34`)，未取得 `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` 前呼叫 `ServiceCompat.startForeground(..., FOREGROUND_SERVICE_TYPE_LOCATION)` 會直接導致 App 崩潰。請務必保留 `WifiMonitorService.hasLocationPermission()` 前置檢查與 `try-catch`。
2. **禁止移除 `WifiMonitorService` 的 SSID 去重判斷**：
   `NetworkCallback.onCapabilitiesChanged()` 會在每次 Wi-Fi RSSI 訊號格數變動時被系統呼叫。必須保留 `if (currentSsid != lastObservedSsid)` 守門條件，不可在每次回呼都執行規則寫入或新增任何 Timer/Polling。
3. **禁止簡化 `VipCallStateMonitor` 的首次 `IDLE` 防護**：
   Android 的 `TelephonyManager.registerTelephonyCallback()` 在註冊當下會**立刻同步回呼一次目前的狀態**。當 `CallScreeningService` 剛攔截來電時，Telephony 狀態可能尚未從 `CALL_STATE_IDLE` 轉為 `CALL_STATE_RINGING`；若移除 `sawRingingOrOffhook` 與 `elapsed > 5000L` 保護，VIP 強制響鈴會在響起前瞬間被誤判為通話結束而切回震動。
4. **`RoleManager` 與 Edge-to-Edge 規範**：
   - `RoleManager.createRequestRoleIntent(ROLE_CALL_SCREENING)` 必須透過 `registerForActivityResult(StartActivityForResult())` 啟動，改用 `startActivity()` 會被系統直接忽略。
   - `targetSdk 35` 強制啟用 Edge-to-Edge，修改 `activity_main.xml` 根佈局時請保留 `MainActivity.applyEdgeToEdgeInsets()` 的 `WindowInsetsCompat` 內距補償，避免頂部狀態列與底部導覽列遮擋畫面。

### 5. AI 修改後的標準驗證步驟

每次完成程式碼增刪修後，AI 應依序執行以下指令確認零退化（Zero Regression）：

```powershell
# 1. 執行純邏輯單元測試（驗證號碼正規化與跨日時間窗）並完整編譯 Debug APK
.\gradlew.bat testDebugUnitTest assembleDebug

# 2. （若已連接實體 Pixel 裝置）部署安裝並自動補齊 ADB 權限
powershell -ExecutionPolicy Bypass -File .\deploy.ps1
```
