#!/usr/bin/env bash
# Capture concise emulator/ADB diagnostics after a QA workflow failure.
set +e

DIAG_DIR="${RUNNER_TEMP:?RUNNER_TEMP is required}/qa-clean-install-diagnostics"
AVD_HOME="$RUNNER_TEMP/android-avd"
mkdir -p "$DIAG_DIR"
export ANDROID_AVD_HOME="$AVD_HOME"

{
  echo "workflow_run_number=$GITHUB_RUN_NUMBER"
  echo "source_commit=$(git rev-parse HEAD 2>/dev/null || echo unavailable)"
  echo "android_home=$ANDROID_HOME"
  echo "android_avd_home=$ANDROID_AVD_HOME"
  echo
  echo "=== Android emulator ==="
  "$ANDROID_HOME/emulator/emulator" -list-avds 2>&1
  echo
  echo "=== ADB devices ==="
  adb devices -l 2>&1
} > "$DIAG_DIR/qa-environment-diagnostics.txt" 2>&1

if adb devices | grep -Eq '^emulator-[0-9]+[[:space:]]+device$'; then
  timeout 20s adb logcat -d -v brief > "$DIAG_DIR/qa-clean-install-logcat.txt" 2>&1
fi

if [ -f "$RUNNER_TEMP/berkah-pos-avdmanager-create.log" ]; then
  cp "$RUNNER_TEMP/berkah-pos-avdmanager-create.log" "$DIAG_DIR/qa-avdmanager-create.txt"
fi

if [ -d "$AVD_HOME" ]; then
  find "$AVD_HOME" -maxdepth 3 -type f -printf '%p (%s bytes)\n' > "$DIAG_DIR/qa-avd-files.txt"
fi

if [ -f "$RUNNER_TEMP/berkah-pos-qa-emulator.log" ]; then
  tail -n 300 "$RUNNER_TEMP/berkah-pos-qa-emulator.log" > "$DIAG_DIR/qa-emulator-startup.txt"
fi
