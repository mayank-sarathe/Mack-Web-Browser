#!/usr/bin/env python3
"""Records where the bundled ad-blocking pieces come from, in shields/filter-sources.json. Downloads nothing.

    tools/record-filter-sources.py                          after changing a file in shields/src/main/assets/filters/ or Cargo.lock
    tools/record-filter-sources.py --ublock-commit <sha>    after rebuilding resources.json from another uBlock checkout
                                                            (tools/build-resources.mjs passes it itself)

A unit test compares the record with the files, so a change that is not recorded fails the build.
"""
import argparse, hashlib, json, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RECORD = os.path.join(ROOT, "shields", "filter-sources.json")
FILTERS = os.path.join(ROOT, "shields", "src", "main", "assets", "filters")
LOCK = os.path.join(ROOT, "shields", "rust", "Cargo.lock")

def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--ublock-commit", help="the full commit of the uBlock checkout resources.json was built from")
    a = ap.parse_args()
    try:
        with open(RECORD, encoding="utf-8") as f: record = json.load(f)
    except FileNotFoundError:
        record = {}
    commit = a.ublock_commit or record.get("ublock", {}).get("commit", "")
    if not re.fullmatch(r"[0-9a-f]{40}", commit): sys.exit("Pass --ublock-commit with the full 40-character commit.")
    with open(LOCK, encoding="utf-8") as f:
        adblock = re.search(r'name = "adblock"\nversion = "([^"]+)"\nsource = "[^"]+"\nchecksum = "([0-9a-f]{64})"', f.read())
    if not adblock: sys.exit("adblock is not in Cargo.lock as expected.")
    files = {}
    for name in sorted(os.listdir(FILTERS)):
        with open(os.path.join(FILTERS, name), "rb") as f: files[name] = hashlib.sha256(f.read()).hexdigest()
    record = {"adblock_rust": {"version": adblock.group(1), "crate_sha256": adblock.group(2)},
              "ublock": {"repository": "https://github.com/gorhill/uBlock", "commit": commit},
              "sha256": files}
    with open(RECORD, "w", encoding="utf-8") as f:
        json.dump(record, f, indent=2); f.write("\n")
    print("wrote " + os.path.relpath(RECORD, ROOT))
    with open(os.path.join(ROOT, "NOTICE"), encoding="utf-8") as f:
        if commit not in f.read(): print("NOTICE still names another uBlock commit: change it too")

if __name__ == "__main__":
    main()
