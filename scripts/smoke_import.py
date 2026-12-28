#!/usr/bin/env python3
"""Responsibility: prove the whole import path on running services: login, CSRF, upload, cleaning, storage.

Needs PostgreSQL, MongoDB, the data-service and the backend (DEMO_MODE=true), with .env loaded.
It stores a little demo data; reload the databases afterwards if you want them untouched (see README.md).
"""

import json
import os
import sys
import threading
import time
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

BASE = os.environ.get("BACKEND_URL", "http://localhost:8080")
SAMPLES = Path(__file__).parent.parent / "data" / "sample"
failures = 0


def check(name, expected, actual):
    global failures
    ok = expected == actual
    failures += not ok
    print(f"{'OK  ' if ok else 'FAIL'}  {name}" + ("" if ok else f": expected {expected}, got {actual}"))


def call(method, path, cookie="", body=None, content_type="application/json"):
    headers = {"Cookie": f"__Host-XSRF-TOKEN=t; {cookie}", "X-XSRF-TOKEN": "t", "Content-Type": content_type}
    try:
        with urlopen(Request(BASE + path, body, headers, method=method), timeout=180) as r:
            return r.status, json.loads(r.read() or b"null"), r.headers
    except HTTPError as e:
        return e.code, json.loads(e.read() or b"null"), e.headers


def login(user):
    password = os.environ[f"DEMO_{user.upper()}_PASSWORD"]
    status, _, headers = call("POST", "/api/auth/login", body=json.dumps({"username": user, "password": password}).encode())
    if status != 200:
        sys.exit(f"login as {user} failed with {status}; is DEMO_MODE=true?")
    return next(c for c in headers.get_all("Set-Cookie") if c.startswith("__Host-session=")).split(";")[0]


def upload(cookie, kind, content, name="smoke.csv"):
    b = uuid.uuid4().hex
    body = (f'--{b}\r\nContent-Disposition: form-data; name="type"\r\n\r\n{kind}\r\n--{b}\r\n'
            f'Content-Disposition: form-data; name="file"; filename="{name}"\r\nContent-Type: text/csv\r\n\r\n').encode()
    status, answer, _ = call("POST", "/api/imports", cookie, body + content + f"\r\n--{b}--\r\n".encode(),
                             f"multipart/form-data; boundary={b}")
    return status, answer


def counts(answer):
    b = answer.get("batch", {})
    return tuple(b.get(k) for k in ("acceptedRows", "duplicateRows", "rejectedRows"))


def reasons(answer):
    return {r["reason"]: r["count"] for r in answer.get("rejectionSummary", [])}


engineer, engineer2 = login("engineer"), login("engineer2")

expected = {
    "EQUIPMENT_EVENTS": ("equipment_events.csv", (4, 1, 5), {
        "EVENT_ID_CONFLICT": 1, "INVALID_STATUS": 1, "MISSING_TIME_ZONE": 1, "NO_ACTIVE_ALARM": 1, "UNKNOWN_EQUIPMENT": 1}),
    "MEASUREMENTS": ("measurements.csv", (3, 1, 4), {
        "INVALID_NUMBER": 1, "MEASUREMENT_CONFLICT": 1, "OUT_OF_RANGE": 1, "TIMESTAMP_IN_FUTURE": 1}),
    "LOT_RUNS": ("lot_runs.csv", (2, 0, 2), {"ENDED_BEFORE_STARTED": 1, "UNITS_PASSED_EXCEED_TOTAL": 1}),
}
for kind, (name, rows, why) in expected.items():
    content = (SAMPLES / name).read_bytes()
    status, answer = upload(engineer, kind, content, name)
    if status == 409:
        sys.exit("The sample files were already imported; reload the databases first (see README.md)")
    check(f"{name}: created", 201, status)
    check(f"{name}: accepted, duplicate and rejected rows", rows, counts(answer))
    check(f"{name}: reasons", why, reasons(answer))
    check(f"{name}: timeline", ["RECEIVED", "CHECKED", "COMPLETED_WITH_REJECTIONS"], [e["stage"] for e in answer["timeline"]])
    check(f"{name}: a second upload", (409, "FILE_ALREADY_IMPORTED"),
          (lambda r: (r[0], r[1]["error"]))(upload(engineer2, kind, content, name)))
    check(f"{name}: hidden from another engineer", 404, call("GET", f"/api/imports/{answer['batch']['id']}", engineer2)[0])

header = "equipment_code,recorded_at,temperature_c,vibration_mm_s\n"
start = datetime(2021, 1, 1, tzinfo=timezone.utc) + timedelta(seconds=int(time.time()) % 30_000_000)


def readings(n, offset):
    return (header + "".join(f"ETCH-{i % 4 + 1:02d},{(start + timedelta(days=offset, seconds=i)).isoformat()},{20 + i % 50},1.5\n"
                             for i in range(n))).encode()


content = readings(4000, 0)
results = []
threads = [threading.Thread(target=lambda c=c: results.append(upload(c, "MEASUREMENTS", content))) for c in (engineer, engineer2)]
[t.start() for t in threads]
[t.join() for t in threads]
check("same file from two users at once: one import, one refusal", [201, 409], sorted(r[0] for r in results))

began = time.monotonic()
status, answer = upload(engineer, "MEASUREMENTS", readings(20_000, 1))
took = time.monotonic() - began
check("largest allowed file", (201, (20_000, 0, 0)), (status, counts(answer)))
check(f"  finished within 30 s ({took:.1f} s)", True, took < 30)
began = time.monotonic()
bad = header + "NOPE,yesterday,hot,shaky\n" * 20_000
status, answer = upload(engineer, "MEASUREMENTS", bad.encode() + uuid.uuid4().hex.encode())
took = time.monotonic() - began
check("one row too many", (400, "TOO_MANY_ROWS"), (status, answer["error"]))
status, answer = upload(engineer, "MEASUREMENTS", (header + "NOPE,yesterday,hot,shaky\n" * 19_999).encode() + uuid.uuid4().hex.encode())
check("only bad rows", (400, "NO_VALID_ROWS"), (status, answer["error"]))
check("  its rows are kept for review", 20_000, call("GET", f"/api/imports/{answer['importId']}", engineer)[1]["batch"]["rejectedRows"])
status, answer = upload(engineer, "MEASUREMENTS", b"x" * (5 * 1024 * 1024 + 1))
check("over 5 MB", (413, "FILE_TOO_LARGE"), (status, answer["error"]))
status, answer = upload(engineer, "MEASUREMENTS", b"PK\x03\x04\0\0" + uuid.uuid4().bytes.hex().encode())
check("a zip renamed to .csv", (400, "INVALID_CSV"), (status, answer["error"]))
status, answer = upload(engineer, "LOT_RUNS", readings(1, 9))
check("wrong type for the file", (400, "MISSING_COLUMNS"), (status, answer["error"]))
sys.exit(1 if failures else 0)
