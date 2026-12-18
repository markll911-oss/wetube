#!/bin/bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb push /tmp/w/joined.ts /data/local/tmp/joined.ts
adb shell run-as com.wetube.app mkdir -p files
adb shell run-as com.wetube.app cp /data/local/tmp/joined.ts files/joined.ts
adb shell run-as com.wetube.app ls -la files
adb logcat -c
adb shell am instrument -w -e points "$(cat /tmp/w/points)" -e class com.wetube.app.DmPlaybackTest com.wetube.app.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d > /tmp/logcat.txt
grep -E "DMTEST|WeTube|ExoPlayerImpl|MediaCodec.*rror|Transformer" /tmp/logcat.txt | head -300
