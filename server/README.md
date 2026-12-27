# Mack usage counts server

A small server that adds to counters. Python 3.8+ with SQLite 3.24+, standard library only. **The app does not send to this server**: its usage
counts are downloads of release files on GitHub (see PRIVACY.md and `tools/make-usage-counters.py`). Kept for later.

## What it does

- `POST /v1/count` takes one JSON object, checks every field against a fixed list, adds 1 to the matching counters and answers `204`.
  Anything else is refused: unknown fields, unknown values, bodies over 512 bytes.
- `GET /` is a read-only page of totals per finished UTC day. A count under 10 is shown as `<10`.
- The database holds only `(date, question, answer, count)`. No address, header, user agent or request body is stored, logged or printed.

## What is accepted

The daily ping:

```json
{"q":"ping","version":"2.0.10","channel":"release","android":"13-14","device":"phone","daily":true,"weekly":false,"monthly":false,"first":false}
```

One feature answer per request, `{"q":"…","a":"…"}`:

| `q` | `a` |
|---|---|
| `layout` | `auto`, `bar_dock`, `centered`, `classic`, `shelf` |
| `shields` | `standard`, `strict`, `maximum`, `off` |
| `private_lock`, `drive_sync`, `sponsorblock` | `on`, `off` |

Ping fields are counted one at a time for each flag that is true (`daily.version`, `weekly.android`, ...), never in combination.
Versions listed in `versions.txt` get their own counter, others count as `other`: **add each release to that file and restart.**

The format is built by `engine/.../UsageCounts.kt`; both test suites use `sample-payloads.jsonl`.

## Test

```sh
cd server && python3 -m unittest
```

## Deploy

On a small Linux server with a domain name, with no CDN in front (or name the CDN in PRIVACY.md):

```sh
sudo mkdir -p /opt/mack-counts
sudo cp counts.py versions.txt /opt/mack-counts/
sudo cp mack-counts.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now mack-counts
```

Get a certificate (for example with certbot), put `nginx.conf` in `/etc/nginx/conf.d/` with your domain filled in, then
`sudo nginx -t && sudo systemctl reload nginx`. Keep port 8787 closed to the outside.

## No logging

`nginx.conf` turns off the access log and discards the error log of this site. Check also that:

- no other `server` block or default site answers for this domain with logging on;
- the certificate tool did not add its own port 80 block that logs (add `access_log off;` there, or remove it);
- the hosting provider's own network logs are outside this configuration: name the provider in PRIVACY.md;
- the firewall does not log connections to port 443.

After a test request, `sudo tail /var/log/nginx/*.log` should show nothing for it.

## Limits

- There is no id, so anyone can send requests and inflate a count. The rate limit slows that; it does not prevent it.
- `<10` hides a small number on its own, but where the other answers to a question are shown, it can sometimes be worked out by subtraction.
- Backups: copy `/var/lib/mack-counts/counts.db`. If the server is down, those requests are simply lost.
