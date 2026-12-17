#!/usr/bin/env sh
# The app treats the phone as online only once Android has validated the connection
# (NET_CAPABILITY_VALIDATED). On a fresh CI emulator that can lag, so wait for it before the tests run.
i=0
while [ "$i" -lt 90 ]; do
  if adb shell dumpsys connectivity | grep -Eq '(&|: ?)VALIDATED(&| |$)'; then
    echo "Network validated after $((i * 2))s"
    exit 0
  fi
  i=$((i + 1))
  sleep 2
done
echo "::error::The emulator's network was not validated within 180s"
exit 1
