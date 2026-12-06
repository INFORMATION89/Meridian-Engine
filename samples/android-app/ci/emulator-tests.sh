#!/usr/bin/env bash
# Runs inside android-emulator-runner (one emulator boot). Offline tests always run.
# The live read runs only when LIVE=true (workflow_dispatch input) and logs only coverage,
# alert count, outcome kinds and problem codes from the "MeridianLive" log tag.
set -euo pipefail

./gradlew --warning-mode=all --stacktrace :samples:android-app:connectedDebugAndroidTest

if [ "${LIVE:-false}" = "true" ]; then
  adb logcat -c
  ./gradlew --warning-mode=all --stacktrace :samples:android-app:connectedDebugAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class=io.meridian.sample.LiveSmokeTest \
    -Pandroid.testInstrumentationRunnerArguments.live=true
  echo "--- live result (coverage, alert count, problem codes only) ---"
  adb logcat -d -s MeridianLive:I | grep -E "MeridianLive" | tee samples/android-app/build/live-result.txt
fi
