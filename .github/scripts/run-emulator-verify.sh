#!/usr/bin/env bash
set -euo pipefail

mkdir -p emulator-screenshots
adb logcat -c || true

adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

adb shell appops set com.voxglass.app SYSTEM_ALERT_WINDOW allow
adb shell pm grant com.voxglass.app android.permission.RECORD_AUDIO || true
adb shell pm grant com.voxglass.app android.permission.POST_NOTIFICATIONS || true
adb shell ime enable com.voxglass.app/.ime.VoxGlassImeService || true
adb shell ime set com.voxglass.app/.ime.VoxGlassImeService || true
adb shell ime list -s || true

# Ensure screen is awake and unlocked for Compose & overlay rendering
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell wm dismiss-keyguard || true
# Prevent cold-boot system ANR popups (e.g. Pixel Launcher) from blocking UI tests
adb shell settings put global hide_error_dialogs 1 || true
adb shell settings put secure anr_show_background 0 || true
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS || true

set +e
adb shell am instrument -w \
  -e class com.voxglass.app.VoxGlassEmulatorVerificationTest \
  com.voxglass.app.test/androidx.test.runner.AndroidJUnitRunner \
  | tee emulator-screenshots/instrumentation.txt
INST_RC=${PIPESTATUS[0]}
set -e

echo "=== Listing emulator_shots on device ==="
adb shell ls -la /sdcard/Android/data/com.voxglass.app/files/emulator_shots/ || true
adb pull /sdcard/Android/data/com.voxglass.app/files/emulator_shots/. emulator-screenshots/ || true
adb logcat -d -v time > emulator-screenshots/logcat.txt || true
ls -lh emulator-screenshots/

if [ "$INST_RC" -ne 0 ]; then
  echo "INSTRUMENTATION COMMAND FAILED (rc=$INST_RC)"
  exit "$INST_RC"
fi

if ! grep -q "OK (1 test)" emulator-screenshots/instrumentation.txt; then
  echo "INSTRUMENTATION TEST DID NOT REPORT OK (1 test)!"
  exit 1
fi

if grep -E -B2 -A8 "FATAL EXCEPTION|UnsatisfiedLinkError|NoSuchMethodError|ANR in" emulator-screenshots/logcat.txt | grep -qE "com\.voxglass\.app|libtinyasr|VoxGlass"; then
  echo "VOXGLASS CRASH DETECTED IN EMULATOR LOGCAT!"
  grep -E -B2 -A15 "FATAL EXCEPTION|UnsatisfiedLinkError|NoSuchMethodError|ANR in" emulator-screenshots/logcat.txt || true
  exit 1
fi

echo "Android 14 Emulator verification PASSED with zero VoxGlass crashes!"
