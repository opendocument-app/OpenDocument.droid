#!/usr/bin/env python3
"""Open every file of a corpus in an installed build, one at a time, and record what happened.

usage: drive.py SERIAL PACKAGE OUTDIR FILE...

For each file: push it to /sdcard/Download/qa, open it with a VIEW intent on its
externalstorage document URI (granted by the shell), wait for the page, then save a
screenshot, the visible texts (uiautomator), and any crash or ODR error in logcat.
"""
import json
import os
import re
import subprocess
import sys
import time
import urllib.parse
import xml.etree.ElementTree as ET

ADB = os.environ.get("ADB", "adb")
MIME = {
    "odt": "application/vnd.oasis.opendocument.text",
    "ods": "application/vnd.oasis.opendocument.spreadsheet",
    "odp": "application/vnd.oasis.opendocument.presentation",
    "odg": "application/vnd.oasis.opendocument.graphics",
    "docx": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xlsx": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "pptx": "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "pdf": "application/pdf",
    "xls": "application/vnd.ms-excel",
    "doc": "application/msword",
    "sxw": "application/vnd.sun.xml.writer",
    "txt": "text/plain",
    "csv": "text/csv",
    "md": "text/markdown",
    "zip": "application/zip",
    "png": "image/png",
}
BAD = re.compile(
    r"damaged|corrupt|could ?n.t (be )?open|cannot open|not supported|unsupported|"
    r"went wrong|error|isn.t responding|has stopped|keeps stopping",
    re.I,
)


def adb(serial, *args, check=False, **kw):
    return subprocess.run([ADB, "-s", serial, *args], capture_output=True, text=True, check=check, **kw)


def nodes(serial):
    adb(serial, "shell", "uiautomator", "dump", "/sdcard/qa-ui.xml")
    xml = adb(serial, "shell", "cat", "/sdcard/qa-ui.xml").stdout
    try:
        return list(ET.fromstring(xml[xml.index("<"):]).iter("node"))
    except (ValueError, ET.ParseError):
        return []


def tap_text(serial, text):
    for node in nodes(serial):
        if node.get("text") == text or node.get("content-desc") == text:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
            adb(serial, "shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
            return True
    return False


def calm(serial):
    """Awake, unlocked, and no system ANR dialog over the app (the host is busy)."""
    adb(serial, "shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb(serial, "shell", "wm", "dismiss-keyguard")
    for _ in range(3):
        if not tap_text(serial, "Wait"):
            break
        time.sleep(1)


def texts(serial):
    calm(serial)
    adb(serial, "shell", "uiautomator", "dump", "/sdcard/qa-ui.xml")
    xml = adb(serial, "shell", "cat", "/sdcard/qa-ui.xml").stdout
    try:
        root = ET.fromstring(xml[xml.index("<"):])
    except (ValueError, ET.ParseError):
        return []
    out = []
    for node in root.iter("node"):
        for key in ("text", "content-desc"):
            value = node.get(key)
            if value:
                out.append(value)
    return out


def visible(serial):
    return [n.get("text") or n.get("content-desc") for n in nodes(serial) if n.get("text") or n.get("content-desc")]


def open_file(serial, package, path, wait):
    """As a user: home, Open a file, Downloads in the system picker, the file."""
    name = os.path.basename(path)
    adb(serial, "push", path, f"/sdcard/Download/{name}", check=True)
    adb(serial, "shell", "am", "force-stop", package)
    calm(serial)
    adb(serial, "logcat", "-c")
    adb(serial, "shell", "monkey", "-p", package, "-c", "android.intent.category.LAUNCHER", "1")
    for _ in range(30):
        time.sleep(2)
        if tap_text(serial, "Open a file"):
            break
        calm(serial)
    else:
        return "no Open a file: " + str(visible(serial)[:12])
    for _ in range(15):
        time.sleep(2)
        seen = visible(serial)
        if name in seen:
            break
        if "Show roots" in seen and "FILES ON DOWNLOADS" not in seen and "Downloads" not in seen[:3]:
            tap_text(serial, "Show roots")
            time.sleep(2)
            tap_text(serial, "Downloads")
    if not tap_text(serial, name):
        return "not in picker: " + str(visible(serial)[:15])
    time.sleep(wait)
    return "opened"


def main():
    serial, package, outdir, *files = sys.argv[1:]
    os.makedirs(outdir, exist_ok=True)
    for old in ("qa/sample-text-en.odt", "sample-text-en.odt"):
        adb(serial, "shell", "rm", "-f", f"/sdcard/Download/{old}")
    adb(serial, "shell", "rmdir", "/sdcard/Download/qa")
    results = []
    for path in files:
        name = os.path.basename(path)
        size = os.path.getsize(path)
        wait = 40 + min(size / 500_000, 60)
        started = open_file(serial, package, path, wait)
        calm(serial)
        adb(serial, "shell", "rm", "-f", f"/sdcard/Download/{name}")
        shot = os.path.join(outdir, name + ".png")
        with open(shot, "wb") as f:
            f.write(subprocess.run([ADB, "-s", serial, "exec-out", "screencap", "-p"], capture_output=True).stdout)
        seen = texts(serial)
        log = adb(serial, "logcat", "-d", "-v", "brief").stdout
        crash = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or "AndroidRuntime" in l and "E/" in l]
        native = [l for l in log.splitlines() if re.search(r"F/libc|SIGSEGV|SIGABRT|Abort message", l)]
        flagged = [t for t in seen if BAD.search(t)]
        focus = adb(serial, "shell", "dumpsys", "window", "|", "grep", "mCurrentFocus").stdout.strip()
        r = dict(file=name, size=size, start=started,
                 focus=focus, flagged=flagged, crash=crash[:5], native=native[:5], texts=seen[:40])
        results.append(r)
        status = "CRASH" if crash or native else ("FLAG" if flagged else "ok")
        if started != "opened":
            status = "NOOPEN"
        print(f"{status:6} {name} {started if started != 'opened' else ''} {flagged[:2]} {focus[-50:]} texts={len(seen)}", flush=True)
    with open(os.path.join(outdir, "results.json"), "w") as f:
        json.dump(results, f, indent=1)


if __name__ == "__main__":
    main()
