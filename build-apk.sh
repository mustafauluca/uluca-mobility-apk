#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"
mkdir -p output

echo "==> Uluca Mobility APK Derleme Betiği"

if ! command -v java >/dev/null 2>&1; then
  echo "HATA: JDK 17+ bulunamadı. Lütfen Java 17 ve Android SDK kurun."
  exit 1
fi

BUILD_TASK="${1:-assembleDebug}"

if [ -x "./gradlew" ]; then
  ./gradlew "$BUILD_TASK"
elif command -v gradle >/dev/null 2>&1; then
  gradle "$BUILD_TASK"
else
  echo "HATA: gradle veya ./gradlew bulunamadı. Android Studio ile apk/ klasörünü açıp Build > Build APK(s) çalıştırabilirsiniz."
  exit 1
fi

FOUND_APK=$(find app/build/outputs/apk -type f -name "*.apk" | head -n 1 || true)
if [ -n "$FOUND_APK" ]; then
  cp "$FOUND_APK" output/uluca-mobility-bridge.apk
  echo "==> Başarılı! APK oluşturuldu: apk/output/uluca-mobility-bridge.apk"
else
  echo "UYARI: Derleme tamamlandı ancak .apk çıktısı bulunamadı."
  exit 1
fi
