#!/bin/bash
# Installs the debug build on the emulator, runs the picture test and collects the results.
P=io.github.lanthanum89.cgm
mkdir -p shots
adb install -g app/build/outputs/apk/debug/app-debug.apk && adb install -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1
adb logcat -c
instrument() { adb shell am instrument -w -e class "$1" $P.test/androidx.test.runner.AndroidJUnitRunner | tee -a shots/result.txt; }
# The screen saver has to be seen gliding, but the other pictures need animations off. An app takes the speed up when it starts, so each gets its own run.
SPEED=$(adb shell settings get global animator_duration_scale | tr -d '\r')
adb shell settings put global animator_duration_scale 1
instrument $P.ShotsTest#saver,$P.ShotsTest#saverShapes
adb shell settings put global animator_duration_scale "${SPEED/null/1}"
instrument $P.ShotsTest#shots
adb exec-out run-as $P tar c -C files shots | tar x
adb shell dumpsys alarm | grep -A4 "$P" | head -40 > shots/alarms.txt
adb logcat -d | grep -E "$P|AndroidRuntime|Glucose" | tail -200 > shots/log.txt
[ "$(grep -c '^OK' shots/result.txt)" = 2 ]
