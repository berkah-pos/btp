#!/usr/bin/env bash
# Create a deterministic Android 10 API 29 AVD, verify discovery, and boot it.
set -euo pipefail

AVD_NAME="berkah-pos-qa-clean-install"
AVD_HOME="${RUNNER_TEMP:?RUNNER_TEMP is required}/android-avd"
AVD_PATH="$AVD_HOME/$AVD_NAME.avd"
AVD_MANAGER_LOG="$RUNNER_TEMP/berkah-pos-avdmanager-create.log"
EMULATOR_LOG="$RUNNER_TEMP/berkah-pos-qa-emulator.log"

mkdir -p "$AVD_HOME"
export ANDROID_AVD_HOME="$AVD_HOME"

avdmanager list device --compact | grep -Fx "pixel_2"

if ! printf 'no\n' | avdmanager create avd --force \
  --name "$AVD_NAME" \
  --package "system-images;android-29;google_apis;x86_64" \
  --device pixel_2 \
  -p "$AVD_PATH" 2>&1 | tee "$AVD_MANAGER_LOG"; then
  cat "$AVD_MANAGER_LOG"
  echo "::error::avdmanager failed to create the Android 10 AVD."
  exit 1
fi

if [[ ! -s "$AVD_HOME/$AVD_NAME.ini" || ! -s "$AVD_PATH/config.ini" ]]; then
  echo "::error::avdmanager returned without creating the expected AVD files."
  echo "AVD directory inventory:"
  find "$AVD_HOME" -maxdepth 3 -type f -printf '%p (%s bytes)\n' || true
  cat "$AVD_MANAGER_LOG"
  exit 1
fi

if ! "$ANDROID_HOME/emulator/emulator" -list-avds | grep -Fx "$AVD_NAME"; then
  echo "::error::The Android emulator cannot discover the AVD created by avdmanager."
  cat "$AVD_MANAGER_LOG"
  exit 1
fi

nohup "$ANDROID_HOME/emulator/emulator" \
  -avd "$AVD_NAME" \
  -no-window -gpu swiftshader_indirect -no-snapshot -noaudio \
  -no-boot-anim -no-metrics -wipe-data -accel auto > "$EMULATOR_LOG" 2>&1 &
EMULATOR_PID=$!
adb start-server

DEVICE_DEADLINE=$((SECONDS + 120))
until adb devices | grep -Eq '^emulator-[0-9]+[[:space:]]+device$'; do
  if ! kill -0 "$EMULATOR_PID" 2>/dev/null; then
    tail -n 300 "$EMULATOR_LOG"
    echo "::error::Android emulator exited before registering an ADB device."
    exit 1
  fi
  if [ "$SECONDS" -ge "$DEVICE_DEADLINE" ]; then
    tail -n 300 "$EMULATOR_LOG"
    echo "::error::Android emulator did not register an ADB device within 120 seconds."
    exit 1
  fi
  sleep 2
done

BOOT_DEADLINE=$((SECONDS + 600))
until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do
  if ! kill -0 "$EMULATOR_PID" 2>/dev/null; then
    tail -n 300 "$EMULATOR_LOG"
    echo "::error::Android emulator exited before boot completed."
    exit 1
  fi
  if [ "$SECONDS" -ge "$BOOT_DEADLINE" ]; then
    tail -n 300 "$EMULATOR_LOG"
    echo "::error::Android emulator did not finish booting within 10 minutes."
    exit 1
  fi
  sleep 5
done

adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb shell svc power stayon true
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = "29"

echo "QA_AVD_BOOT_SUCCESS: $AVD_NAME (API 29)"
