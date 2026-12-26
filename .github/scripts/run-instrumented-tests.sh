#!/usr/bin/env bash
# Run device tests, collect diagnostics, and stop the CI emulator. Keep shell state here because
# the emulator action runs each input line separately.

set -u

# the api 29 image leaves dalvik.vm.heapsize empty, or the emulator sets it only after the
# framework has started. either way its processes can be stuck at the runtime's default of 16m,
# whatever the property says by now: system_server then dies of OutOfMemoryError during an
# install ("Can't find service: package") and the run hangs. restart the framework with the heap set
heapsize=$(adb shell getprop dalvik.vm.heapsize | tr -d '\r')
echo "dalvik.vm.heapsize: '${heapsize}'"
if [ -z "$heapsize" ] || [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 29 ]; then
  adb root && adb wait-for-device
  adb shell "setprop dalvik.vm.heapsize ${heapsize:-512m} && setprop sys.boot_completed 0 && stop && start"
  for _ in $(seq 90); do
    [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break
    sleep 2
  done
  adb unroot && adb wait-for-device
  echo "dalvik.vm.heapsize now: '$(adb shell getprop dalvik.vm.heapsize | tr -d '\r')'," \
    "booted: '$(adb shell getprop sys.boot_completed | tr -d '\r')'"
fi

# Clear logcat before the tests. Fails with "failed to clear the 'main' log" on
# some system images (api 26 among them) and must not abort the run.
adb logcat -c || true

# a system app that stops responding puts its dialog over the screen, and the
# dark mode tests read the middle of the screen: "Pixel Launcher isn't
# responding" failed them on api 34 over a page that was dark. with this set,
# the system stops a stuck app in the background and shows nothing
adb shell settings put global hide_error_dialogs 1 || true

# Old reports must not hide an installation or runner failure.
rm -rf app/build/outputs/androidTest-results/connected
status=0
# the three editions take up to 25 minutes on api 26; anything past 33 is hung, and a hang has to
# end as an ordinary failure so the logcat below still gets dumped and uploaded -
# that is the only view into what the guest was doing. the workflow resolved and built
# everything before the emulator started, so nothing here needs the repositories
timeout --kill-after=1m 33m ./gradlew connectedCheck || status=$?
if [ "$status" = 0 ]; then
  python3 .github/scripts/verify-instrumented-tests.py || status=$?
fi

# Dump logcat after the tests. This used to sit after a bare gradle call, so the
# only runs whose logs were worth uploading were exactly the ones that never got
# here.
adb logcat -d > logcat.txt || true

# a hung run says nothing about which test wedged, so add what the device still
# knows: anrs and tombstones, plus whether our processes are alive
if [ "$status" = 124 ] || [ "$status" = 137 ]; then
  adb shell ps -A > processes.txt 2>&1 || true
  adb shell "cat /data/anr/*trace* 2>/dev/null" > anr-traces.txt || true
  adb shell "ls -l /data/tombstones 2>/dev/null" > tombstones.txt || true
fi

# the step cannot end while anything the action started still holds its stdout
# open, and the action's teardown is one "adb emu kill" with no check that
# anything came of it. on api 26 and 29 the emulator exits but leaves its crash
# reporter behind - the green jobs end on "Netsim Wifi ... is gone" with adb and
# the gradle daemons left over, the hung ones stop at "removeAll" and have a
# crashpad_handler in the orphan list. that is worth 40 minutes of runner time
# per job, so nothing gets to outlive the tests here
adb emu kill || true
for _ in $(seq 20); do
  pgrep -f qemu-system > /dev/null || break
  sleep 1
done
pkill -9 -f qemu-system || true
pkill -9 -f crashpad_handler || true

exit "$status"
