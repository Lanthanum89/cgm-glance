#!/bin/bash
# Installs the debug build on the emulator, runs the picture test and collects the results.
P=io.github.lanthanum89.cgm
mkdir -p shots
adb install -g app/build/outputs/apk/debug/app-debug.apk && adb install -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1
adb shell settings put global hide_error_dialogs 1 # the emulator's own launcher can hang, and its message would block the taps
adb logcat -c
adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee shots/result.txt
adb exec-out run-as $P tar c -C files shots | tar x
adb shell dumpsys alarm | grep -A4 "$P" | head -40 > shots/alarms.txt
adb logcat -d | grep -E "$P|AndroidRuntime|Glucose" | tail -200 > shots/log.txt
grep -q '^OK' shots/result.txt
