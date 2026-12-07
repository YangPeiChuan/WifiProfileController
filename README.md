# WifiProfileController

專為 **Pixel 7 Pro（Android 13 ～ Android 15，`minSdk 33` / `targetSdk 35`）** 設計的極簡、超低耗電 Wi-Fi 情境自動化控制 App。

支援**平時長期關閉手機系統定位（GPS）**的使用習慣：透過路由器硬體級 IPv6 預設閘道指紋（`fe80::...`）與網段前置過濾，免進分享器/小黑龜後台即可精準辨識住家 Wi-Fi，自動依時段切換鈴聲與震動、允許 VIP 來電強制響鈴，並於凌晨未充電時自動開啟省電模式。

---

## 一、核心功能

1. **指定 Wi-Fi 即時監聽（支援免開系統 GPS 多層辨識）**
   - 點擊 **「一鍵抓取並綁定目前 Wi-Fi（含免定位指紋）」**，一次自動綁定路由器網路指紋與 SSID：
     1. **第一層（有 IPv6 指紋 -> 100% 零開 GPS）**：自動擷取路由器（如中華電信小黑龜）的 IPv6 Link-Local 預設閘道（`fe80::xxxx:xxff:fexx:xxxx`，由硬體 MAC 衍生且重開機固定不變）。由於 `LinkProperties` 不受系統定位開關限制，**連線任何 Wi-Fi 皆 100% 零開 GPS 直接秒認**。
     2. **第二層（無 IPv6 指紋 -> 免開 GPS 網段前置過濾）**：自動記錄目標路由器的 IPv4 預設閘道與子網路（如 `192.168.1.1` / `192.168.1.0/24`）。在外連上公司網路、手機熱點或異網段公共 Wi-Fi 時，**免開 GPS 直接排除**。
     3. **第三層（獨立授權開關：瞬開定位 ~0.5 秒讀 SSID 即關 + 單次連線快取）**：僅在目標路由器無 IPv6、目前連上同網段 Wi-Fi 且使用者開啟「允許自動借開定位」開關時，利用 `WRITE_SECURE_SETTINGS` 於背景瞬開定位約 0.3～0.8 秒讀取 SSID 後**立即在 `finally` 區塊關回定位**，並將結果快取於該次連線 `networkHandle`，連線期間整晚排程絕不重複開關第二次。使用者亦可手動關閉此開關以保證 100% 永不觸碰系統定位。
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

1. **零 GPS 硬體定位請求**：`foregroundServiceType="location"` 僅為 Android 背景網路監聽權限門檻，程式內**完全沒有請求任何 GPS / Location Provider 座標更新**；且平時手機系統定位總開關可維持完全關閉。
2. **純事件驅動與簽章防抖去重**：不跑任何背景輪詢（Polling）或 `WakeLock`；在 `WifiMonitorService` 針對 `networkHandle + SSID + IPv6/IPv4 閘道` 計算簽章去重，避免 Wi-Fi 訊號強弱（RSSI）跳動時重複喚醒規則評估。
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

腳本會自動完成 APK 安裝，並透過 ADB 一次授予 `WRITE_SECURE_SETTINGS`、前景與背景定位、`READ_PHONE_STATE`、`POST_NOTIFICATIONS`、`SCHEDULE_EXACT_ALARM` 與 `deviceidle whitelist` 省電白名單。

### 4. 手機端首次啟用步驟
1. **勿擾存取權**：點擊「1. 勿擾存取權 -> 前往設定」，允許 `WifiProfileController`。
2. **來電過濾角色**：點擊「4. 來電過濾角色 -> 設為預設」，將 `WifiProfileController` 設為預設來電過濾應用程式。
3. **一鍵綁定家裡 Wi-Fi（免手動開定位）**：在手機連上家裡 Wi-Fi 的狀態下（即使手機定位總開關關閉亦可），直接點擊 **「一鍵抓取並綁定目前 Wi-Fi（含免定位指紋）」** 即可自動完成綁定。

---

## 四、常見問題排解（Troubleshooting）

1. **如何確認我家小黑龜是否支援「100% 零開 GPS」的 IPv6 指紋？**
   - 點擊「一鍵抓取並綁定目前 Wi-Fi」後，查看卡片下方的指紋狀態框：若顯示 `🔒 免開 GPS 唯一指紋：已綁定 IPv6 閘道 (fe80::...)`，代表您家小黑龜具備 IPv6 指紋，此時您甚至可關閉下方的「自動借開定位」開關，全程 100% 零開 GPS。
2. **凌晨沒有自動切換省電模式**
   - 請確認「6. 安全設定寫入權限」顯示 `✅ 已授權`，且測試當下手機**未插著充電線**。
3. **VIP 來電在震動/勿擾下沒有強制響鈴**
   - 請確認「1. 勿擾存取權」、「4. 來電過濾角色」與「5. 通話狀態與通知權限」三項皆為 `✅ 已授權`，且白名單號碼比對碼（末 9 碼）與來電號碼一致。

---

## 五、AI 維護友善指南（AI Agent Maintenance Guide）

本章節專為後續接手維護、擴充或修改本專案的 AI Coding Agent（如 Gemini、Claude、Codex、Cursor）撰寫。修改程式碼前請先閱讀以下架構契約與 Android 14/15 防呆紅線。

### 1. 專案目錄與單一職責映射（File Ownership Map）

所有套件皆位於 `app/src/main/java/com/wifiprofilecontroller/app/`，採扁平化分層、零第三方複雜框架（無 Dagger/Hilt、無資料庫、單一 Activity + ViewBinding）：

| 檔案路徑 | 核心職責 | 修改原則 |
| :--- | :--- | :--- |
| `MainActivity.kt` + `res/layout/activity_main.xml` | 唯一 UI 畫面、6 項權限狀態檢查、一鍵 Wi-Fi 指紋綁定、使用者參數編輯與除錯 Log 呈現 | 僅處理 UI 互動與權限請求；**禁止**在 Activity 內直接寫系統狀態切換邏輯，變更設定後一律呼叫 `AlarmScheduler.scheduleAll()` 與 `ProfileController.evaluateAll()` |
| `data/PrefsManager.kt` | `SharedPreferences` 單一存取封裝（含 SSID、IPv6/IPv4 路由器指紋、執行期保護旗標、40 行環狀 Debug Log） | 所有新增的持久化欄位或旗標一律集中定義於此，寫入 Log 時會自動觸發 `UiStateNotifier.notifyUpdated()` |
| `core/TargetWifiMatcher.kt` | **目標 Wi-Fi 多層辨識中樞**：依序執行「IPv6 唯一指紋 -> 已快取/即時 SSID -> IPv4 網段前置過濾 -> 單次非同步瞬開定位」 | 修改 Wi-Fi 命中規則時只改此檔；必須維持「已綁定 IPv6 指紋時絕不觸發借開定位」的不變量 |
| `core/ProfileController.kt` | **核心動作決策中樞（SSOT）**：依據 `TargetWifiMatcher` 結果評估日夜鈴聲/音量、斷線策略、凌晨省電與 VIP 通話後還原 | 所有系統狀態寫入（`AudioManager`、`NotificationManager`、`Settings.Global` low_power）皆須透過此處的 `@Synchronized` 方法執行 |
| `core/AlarmScheduler.kt` | 管理每日 4 個時間點（`1001`～`1004`）的 `setExactAndAllowWhileIdle` 排程計算 | 新增或刪除每日定時任務時修改此檔，並確保下次觸發時間永遠 `> now + 1500ms` 避免同秒無限迴圈 |
| `core/VipCallStateMonitor.kt` | 封裝 `TelephonyCallback.CallStateListener`，監聽 VIP 來電進入響鈴/通話並在回到 `CALL_STATE_IDLE` 時觸發還原 | 內含防競態狀態機（`sawRingingOrOffhook` 與 8 秒保底檢查），修改前必讀下方紅線第 3 條 |
| `service/WifiMonitorService.kt` | `location` 型態靜音前景服務：監聽 `onCapabilitiesChanged`、`onLinkPropertiesChanged`、`onLost` 與 `ACTION_POWER_DISCONNECTED` | 必須保留 `onLinkPropertiesChanged`（IPv6 `fe80::` 路由會在此送達）以及組合簽章去重（防 RSSI 波動耗電） |
| `service/VipCallScreeningService.kt` | 系統來電過濾入口：攔截 `DIRECTION_INCOMING` 來電、比對 VIP 白名單、暫時解除靜音/勿擾並強制響鈴 | `respondToCall()` 必須第一時間呼叫放行，不可阻塞主來電流程 |
| `receiver/ScheduleAlarmReceiver.kt` | 接收 `AlarmScheduler` 到期廣播，自動排定隔日同一時間並觸發 `ProfileController.evaluateAll()` | 保持無狀態（Stateless），耗時不得超過數十毫秒 |
| `receiver/BootReceiver.kt` | 處理 `BOOT_COMPLETED`、`MY_PACKAGE_REPLACED` 與 `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` | 負責重啟排程、嘗試啟動前景服務並執行初始狀態評估 |
| `util/NetworkFingerprintHelper.kt` | 從 `ConnectivityManager.getLinkProperties()` 免開 GPS 擷取 IPv6 Link-Local 預設閘道（去 `%scope` 正規化）與 IPv4 網段 CIDR | 純網路路由擷取與比對工具，不得引入任何定位開關操作 |
| `util/LocationPeekHelper.kt` | 單執行緒背景瞬開 `Settings.Secure.LOCATION_MODE`（每 150ms 輪詢、最長 1 秒，`finally` 強制復原關閉） | 若使用者原本就手動開著定位（`wasAlreadyEnabled == true`），**絕對不可**在 `finally` 關閉使用者的定位 |
| `util/SsidHelper.kt` | SSID 去引號過濾、依 `network.networkHandle` 儲存單次連線快取與即時查詢回退 | `onLost(network)` 時必須呼叫 `clearNetworkCache(networkHandle)` 釋放舊連線快取 |
| `util/PhoneNormalizer.kt` | 電話號碼清理與台灣 `+886`/`886`/`09` 末 9 碼正規化比對 | 任何號碼規則變更皆必須同步更新 `PhoneAndTimeLogicTest.kt` |
| `util/UiStateNotifier.kt` | 極簡執行緒安全觀察者（`CopyOnWriteArraySet`），供背景即時通知 `MainActivity` 刷新畫面 | 背景狀態改變但未寫入 Log 時，呼叫 `UiStateNotifier.notifyUpdated()` 即可同步 UI |

### 2. 執行期狀態保護旗標契約（State Invariants）

在 `PrefsManager` 中有三個關鍵執行期布林旗標，AI 修改邏輯時**必須維持其不變量**：

1. `wasConnectedToTargetWifi`：
   - 記錄「上一次完成評估時是否連著目標 Wi-Fi」。
   - 當 `WifiEvaluationSnapshot.isPendingAsyncResolution == true`（剛連上 Wi-Fi 正在等待 DHCP 或 0.5 秒瞬開定位結果）時，`ProfileController.evaluateAll()` **必須提前返回、暫不改寫 `wasConnectedToTargetWifi`**，避免在 0.5 秒等待期間誤觸發斷線震動。
   - 「斷開目標 Wi-Fi 自動切為僅震動」只能在 `wasConnectedToTargetWifi == true && !isConnectedToTarget` 轉換瞬間（或手動點擊按鈕測試）時觸發。
2. `tempUnmutedForVip`：
   - 當 VIP 來電強制切為響鈴期間為 `true`，通話結束還原後重置為 `false`。
   - 當 `tempUnmutedForVip == true` 時，`ProfileController.evaluateAll()` **必須跳過常規鈴聲/震動切換**。
3. `batterySaverEnabledByApp`：
   - 只有在本 App 寫入 `low_power = 1` 成功時才設為 `true`；關閉省電前**必須檢查 `batterySaverEnabledByApp == true`**，避免誤關使用者手動開啟的省電模式。

### 3. 常見增刪修任務食譜（Modification Playbooks）

- **情境 A：新增一項受「目標 Wi-Fi / 時段」控制的自動化動作**
  1. 在 `PrefsManager.kt` 新增設定開關與預設值（若需跨狀態還原，一併新增 `xxxEnabledByApp` 旗標）。
  2. 在 `AndroidManifest.xml`、`MainActivity.kt`（權限清單）與 `deploy.ps1` / `deploy.bat` 補齊所需權限。
  3. 在 `ProfileController.evaluateAll()` 內依 `isConnectedToTarget` 與 `isInTimeWindow(...)` 加入執行與還原邏輯，並將動作摘要加入 `actions` 清單。
  4. 在 `activity_main.xml` 與 `MainActivity.kt` 綁定對應的控制元件。

- **情境 B：新增或刪除一組每日定時時間點**
  1. 在 `PrefsManager.kt` 新增/移除對應的 `Minutes` 屬性（`0..1439`）。
  2. 在 `AlarmScheduler.kt` 新增對應的 `SLOT_*` 常數，並更新 `scheduleAll()`、`slotLabel()` 與 `slotMinutes()`。
  3. 在 `MainActivity.kt` 透過 `showMinutesPicker(...)` 綁定按鈕並呼叫 `AlarmScheduler.scheduleAll(this)`。

- **情境 C：擴充免開 GPS 辨識條件（例如新增靜態本機 IPv4 比對）**
  1. `WifiNetworkFingerprint.localIpv4` 已在 `NetworkFingerprintHelper.kt` 中擷取完成。
  2. 只需在 `PrefsManager.kt` 新增 `targetLocalIpv4` 並在 `TargetWifiMatcher.evaluate()` 第一層指紋判斷加入比對即可。

### 4. Android 13 ～ 15 (`targetSdk 35`) 關鍵防呆紅線（Critical Guardrails）

1. **前景服務 `SecurityException` 防護**：未取得定位權限前呼叫 `ServiceCompat.startForeground(..., FOREGROUND_SERVICE_TYPE_LOCATION)` 會崩潰，必須保留 `WifiMonitorService.hasLocationPermission()` 前置檢查。
2. **禁止移除 IPv6 `%scope` 正規化與 `onLinkPropertiesChanged` 監聽**：Android `Inet6Address.hostAddress` 會附帶 `%wlan0` 或變動的介面編號（如 `%25`），必須透過 `NetworkFingerprintHelper.canonicalizeIpv6()` 去除 `%` 後綴；且 IPv6 RA 通常比 Wi-Fi 連線晚 0.3～1 秒抵達，必須保留 `onLinkPropertiesChanged` 回呼。
3. **瞬開定位 `finally` 復原保證與單次連線快取**：`LocationPeekHelper` 開啟 `LOCATION_MODE_ON` 後，必須在 `finally` 區塊寫回 `LOCATION_MODE_OFF`，且必須以 `attemptedPeekHandles` 鎖定每個 `networkHandle` 最多只嘗試一次，嚴禁無限重試開關定位。
4. **禁止簡化 `VipCallStateMonitor` 的首次 `IDLE` 防護**：註冊 `TelephonyCallback` 當下會立刻同步回呼 `CALL_STATE_IDLE`，必須保留 `sawRingingOrOffhook` 與 `elapsed > 5000L` 保護。
5. **`RoleManager` 與 Edge-to-Edge 規範**：`ROLE_CALL_SCREENING` 必須透過 `ActivityResultLauncher` 啟動；根佈局必須保留 `WindowInsetsCompat` 內距補償。

### 5. AI 修改後的標準驗證步驟

```powershell
# 1. 執行純邏輯單元測試（號碼正規化、跨日時間窗、IPv6 正規化與 IPv4 網段過濾）並編譯 Debug APK
.\gradlew.bat testDebugUnitTest assembleDebug

# 2. 部署安裝至已連接的 Pixel 裝置並補齊 ADB 權限
powershell -ExecutionPolicy Bypass -File .\deploy.ps1
```
