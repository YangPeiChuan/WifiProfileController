$ErrorActionPreference = "Stop"

$PackageName = "com.wifiprofilecontroller.app"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Definition
$ApkPath = Join-Path $ScriptDir "app\build\outputs\apk\debug\app-debug.apk"

# Find adb from PATH or default Android SDK path
$AdbCmd = Get-Command adb -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source
if (-not $AdbCmd) {
    $FallbackAdb = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
    if (Test-Path $FallbackAdb) {
        $AdbCmd = $FallbackAdb
    } else {
        throw "Could not find adb.exe. Please verify Android SDK Platform-Tools is installed."
    }
}

if (-not (Test-Path $ApkPath)) {
    throw "Debug APK not found at: $ApkPath"
}

Write-Host "Using ADB: $AdbCmd" -ForegroundColor Cyan
Write-Host "Checking connected Android devices..." -ForegroundColor Cyan
& $AdbCmd devices

Write-Host "`n[1/8] Installing Debug APK ($ApkPath)..." -ForegroundColor Green
& $AdbCmd install -r $ApkPath
if ($LASTEXITCODE -ne 0) { throw "adb install failed with exit code $LASTEXITCODE" }

Write-Host "[2/8] Granting WRITE_SECURE_SETTINGS..." -ForegroundColor Green
& $AdbCmd shell pm grant $PackageName android.permission.WRITE_SECURE_SETTINGS

Write-Host "[3/8] Granting ACCESS_FINE_LOCATION & ACCESS_COARSE_LOCATION..." -ForegroundColor Green
& $AdbCmd shell pm grant $PackageName android.permission.ACCESS_COARSE_LOCATION
& $AdbCmd shell pm grant $PackageName android.permission.ACCESS_FINE_LOCATION

Write-Host "[4/8] Granting ACCESS_BACKGROUND_LOCATION..." -ForegroundColor Green
& $AdbCmd shell pm grant $PackageName android.permission.ACCESS_BACKGROUND_LOCATION

Write-Host "[5/8] Granting READ_PHONE_STATE..." -ForegroundColor Green
& $AdbCmd shell pm grant $PackageName android.permission.READ_PHONE_STATE

Write-Host "[6/8] Granting POST_NOTIFICATIONS..." -ForegroundColor Green
& $AdbCmd shell pm grant $PackageName android.permission.POST_NOTIFICATIONS

Write-Host "[7/8] Allowing SCHEDULE_EXACT_ALARM via appops..." -ForegroundColor Green
& $AdbCmd shell appops set $PackageName SCHEDULE_EXACT_ALARM allow

Write-Host "[8/8] Adding package to Doze / Battery Optimization whitelist..." -ForegroundColor Green
& $AdbCmd shell dumpsys deviceidle whitelist +$PackageName

Write-Host "`nDeployment complete! Launching WifiProfileController..." -ForegroundColor Cyan
& $AdbCmd shell am start -n "$PackageName/.MainActivity"
Write-Host "Note: On the phone UI, please complete the remaining 2 user-interactive items:" -ForegroundColor Yellow
Write-Host "  1. Notification Policy (Do Not Disturb) Access" -ForegroundColor Yellow
Write-Host "  2. Call Screening Role (for VIP forced ringing)" -ForegroundColor Yellow
