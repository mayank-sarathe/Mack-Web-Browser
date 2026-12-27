import contextlib
import http.client
import io
import json
import os
import re
import sqlite3
import tempfile
import threading
import unittest

import counts

HERE = os.path.dirname(os.path.abspath(__file__))
with open(os.path.join(HERE, "sample-payloads.jsonl"), encoding="utf-8") as f:
    SAMPLES = [line.strip() for line in f if line.strip()]
PING = json.loads(SAMPLES[0])


class AllowList(unittest.TestCase):
    def pairs(self, data):
        return counts.counters(json.dumps(data).encode(), {"2.0.10"})

    def test_every_sample_payload_is_accepted(self):
        for line in SAMPLES:
            self.assertIsNotNone(counts.counters(line.encode(), {"2.0.10"}), line)

    def test_a_ping_counts_each_field_alone_for_each_flag_set(self):
        pairs = self.pairs({**PING, "weekly": True, "monthly": False, "first": False})
        self.assertEqual(8, len(pairs))
        self.assertIn(("daily.version", "2.0.10"), pairs)
        self.assertIn(("weekly.device", "phone"), pairs)
        self.assertFalse([q for q, _ in pairs if q.startswith(("monthly.", "first."))])

    def test_an_unlisted_version_is_counted_as_other(self):
        self.assertIn(("daily.version", "other"), self.pairs({**PING, "version": "9.9.9"}))

    def test_anything_off_the_list_is_refused(self):
        bad = [
            {**PING, "id": "abc"}, {k: v for k, v in PING.items() if k != "device"}, {**PING, "device": "Pixel 9"},
            {**PING, "version": "2.0.10 from 10.0.0.1"}, {**PING, "version": 2}, {**PING, "weekly": 1}, {**PING, "daily": False},
            {**PING, "android": ["15+"]}, {"q": "shields", "a": "custom"}, {"q": "shields", "a": "off", "x": 1},
            {"q": "url", "a": "on"}, {"q": ["ping"]}, {}, [], "ping", 1,
        ]
        for data in bad:
            self.assertIsNone(self.pairs(data), data)
        for body in (b"", b"q=ping", b"\xff", b"[" * 512):
            self.assertIsNone(counts.counters(body, set()), body)

    def test_the_current_app_version_is_listed(self):
        gradle = os.path.join(HERE, "..", "app", "build.gradle")
        if not os.path.exists(gradle):
            self.skipTest("server deployed without the app sources")
        with open(gradle, encoding="utf-8") as f:
            version = re.search(r"versionName '([^']+)'", f.read()).group(1)
        self.assertIn(version, counts.load_versions())


class Endpoint(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.path = os.path.join(self.dir.name, "counts.db")
        self.server = counts.Server(("127.0.0.1", 0), counts.Store(self.path), {"2.0.10"})
        self.output = io.StringIO()
        self.redirect = contextlib.redirect_stderr(self.output)
        self.redirect.__enter__()
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.server.store.close()
        self.redirect.__exit__(None, None, None)
        self.dir.cleanup()

    def request(self, method, path, body=None, headers={}):
        c = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=5)
        try:
            c.request(method, path, body, headers)
            r = c.getresponse()
            return r.status, dict(r.getheaders()), r.read().decode()
        finally:
            c.close()

    def rows(self):
        with contextlib.closing(sqlite3.connect(self.path)) as db:
            return db.execute("SELECT date, question, answer, n FROM counts").fetchall()

    def test_a_count_only_adds_to_a_counter_and_returns_nothing(self):
        for _ in range(3):
            status, headers, body = self.request("POST", "/v1/count", '{"q":"shields","a":"strict"}',
                                                 {"X-Forwarded-For": "203.0.113.7", "User-Agent": "secret-agent"})
            self.assertEqual((204, ""), (status, body))
            self.assertNotIn("Set-Cookie", headers)
        self.assertEqual([(counts.today(), "answer.shields", "strict", 3)], self.rows())

    def test_nothing_about_the_caller_is_stored_or_printed(self):
        self.request("POST", "/v1/count", SAMPLES[0], {"X-Forwarded-For": "203.0.113.7", "User-Agent": "secret-agent"})
        self.request("POST", "/v1/count", "not json 203.0.113.7", {"User-Agent": "secret-agent"})
        self.request("GET", "/secret-path")
        self.request("BREW", "/secret-path")
        with open(self.path, "rb") as f:
            stored = f.read()
        for secret in (b"203.0.113.7", b"secret-agent", b"127.0.0.1", b"secret-path"):
            self.assertNotIn(secret, stored)
        self.assertEqual("", self.output.getvalue())

    def test_bad_requests_add_nothing(self):
        self.assertEqual(400, self.request("POST", "/v1/count", '{"q":"x"}')[0])
        self.assertEqual(413, self.request("POST", "/v1/count", "x" * 513)[0])
        self.assertEqual(404, self.request("POST", "/other", "{}")[0])
        self.assertEqual(411, self.request("POST", "/v1/count", headers={"Content-Length": "-1"})[0])
        self.assertEqual([], self.rows())

    def test_the_page_shows_finished_days_and_hides_small_counts(self):
        store = self.server.store
        for _ in range(9):
            store.add("2000-01-01", [("answer.layout", "shelf")])
        for _ in range(10):
            store.add("2000-01-01", [("answer.layout", "auto")])
        store.add(counts.today(), [("answer.layout", "classic")])
        status, _, page = self.request("GET", "/")
        self.assertEqual(200, status)
        self.assertIn("<td>shelf</td><td>&lt;10</td>", page)
        self.assertIn("<td>auto</td><td>10</td>", page)
        self.assertNotIn("classic", page)
        self.assertEqual(20, sum(r[3] for r in self.rows()))  # reading changed nothing


if __name__ == "__main__":
    unittest.main()
