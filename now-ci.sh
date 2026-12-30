A=xyz.mdhv.ebbflow
adb install -r app/build/outputs/apk/debug/app-debug.apk; adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk; adb install -g runout.apk; adb install -g liftoff.apk
printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name=\"onboardingDone\" value=\"true\" /><string name=\"style\">Grid</string><string name=\"calmStyle\">Beam</string><string name=\"indMetric\">Concentration</string><float name=\"indIntensity\" value=\"1.0\" /><string name=\"radarBrightnessSource\">ConcentrationDims</string></map>" > lp.xml
adb push lp.xml /data/local/tmp/lp.xml; adb shell "run-as com.bos.sphere mkdir -p shared_prefs; run-as com.bos.sphere cp /data/local/tmp/lp.xml shared_prefs/launcher_prefs.xml"
adb logcat -G 16M; adb logcat -c
adb shell am instrument -w -r -e class ai.ebbflow.baseline.app.NowHoldTest $A.test/androidx.test.runner.AndroidJUnitRunner > out/instrument.txt & HOLD=$!
sleep 25; timeout 520 node three.mjs; wait $HOLD
adb logcat -d -b crash > out/crash.txt; adb logcat -d '*:W' | tail -n 3000 > out/logcat.txt; adb logcat -d -s HOLD:W > out/hold.txt
grep OK out/three.txt
