#!/usr/bin/env bash
set -euo pipefail

mkdir -p emulator-screenshots
adb logcat -c || true

adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

adb shell appops set com.voxglass.app SYSTEM_ALERT_WINDOW allow
adb shell pm grant com.voxglass.app android.permission.RECORD_AUDIO || true
adb shell pm grant com.voxglass.app android.permission.POST_NOTIFICATIONS || true

# Ensure screen is awake and unlocked so user #0 unlocks and IMMS registers third-party IMEs
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell wm dismiss-keyguard || true
# Prevent cold-boot system ANR popups (e.g. Pixel Launcher) from blocking UI tests
adb shell settings put global hide_error_dialogs 1 || true
adb shell settings put secure anr_show_background 0 || true
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS || true

IME_ID="com.voxglass.app/.ime.VoxGlassImeService"
echo "=== Waiting for IMMS to register $IME_ID ==="
FOUND_IME=""
for i in $(seq 1 30); do
  if adb shell ime list -a -s | tr -d '\r' | grep -Fxq "$IME_ID"; then
    FOUND_IME="yes"
    echo "Registered after ${i}s"
    break
  fi
  sleep 1
done
if [ -z "$FOUND_IME" ]; then
  echo "ERROR: $IME_ID not listed in ime list -a -s after 30s:"
  adb shell ime list -a -s || true
  exit 1
fi

adb shell ime enable "$IME_ID"
adb shell ime set "$IME_ID"
echo "default_input_method=$(adb shell settings get secure default_input_method | tr -d '\r')"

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

echo "=== Real-production IME smoke test (NO AndroidComposeTestRule) ==="
adb shell am force-stop com.voxglass.app
adb shell ime enable "$IME_ID"
adb shell ime set "$IME_ID"
echo "default_input_method_prod=$(adb shell settings get secure default_input_method | tr -d '\r')"
adb logcat -c || true
adb shell am start -W -n com.voxglass.app/.ime.KeyboardSettingsActivity

FIELD_COORDS=""
for attempt in $(seq 1 12); do
  adb shell uiautomator dump /sdcard/prod_ui.xml >/dev/null 2>&1 || true
  FIELD_COORDS=$(adb shell cat /sdcard/prod_ui.xml 2>/dev/null | python3 -c '
import re, sys, xml.etree.ElementTree as ET
raw = sys.stdin.read().strip()
if not raw:
    sys.exit(0)
try:
    root = ET.fromstring(raw)
except Exception:
    sys.exit(0)
for node in root.iter("node"):
    if node.attrib.get("content-desc") == "Поле проверки клавиатуры":
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.attrib.get("bounds", ""))
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            print(f"{(x1+x2)//2} {(y1+y2)//2}")
            break
' || true)
  if [ -n "$FIELD_COORDS" ]; then
    echo "Found test input field at ($FIELD_COORDS) on attempt $attempt"
    break
  fi
  sleep 1
done

if [ -z "$FIELD_COORDS" ]; then
  echo "ERROR: Could not locate Поле проверки клавиатуры in production UI dump!"
  adb shell cat /sdcard/prod_ui.xml || true
  adb logcat -d -v time > emulator-screenshots/prod_smoke_logcat.txt || true
  grep -iE "FATAL|ViewTreeLifecycleOwner|voxglass" emulator-screenshots/prod_smoke_logcat.txt | tail -n 80 || true
  exit 1
fi

read -r CX CY <<< "$FIELD_COORDS"
adb shell input tap "$CX" "$CY"
sleep 2.5

if ! adb shell dumpsys input_method | grep -q "mInputShown=true"; then
  echo "ERROR: VoxGlassImeService did NOT show (mInputShown!=true) in production!"
  adb shell dumpsys input_method | head -n 80 || true
  adb logcat -d -v time > emulator-screenshots/prod_smoke_logcat.txt || true
  grep -iE "FATAL|ViewTreeLifecycleOwner|voxglass" emulator-screenshots/prod_smoke_logcat.txt | tail -n 80 || true
  exit 1
fi

adb logcat -d -v time > emulator-screenshots/prod_smoke_logcat.txt || true
if grep -E -B2 -A6 "FATAL EXCEPTION|ViewTreeLifecycleOwner not found" emulator-screenshots/prod_smoke_logcat.txt | grep -qE "com\.voxglass\.app|VoxGlassImeService|ViewTreeLifecycleOwner not found"; then
  echo "ERROR: Production crash detected when opening VoxGlassImeService!"
  grep -E -B2 -A15 "FATAL EXCEPTION|ViewTreeLifecycleOwner not found" emulator-screenshots/prod_smoke_logcat.txt | tail -n 100 || true
  exit 1
fi

adb shell input tap 540 1900 && sleep 0.3
adb shell input tap 380 1750 && sleep 0.3
adb shell input tap 700 1900 && sleep 0.8
adb exec-out screencap -p > emulator-screenshots/00_real_prod_ime_no_test_rule.png
PROD_SHOT_BYTES=$(wc -c < emulator-screenshots/00_real_prod_ime_no_test_rule.png)
echo "Captured 00_real_prod_ime_no_test_rule.png (${PROD_SHOT_BYTES} bytes)"
test "$PROD_SHOT_BYTES" -gt 10240

# Test dismiss & reopen (exercises onWindowShown without onStartInputView)
adb shell input keyevent KEYCODE_BACK
sleep 1.5
adb shell input tap "$CX" "$CY"
sleep 2
adb logcat -d -v time > emulator-screenshots/prod_smoke_logcat.txt || true
if ! adb shell dumpsys input_method | grep -q "mInputShown=true"; then
  echo "ERROR: VoxGlassImeService did NOT reopen on second tap (onWindowShown)!"
  adb shell dumpsys input_method | head -n 80 || true
  grep -iE "FATAL|ViewTreeLifecycleOwner|voxglass" emulator-screenshots/prod_smoke_logcat.txt | tail -n 80 || true
  exit 1
fi
if grep -E -B2 -A6 "FATAL EXCEPTION|ViewTreeLifecycleOwner not found" emulator-screenshots/prod_smoke_logcat.txt | grep -qE "com\.voxglass\.app|VoxGlassImeService|ViewTreeLifecycleOwner not found"; then
  echo "ERROR: Production crash detected on reopen!"
  grep -E -B2 -A15 "FATAL EXCEPTION|ViewTreeLifecycleOwner not found" emulator-screenshots/prod_smoke_logcat.txt | tail -n 100 || true
  exit 1
fi

adb shell rm -f /sdcard/prod_ui.xml
echo "Real-production IME smoke test PASSED (open + type + reopen, zero crashes)!"
echo "Android 14 Emulator verification PASSED with zero VoxGlass crashes!"
