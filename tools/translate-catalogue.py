#!/usr/bin/env python3
"""Writes ui/src/main/assets/translate/catalogue.json: the pinned list of language model files Mack may download.

Usage (run from the repository root; the records file is untrusted data, so keep it in a folder of its own):
  curl -sS -o /some/empty/dir/records.json \
    https://firefox.settings.services.mozilla.com/v1/buckets/main/collections/translations-models-v2/records
  python3 -I tools/translate-catalogue.py /some/empty/dir/records.json 2026-12-28 ui/src/main/assets/translate/catalogue.json

The engine (assets/translate/bergamot-translator.wasm, major version 4) reads models of major version 3.
Records for test channels and for systems other than Android are left out.
"""
import collections
import json
import sys

# Firefox's filter expressions, as they apply to a release build on Android. Anything else is left out.
APPLIES = {"", "env.appinfo.OS == 'Android'"}


def version_key(text):
    return tuple(int(part) for part in text.split("."))


def main(records_path, fetched, out_path):
    with open(records_path, encoding="utf-8") as handle:
        records = json.load(handle)["data"]
    pairs = collections.defaultdict(lambda: collections.defaultdict(dict))
    for record in records:
        version = record["version"]
        if record.get("filter_expression", "").strip() not in APPLIES:
            continue
        if not all(part.isdigit() for part in version.split(".")) or not version.startswith("3."):
            continue
        pair = (record["sourceLanguage"], record["targetLanguage"])
        attachment = record["attachment"]
        # Within a version, an Android-only record wins over a general one.
        old = pairs[pair][version].get(record["fileType"])
        if old is not None and not record.get("filter_expression"):
            continue
        pairs[pair][version][record["fileType"]] = {
            "type": record["fileType"],
            "name": record["name"],
            "location": attachment["location"],
            "size": attachment["size"],
            "sha256": attachment["hash"],
            "rawSize": record["decompressedSize"],
            "rawSha256": record["decompressedHash"],
        }
    models = []
    for (source, target), versions in sorted(pairs.items()):
        for version in sorted(versions, key=version_key, reverse=True):
            files = versions[version]
            vocab = "vocab" in files or ("srcvocab" in files and "trgvocab" in files)
            if "model" in files and "lex" in files and vocab:
                models.append({"from": source, "to": target, "version": version,
                               "files": [files[kind] for kind in sorted(files)]})
                break
    with open(out_path, "w", encoding="utf-8") as handle:
        json.dump({"fetched": fetched, "models": models}, handle, separators=(",", ":"))
        handle.write("\n")
    print(len(models), "models")


if __name__ == "__main__":
    main(*sys.argv[1:4])
