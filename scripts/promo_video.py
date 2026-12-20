#!/usr/bin/env python3
"""Cuts the store's promo video out of the clips `PromoVideoTests` records.

Each clip is set in the phone and background the store pictures use, centred
and without chips, with the beat's caption above it: `storeframe video` draws
these overlays and the logo cards that open and close the video from
`fastlane/frames/frames.json`, whose `video` section holds the beats, their
lengths and captions.

Two cuts of the same footage: Pro's, and Lite's, whose end card adds a quiet line
about Pro, since the free listing shows the same video.

    python3 scripts/promo_video.py --clips <dir with phone-01-home.mp4 ...> --out <dir>

Needs ffmpeg and ffprobe on the path (or --ffmpeg), and scripts/requirements.txt.
Writes promo-pro-<locale>.mp4 and promo-lite-<locale>.mp4: H.264, 1080x1920,
30 fps, with a silent stereo AAC track.
"""

import argparse
import json
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FRAMES = ROOT / "fastlane" / "frames" / "frames.json"
# Pro's cards carry its store title; Lite's keep the design's brand name
PRO_TITLE = ROOT / "fastlane" / "metadata-pro" / "android" / "all" / "title.txt"


def seconds_of(ffprobe: str, clip: Path) -> float:
    out = subprocess.run(
        [ffprobe, "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(clip)],
        check=True, capture_output=True, text=True,
    )
    return float(out.stdout.strip())


def first_change(ffprobe: str, clip: Path) -> float:
    """When the clip's picture first changes: screenrecord writes a frame only on a change."""
    out = subprocess.run(
        [ffprobe, "-v", "error", "-select_streams", "v:0", "-show_entries", "frame=pts_time",
         "-read_intervals", "%+#2", "-of", "csv=p=0", str(clip)],
        check=True, capture_output=True, text=True,
    )
    times = [float(t) for t in out.stdout.split()]
    return times[1] if len(times) > 1 else 0.0


def size_of(ffprobe: str, clip: Path) -> tuple[int, int]:
    out = subprocess.run(
        [ffprobe, "-v", "error", "-select_streams", "v:0", "-show_entries",
         "stream=width,height", "-of", "csv=p=0", str(clip)],
        check=True, capture_output=True, text=True,
    )
    width, height = out.stdout.strip().split(",")[:2]
    return int(width), int(height)


# how much of the still opening a beat keeps
LEAD = 0.3
ENCODE = ["-c:v", "libx264", "-preset", "slow", "-crf", "18", "-pix_fmt", "yuv420p", "-r", "30"]


def clips_of(folder: Path, name: str) -> list[Path]:
    """A beat's recording: `phone-<name>.mp4`, or its parts `phone-<name>.1.mp4`, `.2` and on,
    recorded apart so that what happens between them, such as a document opening, is cut."""
    whole = folder / f"phone-{name}.mp4"
    if whole.is_file():
        return [whole]
    parts = sorted(folder.glob(f"phone-{name}.*.mp4"), key=lambda p: int(p.suffixes[-2][1:]))
    if not parts:
        raise SystemExit(f"no clip for {name} in {folder}")
    return parts


def segment(ffmpeg, ffprobe, clips: list[Path], picture: Path, box, seconds: float, size, out: Path):
    """One beat: its clips end to end, fitted to its length, scaled into the screen, under the
    frame.

    The first clip's still screen before its first change is cut to a moment: it is the
    recorder starting. A later part is a page held still, and is kept whole.
    """
    starts = [max(0.0, first_change(ffprobe, clips[0]) - LEAD)] + [0.0] * (len(clips) - 1)
    took = sum(seconds_of(ffprobe, clip) - start for clip, start in zip(clips, starts))
    stretch = seconds / took
    left, top, right, bottom = box
    inputs = "".join(f"[{i}:v]" for i in range(len(clips)))
    graph = (
        f"{inputs}concat=n={len(clips)}:v=1:a=0,setpts={stretch:.5f}*PTS,fps=30,"
        f"scale={right - left}:{bottom - top}:flags=lanczos,"
        f"pad={size[0]}:{size[1]}:{left}:{top}:black[screen];"
        f"[screen][{len(clips)}:v]overlay=0:0:format=auto,format=yuv420p[v]"
    )
    # seeking each input, unlike trim, keeps the still frame the cut lands in
    seeks = [arg for clip, start in zip(clips, starts) for arg in ("-ss", f"{start:.3f}", "-i", str(clip))]
    subprocess.run(
        [ffmpeg, "-y", "-v", "error", *seeks, "-loop", "1", "-i", str(picture),
         "-filter_complex", graph, "-map", "[v]", "-t", f"{seconds:.3f}", *ENCODE, str(out)],
        check=True,
    )
    if not 0.7 <= stretch <= 1.4:
        print(f"note: {clips[0].name} took {took:.1f}s for a {seconds:g}s beat", file=sys.stderr)


def still(ffmpeg, picture: Path, seconds: float, out: Path):
    subprocess.run(
        [ffmpeg, "-y", "-v", "error", "-loop", "1", "-i", str(picture), "-t", f"{seconds:.3f}",
         *ENCODE, str(out)],
        check=True,
    )


def join(ffmpeg, parts: list[Path], out: Path, work: Path):
    """The beats end to end, with a silent stereo track: the store wants one, and nothing to hear."""
    listing = work / f"{out.stem}.txt"
    listing.write_text("".join(f"file '{part}'\n" for part in parts), encoding="utf-8")
    subprocess.run(
        [ffmpeg, "-y", "-v", "error", "-f", "concat", "-safe", "0", "-i", str(listing),
         "-f", "lavfi", "-i", "anullsrc=channel_layout=stereo:sample_rate=48000",
         "-map", "0:v", "-map", "1:a", "-c:v", "copy", "-c:a", "aac", "-b:a", "128k",
         "-shortest", "-movflags", "+faststart", str(out)],
        check=True,
    )


def overlays(clip: tuple[int, int], locale: str, lite: bool, out: Path) -> dict:
    """storeframe's overlays for a recording this size, its cards, and where each screen is."""
    subprocess.run(
        [sys.executable, "-m", "storeframe", "video", str(FRAMES), "--out", str(out),
         "--platform", "android", "--kind", "video", "--device", "pixel-pro", "--recording-size", f"{clip[0]}x{clip[1]}", "--locale", locale,
         *(["--lite"] if lite else
           ["--app-name", PRO_TITLE.read_text(encoding="utf-8").strip()])],
        check=True, stdout=subprocess.DEVNULL,
    )
    return json.loads((out / "video.json").read_text(encoding="utf-8"))


def main(argv=None) -> None:
    parser = argparse.ArgumentParser(description="Cut the store's promo video from the clips.")
    parser.add_argument("--clips", type=Path, required=True,
                        help="where PromoVideoTests left phone-<beat>.mp4")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--locale", default="en-US")
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--ffprobe", default="ffprobe")
    args = parser.parse_args(argv)

    for tool in (args.ffmpeg, args.ffprobe):
        if shutil.which(tool) is None:
            raise SystemExit(f"{tool} is not on the path")

    beats = json.loads(FRAMES.read_text(encoding="utf-8"))["video"]["beats"]
    clips = {beat["name"]: clips_of(args.clips, beat["name"]) for beat in beats}
    args.out.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory() as temp:
        work = Path(temp)
        recording = size_of(args.ffprobe, clips[beats[0]["name"]][0])
        # the same overlays in both cuts: only lite's end card differs
        cuts = {cut: overlays(recording, args.locale, cut == "lite", work / cut) for cut in ("pro", "lite")}

        drawn = cuts["pro"]
        size = tuple(drawn["size"])
        parts = []
        for beat in drawn["beats"]:
            box = beat["screen"]
            part = work / f"{beat['name']}.mp4"
            segment(args.ffmpeg, args.ffprobe, clips[beat["name"]], work / "pro" / beat["overlay"],
                    (box["x"], box["y"], box["x"] + box["w"], box["y"] + box["h"]),
                    beat["seconds"], size, part)
            parts.append(part)

        for cut, manifest in cuts.items():
            cards = []
            for which in ("start", "end"):
                card = manifest[which]
                cards.append(work / f"{which}-{cut}.mp4")
                still(args.ffmpeg, work / cut / card["image"], card["seconds"], cards[-1])

            out = args.out / f"promo-{cut}-{args.locale}.mp4"
            join(args.ffmpeg, [cards[0], *parts, cards[1]], out, work)
            print(f"wrote {out} ({seconds_of(args.ffprobe, out):.1f}s)")


if __name__ == "__main__":
    main()
