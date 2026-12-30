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

adb shell am instrument -w -r -e class ai.ebbflow.baseline.app.StoreTest,ai.ebbflow.baseline.app.JourneyTest,ai.ebbflow.baseline.app.WipeTest,ai.ebbflow.baseline.app.NowTest \
  "$APP_ID.test/androidx.test.runner.AndroidJUnitRunner" | tee journey/instrument.txt

adb exec-out run-as "$APP_ID" tar -C files -cf - screens > journey/screens.tar || true
tar -xf journey/screens.tar -C journey 2>/dev/null || true
rm -f journey/screens.tar
adb logcat -d -b crash > journey/crash.txt || true
adb logcat -d '*:W' | tail -n 4000 > journey/logcat-warnings.txt || true

# Back up, uninstall, install, restore: what a person does for every new test build. Nothing may be missing afterwards.
move() {
  local run="adb shell am instrument -w -r -e class ai.ebbflow.baseline.app.MoveTest" to="$APP_ID.test/androidx.test.runner.AndroidJUnitRunner"
  $run#pack "$to" | tee journey/move-pack.txt; grep -qE "^OK \([0-9]+ test" journey/move-pack.txt || return 1
  mkdir -p moved; for f in backup.age open.zip told.txt; do adb exec-out run-as "$APP_ID" cat "files/move/$f" > "moved/$f"; [ -s "moved/$f" ] || return 1; done
  adb uninstall "$APP_ID"; adb install "$APP" || return 1; adb shell run-as "$APP_ID" mkdir -p files/move
  for f in backup.age open.zip told.txt; do adb push "moved/$f" "/data/local/tmp/$f"; adb shell chmod 644 "/data/local/tmp/$f"; adb shell run-as "$APP_ID" cp "/data/local/tmp/$f" "files/move/$f" || return 1; done
  $run#unpack "$to" | tee journey/move-unpack.txt; grep -qE "^OK \([0-9]+ test" journey/move-unpack.txt
}
if move; then echo "move: everything came back" | tee journey/move.txt; MOVE=0; else echo "move: FAILED" | tee journey/move.txt; MOVE=1; fi

# The minified release build has to open and draw too: what R8 removes only shows when it runs. It is signed with a
# throwaway key here; the real key never comes near this job.
release() {
  local built out=release-check.apk tools; built=$(ls app/build/outputs/apk/release/*.apk | head -1) || return 1
  tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
  keytool -genkeypair -keystore throwaway.jks -storepass throwaway -keypass throwaway -alias t -keyalg RSA -validity 2 -dname CN=throwaway >/dev/null 2>&1
  "$tools/zipalign" -f 4 "$built" "$out" && "$tools/apksigner" sign --ks throwaway.jks --ks-pass pass:throwaway "$out" || return 1
  adb uninstall "$APP_ID" >/dev/null; adb install "$out" || return 1
  adb shell cmd uimode night yes; adb shell settings put system font_scale 1.0; adb logcat -b crash -c
  press() { # taps the first thing with this text
    for _ in 1 2 3 4 5 6; do
      adb shell uiautomator dump /sdcard/w.xml >/dev/null 2>&1
      local at; at=$(adb shell cat /sdcard/w.xml | tr '>' '\n' | grep -E "(text|content-desc)=\"$1" | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tail -1 | grep -oE '[0-9]+' | tr '\n' ' ')
      if [ -n "$at" ]; then set -- $at; adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); return 0; fi
      sleep 3
    done; echo "release: could not find $1"; return 1
  }
  adb shell am start -W -n "$APP_ID/ai.ebbflow.baseline.app.ui.MainActivity"; sleep 6
  press Samples || return 1; sleep 15; adb exec-out screencap -p > journey/screens/90-release-today.png
  for r in Time Habits Graph; do n=$((n + 1)); press "$r" || return 1; sleep 4; adb exec-out screencap -p > "journey/screens/9$n-release-$r.png"; done
  adb shell am force-stop "$APP_ID"; adb shell am start -W -n "$APP_ID/ai.ebbflow.baseline.app.ui.MainActivity" | tee journey/release-start.txt; sleep 5
  adb logcat -d -b crash > journey/release-crash.txt; ! grep -q "$APP_ID" journey/release-crash.txt
}
n=0; if release > journey/release.txt 2>&1; then echo "release: opens and draws every room" | tee -a journey/release.txt; RELEASE=0; else echo "release: FAILED"; tail -20 journey/release.txt; RELEASE=1; fi

ls -la journey journey/screens 2>/dev/null || true
[ "$RELEASE" = 0 ] && [ "$MOVE" = 0 ] && grep -qE "^OK \([0-9]+ tests\)" journey/instrument.txt
