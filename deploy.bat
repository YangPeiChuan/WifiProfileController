@echo off
setlocal
set PACKAGE_NAME=com.wifiprofilecontroller.app
set APK_PATH=%~dp0app\build\outputs\apk\debug\app-debug.apk

where adb >nul 2>nul
if %ERRORLEVEL% EQU 0 (
    set ADB_EXE=adb
) else (
    set ADB_EXE=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe
)

if not exist "%APK_PATH%" (
    echo [ERROR] APK not found: %APK_PATH%
    exit /b 1
)

echo Using ADB: %ADB_EXE%
"%ADB_EXE%" devices

echo [1/8] Installing APK...
"%ADB_EXE%" install -r "%APK_PATH%"
if %ERRORLEVEL% NEQ 0 exit /b %ERRORLEVEL%

echo [2/8] Granting WRITE_SECURE_SETTINGS...
"%ADB_EXE%" shell pm grant %PACKAGE_NAME% android.permission.WRITE_SECURE_SETTINGS

echo [3/8] Granting ACCESS_COARSE_LOCATION and ACCESS_FINE_LOCATION...
"%ADB_EXE%" shell pm grant %PACKAGE_NAME% android.permission.ACCESS_COARSE_LOCATION
"%ADB_EXE%" shell pm grant %PACKAGE_NAME% android.permission.ACCESS_FINE_LOCATION

echo [4/8] Granting ACCESS_BACKGROUND_LOCATION...
"%ADB_EXE%" shell pm grant %PACKAGE_NAME% android.permission.ACCESS_BACKGROUND_LOCATION

echo [5/8] Granting READ_PHONE_STATE...
"%ADB_EXE%" shell pm grant %PACKAGE_NAME% android.permission.READ_PHONE_STATE

echo [6/8] Granting POST_NOTIFICATIONS...
"%ADB_EXE%" shell pm grant %PACKAGE_NAME% android.permission.POST_NOTIFICATIONS

echo [7/8] Allowing SCHEDULE_EXACT_ALARM...
"%ADB_EXE%" shell appops set %PACKAGE_NAME% SCHEDULE_EXACT_ALARM allow

echo [8/8] Adding to deviceidle whitelist...
"%ADB_EXE%" shell dumpsys deviceidle whitelist +%PACKAGE_NAME%

echo Launching app...
"%ADB_EXE%" shell am start -n %PACKAGE_NAME%/.MainActivity
echo Done! Please grant DND Access and Call Screening Role inside the app UI.
endlocal
