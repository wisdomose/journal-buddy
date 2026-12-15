#!/usr/bin/env bash
# Opens an APK on a running emulator and fails if the app does not survive its first seconds.
# The minified release once crashed on its first frame while the debug build was fine; R8 problems
# only show in the APK that ships, so CI runs this on that APK before publishing it.
#
#   launch-check.sh <apk> <output dir>
#
# Leaves crash.txt, logcat.txt, screen.png and ui.xml in the output dir whether it passes or not.
set -u

APK=$1
OUT=$2
PACKAGE=com.wisdomose.journalbuddy
WAIT_SECONDS=15
mkdir -p "$OUT"

adb install -r "$APK" || { echo "::error::adb install failed"; exit 1; }
adb logcat -c
adb shell monkey -p "$PACKAGE" -c android.intent.category.LAUNCHER 1 > /dev/null
sleep "$WAIT_SECONDS"

failed=0
if adb shell pidof "$PACKAGE" > /dev/null; then
  echo "App is still running after ${WAIT_SECONDS}s."
else
  echo "::error::The app's process is gone ${WAIT_SECONDS}s after launch."
  failed=1
fi

adb logcat -d -b crash > "$OUT/crash.txt" || true
adb logcat -d > "$OUT/logcat.txt" || true
adb exec-out screencap -p > "$OUT/screen.png" || true
echo "----- crash buffer -----"
cat "$OUT/crash.txt"
echo "------------------------"
if grep -q "FATAL EXCEPTION" "$OUT/crash.txt"; then
  echo "::error::The crash buffer has a FATAL EXCEPTION."
  failed=1
fi

# Signed out on a fresh install, so the first screen is Sign in. uiautomator can fail to find an
# idle moment while something animates, so it gets a few tries before the check gives up.
if [ "$failed" = 0 ]; then
  found=0
  for attempt in 1 2 3; do
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 \
      && adb pull /sdcard/ui.xml "$OUT/ui.xml" > /dev/null 2>&1 \
      && grep -q 'text="Sign in"' "$OUT/ui.xml" && { found=1; break; }
    sleep 3
  done
  if [ "$found" = 1 ]; then
    echo "The Sign in screen is showing."
  else
    echo "::error::The Sign in screen is not showing (see ui.xml and screen.png)."
    failed=1
  fi
fi

exit "$failed"
