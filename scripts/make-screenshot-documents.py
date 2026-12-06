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


# The promo video types a number into the sheet and shows the total follow, which
# sampledoc's sheet cannot: its totals are numbers. So the video opens a copy
# whose totals are formulas, with one month left empty to type into. The store
# pictures keep opening the sheet as sampledoc wrote it.
EMPTIED_ROW = 2  # Travel, below the head row
EMPTIED_COLUMN = 6  # Jun, left of the total
CELL = re.compile(r"<table:table-cell\b[^>]*?(?:/>|>.*?</table:table-cell>)", re.S)
ROW = re.compile(r"<table:table-row\b.*?</table:table-row>", re.S)
VALUE = re.compile(r'office:value="([^"]+)"')


def write_totals(sheet: Path) -> Path:
    """Writes `sample-sheet-totals-<language>.ods` beside `sample-sheet-<language>.ods`."""
    with zipfile.ZipFile(sheet) as source:
        parts = {name: source.read(name) for name in source.namelist()}

    content = parts["content.xml"].decode("utf-8")
    table_start = content.index("<table:table ")
    table_end = content.index("</table:table>", table_start)
    table = content[table_start:table_end]

    counted = itertools.count()

    def with_total(found: re.Match) -> str:
        row, number = found.group(0), next(counted)
        cells = CELL.findall(row)
        if number == 0 or len(cells) < 3:
            return row

        figures = cells[1:-1]
        if number == EMPTIED_ROW:
            figures[EMPTIED_COLUMN - 1] = "<table:table-cell/>"
        total = f"{sum(float(v) for f in figures for v in VALUE.findall(f)):g}"
        last = chr(ord("A") + len(cells) - 2)
        formula = (
            f'<table:table-cell table:formula="of:=SUM([.B{number + 1}:.{last}{number + 1}])"'
            f' office:value-type="float" office:value="{total}"><text:p>{total}</text:p>'
            "</table:table-cell>"
        )
        opening = row[: row.index(">") + 1]
        return opening + "".join([cells[0], *figures, formula]) + "</table:table-row>"

    table = ROW.sub(with_total, table)

    content = content[:table_start] + table + content[table_end:]
    parts["content.xml"] = content.encode("utf-8")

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
