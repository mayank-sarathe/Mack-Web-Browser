#!/usr/bin/env python3
"""Prints the public download count of every usage counter, as tab-separated "date, counter, total" lines.

The totals run since each file was uploaded, so save the output (">> counts.tsv") and subtract to get a period.
Anyone can download a file again and again, so treat the numbers as estimates. No token is used.
"""
import datetime
import json
import sys
import urllib.error
import urllib.request

API = "https://api.github.com/repos/mayank-sarathe/mack-usage-counters/releases"


def get(url):
    request = urllib.request.Request(url, headers={"User-Agent": "usage-count-reader", "Accept": "application/vnd.github+json"})
    with urllib.request.urlopen(request, timeout=20) as reply:
        return json.load(reply)


def main():
    try:
        release = get(f"{API}/tags/usage-counters")
        assets, page = [], 1
        while True:
            batch = get(f"{API}/{int(release['id'])}/assets?per_page=100&page={page}")
            assets += batch
            if len(batch) < 100:
                break
            page += 1
    except urllib.error.HTTPError as e:
        sys.exit("The usage-counters release does not exist." if e.code == 404 else f"GitHub answered {e.code}.")
    except OSError as e:
        sys.exit(f"Could not reach GitHub: {e}")
    today = datetime.datetime.now(datetime.timezone.utc).date().isoformat()
    for a in sorted(assets, key=lambda a: a["name"]):
        print(today, a["name"].removesuffix(".txt"), a["download_count"], sep="\t")


if __name__ == "__main__":
    main()
