#!/usr/bin/env bash
# Record the promo video's clips, collect diagnostics, and stop the CI emulator.

set -u

adb logcat -c || true

# a stuck system app's dialog takes the window focus the first launch waits for:
# "Pixel Launcher isn't responding" failed a run before its first clip. See
# run-instrumented-tests.sh
adb shell settings put global hide_error_dialogs 1 || true

out=app/build/outputs/connected_android_test_additional_output
rm -rf "$out"

status=0
# six short beats on one device; past 30 minutes the emulator has wedged, and that
# has to end as an ordinary failure so the logcat below is still dumped
timeout --kill-after=1m 30m ./gradlew connectedProDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.opendocument.droid.test.PromoVideoTests \
  -Pandroid.testInstrumentationRunnerArguments.promo=true || status=$?

# gradle copies the run's output off the device, under a directory named after the
# emulator; the clips are gathered in one place for the cut
mkdir -p promo/clips
find "$out" -path '*/promo/*.mp4' -exec cp {} promo/clips/ \;
if [ "$status" = 0 ] && [ "$(ls promo/clips | wc -l)" -lt 6 ]; then
  echo "::error::the run passed but recorded $(ls promo/clips | wc -l) of 6 clips"
  status=1
fi

adb logcat -d > logcat.txt || true

# Nothing gets to outlive the run; see run-instrumented-tests.sh.
adb emu kill || true
for _ in $(seq 20); do
  pgrep -f qemu-system > /dev/null || break
  sleep 1
done
pkill -9 -f qemu-system || true
pkill -9 -f crashpad_handler || true

exit "$status"
