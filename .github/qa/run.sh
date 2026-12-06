#!/usr/bin/env bash
# QA only, never merged: open the sampledoc corpus in the release builds of every edition.
set -u
adb shell settings put global hide_error_dialogs 1 || true
adb shell svc power stayon true || true
adb shell locksettings set-disabled true || true
adb shell dumpsys package com.google.android.webview | grep -m1 versionName > qa-out/webview.txt || true
for e in pro:at.tomtasche.reader.pro lite:at.tomtasche.reader foss:at.tomtasche.reader.foss; do
  name=${e%%:*}; pkg=${e#*:}
  adb install -r "qa-apk/rc-$name.apk"
  python3 .github/qa/drive.py "$(adb get-serialno)" "$pkg" "qa-out/$name" corpus/* | tee "qa-out/$name.txt"
  adb logcat -d > "qa-out/$name-logcat.txt" || true
  adb uninstall "$pkg" || true
done
adb emu kill || true
exit 0
