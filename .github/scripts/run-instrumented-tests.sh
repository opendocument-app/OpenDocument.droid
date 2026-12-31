#!/usr/bin/env bash
# Run device tests, collect diagnostics, and stop the CI emulator. Keep shell state here because
# the emulator action runs each input line separately.

set -u

# Fails when the device is not up after a few minutes.
wait_for_boot() {
  timeout 3m adb wait-for-device || return 1
  for _ in $(seq 90); do
    [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ] && return 0
    sleep 2
  done
  return 1
}

# the api 29 image leaves dalvik.vm.heapsize empty, or the emulator sets it only after the
# framework has started. either way its processes can be stuck at the runtime's default of 16m,
# whatever the property says by now: system_server then dies of OutOfMemoryError during an
# install ("Can't find service: package") and the run hangs. restart the framework with the heap set
prepare_device() {
  heapsize=$(adb shell getprop dalvik.vm.heapsize | tr -d '\r')
  echo "dalvik.vm.heapsize: '${heapsize}'"
  if [ -z "$heapsize" ] || [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 29 ]; then
    adb root && adb wait-for-device
    adb shell "setprop dalvik.vm.heapsize ${heapsize:-512m} && setprop sys.boot_completed 0 && stop && start"
    wait_for_boot
    adb unroot && adb wait-for-device
    echo "dalvik.vm.heapsize now: '$(adb shell getprop dalvik.vm.heapsize | tr -d '\r')'," \
      "booted: '$(adb shell getprop sys.boot_completed | tr -d '\r')'"
  fi

  # a system app that stops responding puts its dialog over the screen, and the
  # dark mode tests read the middle of the screen: "Pixel Launcher isn't
  # responding" failed them on api 34 over a page that was dark. with this set,
  # the system stops a stuck app in the background and shows nothing
  adb shell settings put global hide_error_dialogs 1 || true
}

# Changes each time the device boots.
boot_id() {
  adb shell cat /proc/sys/kernel/random/boot_id 2> /dev/null | tr -d '\r'
}

# Fails too when the device is gone for good, or either id is unknown.
rebooted_since() {
  wait_for_boot || return 1
  local now
  now=$(boot_id)
  [ -n "$1" ] && [ -n "$now" ] && [ "$now" != "$1" ]
}

# Runs the tests of the edition $1.
#
# the three editions take up to 25 minutes on api 26; anything past 33 is hung, and a hang has to
# end as an ordinary failure so the logcat below still gets dumped and uploaded -
# that is the only view into what the guest was doing. the workflow resolved and built
# everything before the emulator started, so nothing here needs the repositories
run_tests() {
  # Old reports must not hide an installation or runner failure.
  rm -rf "app/build/outputs/androidTest-results/connected/debug/flavors/$1"
  timeout --kill-after=1m "$((33 * 60 - SECONDS))" ./gradlew "connected${1^}DebugAndroidTest"
}

prepare_device

# Clear logcat before the tests. Fails with "failed to clear the 'main' log" on
# some system images (api 26 among them) and must not abort the run.
adb logcat -c || true

status=0
for edition in lite pro foss; do
  booted_as=$(boot_id)
  result=0
  run_tests "$edition" || result=$?

  # the api 26 emulator now and then reboots in the middle of a test, which ends the run with
  # "Test run failed to complete" and says nothing about the app
  if [ "$result" != 0 ] && [ "$SECONDS" -lt 1500 ] && rebooted_since "$booted_as"; then
    echo "::warning::The emulator rebooted during the tests of $edition, which start over."
    prepare_device
    # what the interrupted run left there cannot be installed over
    for app in at.tomtasche.reader{,.pro,.foss,.test}; do
      adb uninstall "$app" || true
    done
    result=0
    run_tests "$edition" || result=$?
  fi
  [ "$result" = 0 ] || status=$result
  # a hang has used up the time of the others
  [ "$result" != 124 ] && [ "$result" != 137 ] || break
done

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
