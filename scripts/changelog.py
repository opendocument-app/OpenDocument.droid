#!/usr/bin/env python3
# Assemble the changelog.d fragments, and cut them into CHANGELOG.md.
#
#     scripts/changelog.py              print what the next section says
#     scripts/changelog.py cut 4.30.0   write it as `## 4.30.0`, delete the fragments

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FRAGMENTS = ROOT / "changelog.d"
CHANGELOG = ROOT / "CHANGELOG.md"

HEADING = "## {version}"

# groups named here come first, in this order; any other group follows in the
# order the fragments name it
GROUP_ORDER = ()

GROUP = re.compile(r"^### +(.+?)\s*$")


def fragments():
    return sorted(path for path in FRAGMENTS.glob("*.md") if path.name != "README.md")


def join(chunks):
    """List items one per line, anything else a paragraph of its own."""
    text = ""
    for chunk in chunks:
        if text:
            text += "\n" if chunk.startswith(("- ", "* ")) else "\n\n"
        text += chunk
    return text


def chunks(path):
    """Each run of lines in a fragment, with the `###` group it sits under."""
    group, lines = None, []
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.startswith("## "):
            raise ValueError(f"{path.name} has a '##' heading, which would end the section")
        named = GROUP.match(line)
        if named:
            yield group, "\n".join(lines).strip("\n")
            group, lines = named.group(1), []
        else:
            lines.append(line)
    yield group, "\n".join(lines).strip("\n")


def assemble(paths):
    """The section the fragments make, with their `###` groups merged by name."""
    groups = {None: []}
    for path in paths:
        for group, chunk in chunks(path):
            if chunk:
                groups.setdefault(group, []).append(chunk)

    order = [None] + [g for g in GROUP_ORDER if g in groups]
    order += [g for g in groups if g not in order]
    blocks = []
    for group in order:
        if not groups.get(group):
            continue
        body = join(groups[group])
        blocks.append(body if group is None else f"### {group}\n\n{body}")
    return "\n\n".join(blocks)


def unreleased():
    """What the next section says. Raises ValueError if no fragment says anything."""
    body = assemble(fragments())
    if not body:
        raise ValueError(
            "changelog.d has no entries. Add one in the pull request that makes a "
            "change - a release with nothing user facing in it should say so."
        )
    return body


def cut(version, changelog=CHANGELOG):
    """Write the fragments into the changelog under `version`, and delete them."""
    version = version.strip().removeprefix("v")
    text = changelog.read_text(encoding="utf-8")
    heading = HEADING.format(version=version)
    if re.search(rf"^## +\[?v?{re.escape(version)}\]?(\s|$)", text, re.MULTILINE):
        raise ValueError(f"CHANGELOG.md already has a section for {version}. Edit it there.")
    if re.search(r"^## +Unreleased\s*$", text, re.MULTILINE | re.IGNORECASE):
        raise ValueError(
            "CHANGELOG.md has an 'Unreleased' section, which the cut would leave behind. "
            "Move its entries into changelog.d first."
        )

    body = unreleased()
    first = re.search(r"^## ", text, re.MULTILINE)
    at = first.start() if first else len(text)
    changelog.write_text(f"{text[:at]}{heading}\n\n{body}\n\n{text[at:]}", encoding="utf-8")
    for path in fragments():
        path.unlink()
    print(f"cut {heading}")


def main(argv=None):
    parser = argparse.ArgumentParser(description="Assemble or cut the changelog.d fragments.")
    commands = parser.add_subparsers(dest="command")
    cutting = commands.add_parser("cut", help="write the fragments into CHANGELOG.md")
    cutting.add_argument("version", help="the version the section is headed with, e.g. 4.30.0")
    args = parser.parse_args(argv)

    try:
        if args.command == "cut":
            cut(args.version)
        else:
            print(unreleased())
    except ValueError as reason:
        print(reason, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
