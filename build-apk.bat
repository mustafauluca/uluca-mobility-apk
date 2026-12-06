@echo off
setlocal
cd /d "%~dp0"
if not exist output mkdir output

echo ==^> Uluca Mobility APK Derleme Betigi (Windows)
where java >nul 2>nul
if errorlevel 1 (
  echo HATA: JDK 17+ bulunamadi. Lutfen Java 17 ve Android Studio kurun.
  exit /b 1
)

if exist gradlew.bat (
  call gradlew.bat assembleDebug
) else (
  where gradle >nul 2>nul
  if errorlevel 1 (
    echo HATA: gradle bulunamadi. Android Studio ile apk klasorunu acip Build ^> Build APK calistirin.
    exit /b 1
  )
  call gradle assembleDebug
)

for /r app\build\outputs\apk %%F in (*.apk) do (
  copy /Y "%%F" "output\uluca-mobility-bridge.apk" >nul
  echo ==^> Basarili! APK hazir: apk\output\uluca-mobility-bridge.apk
  goto :done
)

echo UYARI: APK ciktisi bulunamadi.
exit /b 1
:done
