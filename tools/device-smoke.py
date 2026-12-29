#!/usr/bin/env python3
"""Smoke test of an installed Mack build on an Android emulator: it starts, loads pages, follows a link, opens and
closes tabs, restores the front tab after being killed, and does not crash.

    python3 -I tools/device-smoke.py --serial emulator-5554

Pages come from a server this script runs itself, so a request in its log is proof that Mack loaded the page.
It only runs on an emulator: it force-stops Mack, types into it and leaves a few tabs open.
"""
import argparse
import http.server
import os
import shutil
import subprocess
import sys
import threading
import time

PACKAGE = 'io.github.mackweb.browser'
ACTIVITY = PACKAGE + '/.MainActivity'
CTRL, T, W = '113', '48', '51'

requested = []


class Pages(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        requested.append(self.path)
        link = '<a href="/linked" style="display:block;height:90vh;font-size:12vw">next page</a>'
        body = f'<!doctype html><title>Smoke {self.path}</title>{link if self.path.startswith("/start") else self.path}'
        self.send_response(200)
        self.send_header('Content-Type', 'text/html')
        self.send_header('Cache-Control', 'no-store')
        self.end_headers()
        self.wfile.write(body.encode())

    def log_message(self, *args):
        pass


def find_adb():
    home = os.environ.get('ANDROID_HOME') or os.path.expanduser('~/Android/Sdk')
    local = os.path.join(home, 'platform-tools', 'adb')
    return local if os.path.exists(local) else shutil.which('adb') or sys.exit('adb not found: set ANDROID_HOME')


class Device:
    def __init__(self, serial):
        self.base = [find_adb(), '-s', serial]

    def __call__(self, *args, timeout=40):
        return subprocess.run(self.base + list(args), capture_output=True, text=True, timeout=timeout).stdout

    def open(self, url):
        self('shell', 'am', 'start', '-W', '-a', 'android.intent.action.VIEW', '-d', url, '-n', ACTIVITY)

    def pid(self):
        return self('shell', 'pidof', PACKAGE).strip()


def wait_for(path, seconds=20):
    end = time.time() + seconds
    while time.time() < end:
        if path in requested:
            return True
        time.sleep(0.25)
    return False


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--serial', required=True)
    serial = parser.parse_args().serial
    device = Device(serial)
    if device('shell', 'getprop', 'ro.kernel.qemu').strip() != '1' and device('shell', 'getprop', 'ro.boot.qemu').strip() != '1':
        sys.exit(f'{serial} is not an emulator: refusing to drive it')
    if PACKAGE not in device('shell', 'pm', 'list', 'packages', PACKAGE):
        sys.exit('Mack is not installed on this emulator')

    server = http.server.ThreadingHTTPServer(('127.0.0.1', 0), Pages)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    port = server.server_address[1]
    device('reverse', f'tcp:{port}', f'tcp:{port}')
    site = f'http://127.0.0.1:{port}'
    failures = []

    def check(name, ok):
        print(('PASS  ' if ok else 'FAIL  ') + name, flush=True)
        if not ok:
            failures.append(name)

    try:
        stamp = str(int(time.time()))
        device('logcat', '-b', 'crash', '-c')
        device('shell', 'am', 'force-stop', PACKAGE)
        device('shell', 'am', 'start', '-W', '-n', ACTIVITY)
        check('starts', bool(device.pid()))

        device.open(f'{site}/start{stamp}')
        check('loads a page opened from another app', wait_for(f'/start{stamp}'))

        time.sleep(3)
        width, height = map(int, device('shell', 'wm', 'size').split()[-1].split('x'))
        device('shell', 'input', 'tap', str(width // 2), str(height // 2))
        check('follows a tapped link', wait_for('/linked'))

        device.open(f'{site}/second{stamp}')
        check('loads a second page', wait_for(f'/second{stamp}'))
        first = device.pid()
        keys = int(device('shell', 'getprop', 'ro.build.version.sdk')) >= 31  # Android 11 has no `input keycombination`
        if keys:
            for key in (T, T, T, W, W, W):
                device('shell', 'input', 'keycombination', CTRL, key)
                time.sleep(1.5)  # a slow emulator delivers a key late, and a late Ctrl+W closes the next page instead
        device.open(f'{site}/after-tabs{stamp}')
        loaded = wait_for(f'/after-tabs{stamp}') and device.pid() == first
        if keys:
            check('opens and closes tabs without restarting', loaded)
        else:
            print('SKIP  opening and closing tabs: this Android cannot send Ctrl shortcuts')
            check('loads a third page without restarting', loaded)

        time.sleep(5)  # the tab list is saved shortly after it changes
        device('shell', 'input', 'keyevent', 'KEYCODE_HOME')
        time.sleep(2)
        device('shell', 'am', 'force-stop', PACKAGE)
        requested.clear()
        device('shell', 'am', 'start', '-W', '-n', ACTIVITY)
        check('restores the front tab after being killed', wait_for(f'/after-tabs{stamp}', 30))

        crashes = [line for line in device('logcat', '-b', 'crash', '-d').splitlines() if PACKAGE in line]
        check('no crash logged', not crashes)
        for line in crashes[:10]:
            print('      ' + line)
    finally:
        device('reverse', '--remove', f'tcp:{port}')
        server.shutdown()

    print(f'{len(failures)} failed' if failures else 'all passed')
    sys.exit(1 if failures else 0)


if __name__ == '__main__':
    main()
