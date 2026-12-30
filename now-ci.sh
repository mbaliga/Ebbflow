A=xyz.mdhv.ebbflow.trial
adb shell settings put global hide_error_dialogs 1
for f in real-*.apk; do adb install $f; done
adb install -r app/build/outputs/apk/debug/app-debug.apk; adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk; adb install -g runout.apk; adb install -g liftoff.apk; adb shell pm list packages | grep -E "ebbflow|runout|sphere" > out/packages.txt; cat out/packages.txt
printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name=\"onboardingDone\" value=\"true\" /><string name=\"style\">Grid</string><string name=\"calmStyle\">Beam</string><string name=\"indMetric\">Concentration</string><float name=\"indIntensity\" value=\"1.0\" /><string name=\"radarBrightnessSource\">ConcentrationDims</string></map>" > lp.xml
adb push lp.xml /data/local/tmp/lp.xml; adb shell "run-as com.bos.sphere.trial mkdir -p shared_prefs; run-as com.bos.sphere.trial cp /data/local/tmp/lp.xml shared_prefs/launcher_prefs.xml"
if [ -n "$FLAGS" ]; then adb root; sleep 3; adb wait-for-device; adb shell "echo '_ $FLAGS' > /data/local/tmp/webview-command-line; chmod 644 /data/local/tmp/webview-command-line"; fi
adb shell settings put global hide_error_dialogs 1; sleep 30; adb logcat -G 16M; adb logcat -c; adb shell settings put global window_animation_scale 0
adb shell am instrument -w -r -e class ai.ebbflow.baseline.app.NowHoldTest $A.test/androidx.test.runner.AndroidJUnitRunner > out/instrument.txt & HOLD=$!
for i in $(seq 60); do timeout 10 adb logcat -d -s HOLD:W | grep -q started && break; sleep 3; done
timeout 60 adb exec-out screencap -p > out/three-0.png; timeout 440 node three.mjs 2>&1 | tee -a out/node.txt; sleep 1; kill $HOLD
timeout 60 adb logcat -d -b crash > out/crash.txt; timeout 60 adb logcat -d '*:W' | tail -n 3000 > out/logcat.txt; timeout 60 adb logcat -d -s HOLD:W > out/hold.txt
grep OK out/three.txt
