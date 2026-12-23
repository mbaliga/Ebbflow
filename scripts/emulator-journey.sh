#!/usr/bin/env bash
# Runs the emulator journey (app/src/androidTest/.../JourneyTest.kt) on a booted emulator and collects
# its screenshots and notes into ./journey. Installs without -g, so nothing is granted up front: the
# test grants permissions itself at the step where a person would.
set -u
APP_ID=xyz.mdhv.ebbflow
APP=app/build/outputs/apk/debug/app-debug.apk
TEST=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
mkdir -p journey

adb wait-for-device
adb install -r "$APP"
adb install -r "$TEST"
adb logcat -c || true

adb shell am instrument -w -r -e class ai.ebbflow.baseline.app.StoreTest,ai.ebbflow.baseline.app.JourneyTest \
  "$APP_ID.test/androidx.test.runner.AndroidJUnitRunner" | tee journey/instrument.txt

adb exec-out run-as "$APP_ID" tar -C files -cf - screens > journey/screens.tar || true
tar -xf journey/screens.tar -C journey 2>/dev/null || true
rm -f journey/screens.tar
adb logcat -d -b crash > journey/crash.txt || true
adb logcat -d '*:W' | tail -n 4000 > journey/logcat-warnings.txt || true

ls -la journey journey/screens 2>/dev/null || true
grep -qE "^OK \([0-9]+ tests\)" journey/instrument.txt
