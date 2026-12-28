#!/usr/bin/env python3
"""Writes the placeholder file of every usage counter and prints the gh command that uploads them. Publishes nothing itself.

    python3 tools/make-usage-counters.py                  # all counters: for creating the release once
    python3 tools/make-usage-counters.py --version 2.0.11 # only a new release's version counter: for adding it
"""
import argparse
import pathlib
import re
import shlex

ROOT = pathlib.Path(__file__).resolve().parent.parent
REPO = "mayank-sarathe/mack-usage-counters"
TAG = "usage-counters"
VERSION = re.compile(r"[0-9]{1,3}(\.[0-9]{1,3}){1,3}")


def lines(path):
    return [s.strip() for s in path.read_text(encoding="utf-8").splitlines() if s.strip() and not s.startswith("#")]


def versions():
    built = re.search(r"versionName\s+'([^']+)'", (ROOT / "app" / "build.gradle").read_text(encoding="utf-8")).group(1)
    return sorted({built, *lines(ROOT / "server" / "versions.txt"), "other"})


def main():
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument("--out", type=pathlib.Path, default=ROOT / "build" / "usage-counters")
    p.add_argument("--version", help="write only this version's counter")
    args = p.parse_args()
    if args.version:
        if not VERSION.fullmatch(args.version):
            p.error("not a version number")
        names = ["version-" + args.version]
    else:
        names = lines(ROOT / "tools" / "usage-counters.txt") + ["version-" + v for v in versions()]
    args.out.mkdir(parents=True, exist_ok=True)
    files = []
    for name in names:
        f = args.out / (name + ".txt")
        f.write_text(name + "\n", encoding="utf-8")
        files.append(shlex.quote(str(f)))
    print(f"Wrote {len(files)} files to {args.out}\n")
    if args.version:
        print("Add it to the release (never use --clobber: replacing a file resets its count):\n")
        print(f"gh release upload {TAG} {' '.join(files)} --repo {REPO}")
    else:
        print("Create the release once. It must stay a prerelease, so it is never shown as the latest version:\n")
        print(f"gh release create {TAG} {' '.join(files)} --repo {REPO} --prerelease --latest=false "
              "--title 'Usage counters' --notes 'Not a download. The app fetches these tiny files so that GitHub counts them: see PRIVACY.md.'")


if __name__ == "__main__":
    main()
