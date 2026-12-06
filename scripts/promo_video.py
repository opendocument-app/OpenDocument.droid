#!/usr/bin/env python3
"""Cuts the store's promo video out of the clips `PromoVideoTests` records.

Each clip is set in the device and background the store pictures use, drawn by
storeframe from `fastlane/frames/frames.json`, with the beat's caption above it.
The beats, their lengths and captions are the `video` section of that file. An
end card with the logo and the app's name closes it.

Two cuts of the same footage: Pro's, and Lite's, whose end card adds a line
saying some tools need Pro, since the free listing shows the same video.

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

from PIL import Image, ImageChops, ImageDraw, ImageFont

import storeframe
from storeframe.paint import gradient

ROOT = Path(__file__).resolve().parent.parent
FRAMES = ROOT / "fastlane" / "frames" / "frames.json"
ICON = ROOT / "fastlane" / "metadata" / "android" / "en-US" / "images" / "icon.png"
TITLES = {
    "pro": ROOT / "fastlane" / "metadata-pro" / "android" / "all" / "title.txt",
    "lite": ROOT / "fastlane" / "metadata-lite" / "android" / "all" / "title.txt",
}
FONT = Path(storeframe.__file__).parent / "fonts" / "Nunito[wght].ttf"
DEVICE = "pixel-pro"


def design(frames: dict, locale: str) -> storeframe.Design:
    """The store's design with the video's beats as its screens, one caption line each."""
    video = frames["video"]
    data = {key: value for key, value in frames.items() if key not in ("screens", "video")}
    data["weights"] = ["Bold"]
    fallback = frames.get("fallback_locale", "en-US")
    data["screens"] = [
        {
            "name": beat["name"],
            "background": beat["background"],
            "chips": beat.get("chips", []),
            "headline": {locale: [beat["caption"].get(locale) or beat["caption"][fallback]]},
        }
        for beat in video["beats"]
    ]
    return storeframe.Design.from_dict(data, root=FRAMES.parent)


def matte(frames: storeframe.Design, name: str, clip: tuple[int, int], size: tuple[int, int]):
    """The framed picture with its screen cut out, and where the screen is.

    storeframe draws the frame over a black screen and over a white one: where the
    two differ is the screen, and by how much is how much of it shows through, so
    the rounded corners and the camera hole come out as they are in the pictures.
    """
    def framed(colour):
        capture = Image.new("RGB", clip, colour)
        return storeframe.screenshot(
            capture, frames, name, kind="phone", device=DEVICE, canvas_size=size
        )

    black, white = framed("black"), framed("white")
    shows = ImageChops.difference(white, black).convert("L")
    opaque = shows.point(lambda v: 255 - v)

    picture = black.convert("RGBA")
    picture.putalpha(opaque)
    box = shows.point(lambda v: 255 if v > 128 else 0).getbbox()
    if box is None:
        raise SystemExit(f"{name}: storeframe drew no screen to put the clip in")
    return picture, box


def end_card(background, size, name: str, line: str | None) -> Image.Image:
    """The logo, the app's name under it, and for Lite the line about Pro."""
    card = gradient(size, *background).convert("RGBA")
    width, height = size

    icon = Image.open(ICON).convert("RGBA")
    side = round(width * 0.32)
    icon = icon.resize((side, side), Image.LANCZOS)
    top = round(height * 0.34)
    card.alpha_composite(icon, ((width - side) // 2, top))

    pen = ImageDraw.Draw(card)

    def text(words, weight, scale, y):
        font = ImageFont.truetype(str(FONT), round(width * scale))
        font.set_variation_by_name(weight)
        left, _, right, bottom = pen.textbbox((0, 0), words, font=font)
        pen.text(((width - (right - left)) / 2, y), words, font=font, fill="white")
        return y + bottom

    below = text(name, "Bold", 0.075, top + side + round(height * 0.04))
    if line:
        text(line, "Regular", 0.048, below + round(height * 0.03))

    return card.convert("RGB")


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


def segment(ffmpeg, ffprobe, clip: Path, picture: Path, box, seconds: float, size, out: Path):
    """One beat: the clip fitted to its length, scaled into the screen, under the frame.

    The still screen before the first change is cut to a moment: it is the recorder starting.
    """
    start = max(0.0, first_change(ffprobe, clip) - LEAD)
    took = seconds_of(ffprobe, clip) - start
    stretch = seconds / took
    left, top, right, bottom = box
    graph = (
        f"[0:v]setpts={stretch:.5f}*PTS,fps=30,"
        f"scale={right - left}:{bottom - top}:flags=lanczos,"
        f"pad={size[0]}:{size[1]}:{left}:{top}:black[screen];"
        f"[screen][1:v]overlay=0:0:format=auto,format=yuv420p[v]"
    )
    subprocess.run(
        # seeking the input, unlike trim, keeps the still frame the cut lands in
        [ffmpeg, "-y", "-v", "error", "-ss", f"{start:.3f}", "-i", str(clip),
         "-loop", "1", "-i", str(picture),
         "-filter_complex", graph, "-map", "[v]", "-t", f"{seconds:.3f}", *ENCODE, str(out)],
        check=True,
    )
    if not 0.7 <= stretch <= 1.4:
        print(f"note: {clip.name} took {took:.1f}s for a {seconds:g}s beat", file=sys.stderr)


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

    frames = json.loads(FRAMES.read_text(encoding="utf-8"))
    video = frames["video"]
    size = tuple(video["size"])
    gallery = design(frames, args.locale)
    args.out.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory() as temp:
        work = Path(temp)
        parts = []
        for beat in video["beats"]:
            clip = args.clips / f"phone-{beat['name']}.mp4"
            if not clip.is_file():
                raise SystemExit(f"no clip for {beat['name']}: {clip}")
            picture, box = matte(gallery, beat["name"], size_of(args.ffprobe, clip), size)
            framed = work / f"{beat['name']}.png"
            picture.save(framed)
            part = work / f"{beat['name']}.mp4"
            segment(args.ffmpeg, args.ffprobe, clip, framed, box, beat["seconds"], size, part)
            parts.append(part)

        end = video["end"]
        background = frames["backgrounds"][end["background"]]
        line = end["pro_line"].get(args.locale) or end["pro_line"][frames.get("fallback_locale", "en-US")]
        for cut in ("pro", "lite"):
            name = TITLES[cut].read_text(encoding="utf-8").strip().split(" - ")[0]
            card = work / f"end-{cut}.png"
            end_card(background, size, name, line if cut == "lite" else None).save(card)
            closing = work / f"end-{cut}.mp4"
            still(args.ffmpeg, card, end["seconds"], closing)

            out = args.out / f"promo-{cut}-{args.locale}.mp4"
            join(args.ffmpeg, [*parts, closing], out, work)
            print(f"wrote {out} ({seconds_of(args.ffprobe, out):.1f}s)")


if __name__ == "__main__":
    main()
