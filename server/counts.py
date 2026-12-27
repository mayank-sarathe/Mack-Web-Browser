#!/usr/bin/env python3
# Mack Web Browser usage counts. GPL-3.0, like the rest of the repository.
"""One endpoint that adds to counters and one page that reads them. Standard library only.

Kept: (UTC date, question, answer) and a number. Not kept, logged or printed: addresses, headers, request bodies.
"""
import argparse
import html
import json
import os
import re
import sqlite3
import sys
import threading
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PATH = "/v1/count"
MAX_BODY = 512
SHOWN_FROM = 10  # smaller counts are shown as "<10"

PING_VALUES = {
    "channel": ("release", "debug"),
    "android": ("11-12", "13-14", "15+"),
    "device": ("phone", "tablet"),
}
FLAGS = ("daily", "weekly", "monthly", "first")
PING_KEYS = {"q", "version", *PING_VALUES, *FLAGS}
ANSWERS = {
    "layout": ("auto", "bar_dock", "centered", "classic", "shelf"),
    "shields": ("standard", "strict", "maximum", "off"),
    "private_lock": ("on", "off"),
    "drive_sync": ("on", "off"),
    "sponsorblock": ("on", "off"),
}
VERSION = re.compile(r"[0-9]{1,3}(\.[0-9]{1,3}){1,3}")
VERSIONS_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "versions.txt")


def load_versions(path=VERSIONS_FILE):
    """The released versions that get their own counter; any other is counted as "other"."""
    with open(path, encoding="utf-8") as f:
        return frozenset(line.strip() for line in f if line.strip() and not line.startswith("#"))


def counters(body, versions):
    """The (question, answer) counters one request body adds to, or None if any part of it is not on the allow-list."""
    try:
        data = json.loads(body.decode("utf-8"))
    except (ValueError, RecursionError):
        return None
    if not isinstance(data, dict) or not isinstance(data.get("q"), str):
        return None
    q = data["q"]
    if q in ANSWERS:
        if set(data) != {"q", "a"} or data["a"] not in ANSWERS[q]:
            return None
        return [("answer." + q, data["a"])]
    if q != "ping" or set(data) != PING_KEYS:
        return None
    if any(data[k] not in allowed for k, allowed in PING_VALUES.items()):
        return None
    if any(type(data[k]) is not bool for k in FLAGS) or not data["daily"]:
        return None
    version = data["version"]
    if not isinstance(version, str) or not (version == "other" or VERSION.fullmatch(version)):
        return None
    values = {"version": version if version in versions else "other"}
    values.update((k, data[k]) for k in PING_VALUES)
    # Each field is counted by itself, never in combination, so no row describes one kind of device.
    return [(f"{flag}.{field}", value) for flag in FLAGS if data[flag] for field, value in values.items()]


def today():
    return datetime.now(timezone.utc).date().isoformat()


class Store:
    def __init__(self, path):
        self.lock = threading.Lock()
        self.db = sqlite3.connect(path, check_same_thread=False)
        with self.db:
            self.db.execute("CREATE TABLE IF NOT EXISTS counts (date TEXT NOT NULL, question TEXT NOT NULL, "
                            "answer TEXT NOT NULL, n INTEGER NOT NULL, PRIMARY KEY (date, question, answer))")

    def add(self, date, pairs):
        with self.lock, self.db:
            self.db.executemany("INSERT INTO counts VALUES (?, ?, ?, 1) ON CONFLICT (date, question, answer) DO UPDATE SET n = n + 1",
                                [(date, q, a) for q, a in pairs])

    def rows(self, before):
        """Finished days only, newest first, so the page cannot be watched to see single requests arrive."""
        with self.lock:
            return self.db.execute("SELECT date, question, answer, n FROM counts WHERE date < ? "
                                   "ORDER BY date DESC, question, answer", (before,)).fetchall()

    def close(self):
        self.db.close()


def totals_page(rows):
    cells = "".join(
        f"<tr><td>{html.escape(d)}</td><td>{html.escape(q)}</td><td>{html.escape(a)}</td>"
        f"<td>{n if n >= SHOWN_FROM else '&lt;%d' % SHOWN_FROM}</td></tr>"
        for d, q, a, n in rows)
    return ("<!doctype html><html lang=\"en\"><meta charset=\"utf-8\"><title>Mack usage counts</title>"
            "<meta name=\"viewport\" content=\"width=device-width\">"
            "<style>body{font-family:sans-serif}td,th{padding:2px 12px;text-align:left}</style>"
            "<h1>Mack usage counts</h1>"
            f"<p>Totals per finished day (UTC). Counts under {SHOWN_FROM} are shown as &lt;{SHOWN_FROM}. Anyone can send a request, "
            "so treat these as estimates.</p>"
            f"<table><tr><th>Date</th><th>Question</th><th>Answer</th><th>Count</th></tr>{cells}</table></html>")


class Handler(BaseHTTPRequestHandler):
    server_version = "counts"
    sys_version = ""
    timeout = 10  # a client that stalls is dropped

    def log_message(self, format, *args):
        pass  # the default writes the client address and request line to stderr

    def reply(self, status, body=b"", content_type=None):
        self.send_response(status)
        if content_type:
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'")
        if status != 204:
            self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if body and self.command != "HEAD":
            self.wfile.write(body)

    def do_GET(self):
        if self.path != "/":
            return self.reply(404)
        self.reply(200, totals_page(self.server.store.rows(today())).encode("utf-8"), "text/html; charset=utf-8")

    do_HEAD = do_GET

    def do_POST(self):
        if self.path != PATH:
            return self.reply(404)
        length = self.headers.get("Content-Length", "")
        if not re.fullmatch(r"[0-9]{1,9}", length):
            return self.reply(411)
        if int(length) > MAX_BODY:
            return self.reply(413)
        pairs = counters(self.rfile.read(int(length)), self.server.versions)
        if pairs is None:
            return self.reply(400)
        self.server.store.add(today(), pairs)
        self.reply(204)


class Server(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, address, store, versions):
        super().__init__(address, Handler)
        self.store = store
        self.versions = versions

    def handle_error(self, request, client_address):
        # The default prints the client address and a traceback; only the kind of error is worth keeping.
        kind = sys.exc_info()[0]
        print("request failed:", kind.__name__ if kind else "unknown", file=sys.stderr)


def main():
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument("--host", default="127.0.0.1", help="put a TLS proxy in front; do not expose this directly")
    p.add_argument("--port", type=int, default=8787)
    p.add_argument("--db", default="counts.db")
    args = p.parse_args()
    server = Server((args.host, args.port), Store(args.db), load_versions())
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
        server.store.close()


if __name__ == "__main__":
    main()
