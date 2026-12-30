A=xyz.mdhv.ebbflow
adb install -r app/build/outputs/apk/debug/app-debug.apk; adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -r -e class ai.ebbflow.baseline.app.NowTest $A.test/androidx.test.runner.AndroidJUnitRunner > out/instrument.txt
adb exec-out run-as $A tar -C files -cf - screens > out/s.tar; tar -xf out/s.tar -C out; rm out/s.tar
adb logcat -d -b crash > out/crash.txt; adb logcat -d '*:W' | tail -n 1500 > out/logcat.txt
grep -E "^OK" out/instrument.txt
