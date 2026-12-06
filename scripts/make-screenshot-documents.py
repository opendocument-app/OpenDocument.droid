#!/usr/bin/env python3
"""Builds the documents the play store screenshots are taken of.

A reader's screenshots are mostly the document it is reading, so these are
written rather than borrowed: a report, a spreadsheet, a deck and the rest of a
folder around them, in every language the store has a listing for. The
screenshot of the German store shows a German document.

The documents themselves come from `sampledoc`
(https://github.com/opendocument-app/sampledoc), shared with the iOS app and
pinned in `scripts/requirements.txt`. What stays here is where they go and
which locale reads which language, from `store_screenshots.LOCALES`.

They are written into the *test* apk's assets, not the app's, and laid out on
the device by `ScreenshotTests`. An instrumented test runs in the app's own
process, so nothing about the screenshots has to exist in a build that ships:
no back door, no debug-only asset, no line in `MainActivity`.

    python3 -m pip install -r scripts/requirements.txt
    python3 scripts/make-screenshot-documents.py
    python3 scripts/make-screenshot-documents.py --language en    one of them

What it writes is not committed - the screenshot lane runs this before it
builds. The packages are reproducible, so a rerun writes the same documents.
"""

import argparse
import itertools
import json
import re
import zipfile
from pathlib import Path

import store_screenshots as store

SAMPLES = (
    Path(__file__).resolve().parent.parent / "app" / "src" / "androidTest" / "assets" / "screenshots"
)

REQUIREMENTS = Path(__file__).resolve().with_name("requirements.txt")


def pinned() -> str:
    """The sampledoc version requirements.txt asks for."""
    for line in REQUIREMENTS.read_text(encoding="utf-8").splitlines():
        found = re.fullmatch(r"sampledoc==(\S+)", line.strip())
        if found:
            return found.group(1)

    raise SystemExit(f"{REQUIREMENTS.name} pins no sampledoc==<version>")


# The promo video types a number into the sheet and shows the totals follow, which
# sampledoc's sheet cannot: its totals are numbers. So the video opens a copy whose
# totals are formulas over the same values, agreed with the iOS app so both films
# show one sheet; it belongs in sampledoc. The store pictures keep sampledoc's sheet.
CELL = re.compile(r"<table:table-cell\b[^>]*?(?:/>|>.*?</table:table-cell>)", re.S)
ROW = re.compile(r"<table:table-row\b.*?</table:table-row>", re.S)
COLUMNS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"


def write_totals(sheet: Path) -> Path:
    """Writes `sample-sheet-totals-<language>.ods` beside `sample-sheet-<language>.ods`.

    The first sheet's last column and last row are its totals: each becomes the SUM of
    its row's months, or of its column's items, cached as the number it already shows.
    """
    with zipfile.ZipFile(sheet) as source:
        parts = {name: source.read(name) for name in source.namelist()}

    content = parts["content.xml"].decode("utf-8")
    start = content.index("<table:table ")
    end = content.index("</table:table>", start)
    rows = ROW.findall(content, start, end)

    def summed(number: int, row: str) -> str:
        cells = CELL.findall(row)

        counted = itertools.count()

        def with_formula(found: re.Match) -> str:
            at, cell = next(counted), found.group(0)
            if at == len(cells) - 1:
                formula = f"of:=SUM([.B{number}:.{COLUMNS[at - 1]}{number}])"
            elif number == len(rows) and at > 0:
                formula = f"of:=SUM([.{COLUMNS[at]}2:.{COLUMNS[at]}{number - 1}])"
            else:
                return cell
            attribute = f'<table:table-cell table:formula="{formula}" '
            return cell.replace("<table:table-cell ", attribute, 1)

        return CELL.sub(with_formula, row)

    numbered = itertools.count(1)

    def with_totals(found: re.Match) -> str:
        number = next(numbered)
        # the head row names the months and holds no total
        return found.group(0) if number == 1 else summed(number, found.group(0))

    table = ROW.sub(with_totals, content[start:end])
    parts["content.xml"] = (content[:start] + table + content[end:]).encode("utf-8")

    target = sheet.with_name(sheet.name.replace("sample-sheet-", "sample-sheet-totals-"))
    with zipfile.ZipFile(target, "w") as out:
        # the mimetype first and stored, as odf asks, and no dates: a rerun writes the same bytes
        out.writestr(zipfile.ZipInfo("mimetype"), parts.pop("mimetype"), zipfile.ZIP_STORED)
        for name, data in parts.items():
            out.writestr(zipfile.ZipInfo(name), data, zipfile.ZIP_DEFLATED)
    return target


def main(argv=None) -> None:
    # The languages the store is photographed in, and so the ones there are
    # documents for. The locale table travels with the documents rather than
    # being written out a second time in `ScreenshotTests`: which locale reads
    # which language's documents is one fact, and a second copy can only disagree.
    spoken = sorted({language for language in store.LOCALES.values() if language})

    parser = argparse.ArgumentParser(description="Write the documents the store screenshots open.")
    parser.add_argument(
        "--language", action="append", choices=spoken,
        help="only this language, repeatable; default is all of them. What to reach for when a "
             "change is worded in English first and the rest are to follow.")
    args = parser.parse_args(argv)

    wanted = pinned()
    try:
        import sampledoc
    except ImportError:
        raise SystemExit(
            f"sampledoc is not installed - python3 -m pip install -r scripts/{REQUIREMENTS.name}"
        ) from None

    # A different version writes different documents, and the screenshots would
    # change with whoever happened to take them.
    if sampledoc.__version__ != wanted:
        raise SystemExit(
            f"sampledoc {sampledoc.__version__} is installed but {wanted} is pinned - "
            f"python3 -m pip install -r scripts/{REQUIREMENTS.name}"
        )

    missing = sorted(set(spoken) - set(sampledoc.languages()))
    if missing:
        raise SystemExit(
            f"store_screenshots.py photographs languages sampledoc has no documents in: {missing}"
        )

    written = sampledoc.generate(SAMPLES, languages=args.language or spoken)
    for sheet in sorted(SAMPLES.glob("sample-sheet-*.ods")):
        if not sheet.name.startswith("sample-sheet-totals-"):
            write_totals(sheet)

    details = sampledoc.manifest(store.LOCALES)
    details["languages"] = {language: details["languages"][language] for language in spoken}
    (SAMPLES / "screenshot-names.json").write_text(
        json.dumps(details, ensure_ascii=False, indent=1, sort_keys=True) + "\n", encoding="utf-8"
    )

    print(f"wrote {len(written)} documents in {len(args.language or spoken)} languages to {SAMPLES}")


if __name__ == "__main__":
    main()
