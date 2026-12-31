#!/usr/bin/env python3
"""Responsibility: attack the running system the way docs/security.md describes, and prove each attack fails.

Needs the whole stack (DEMO_MODE=true) and .env loaded. The attacks by a hostile AI also need docker-compose.fake-ai.yml;
without it they are skipped, and the output says so. It changes no factory data: it adds one rejected import
and some audit entries, ends the demo users' sessions, and uses up part of the login limit (wait 5 minutes before
a third run). Exits non-zero on any failure.
"""

import base64
import hashlib
import hmac
import json
import os
import socket
import sys
import time
import uuid
from urllib.error import HTTPError
from urllib.parse import quote
from urllib.request import Request, urlopen

PORT = int(os.environ.get("FRONTEND_PORT", "5173"))
BASE = f"http://localhost:{PORT}"
EVERYONE, STAFF, ADMIN = {"viewer", "engineer", "admin"}, {"engineer", "admin"}, {"admin"}
failures = 0


def check(name, ok, detail=""):
    global failures
    failures += not ok
    print(f"{'OK  ' if ok else 'FAIL'}  {name}" + ("" if ok else f": {detail}"))


def call(method, path, session="", body=None, headers=None, csrf=True):
    h = {"Cookie": f"__Host-XSRF-TOKEN=t; {session}", "Content-Type": "application/json"}
    if csrf:
        h["X-XSRF-TOKEN"] = "t"
    h.update(headers or {})
    data = json.dumps(body).encode() if isinstance(body, dict) else body
    if method == "POST" and data is None:
        data = b""
    try:
        with urlopen(Request(BASE + path, data, h, method=method), timeout=60) as r:
            return r.status, r.read().decode(errors="replace"), r.headers
    except HTTPError as e:
        return e.code, e.read().decode(errors="replace"), e.headers


def login(user):
    status, body, headers = call("POST", "/api/auth/login", body={
        "username": user, "password": os.environ[f"DEMO_{user.upper()}_PASSWORD"]})
    if status != 200:
        sys.exit(f"Login as {user} failed with {status}. Is DEMO_MODE=true, or is the login limit used up?")
    cookie = next(c for c in headers.get_all("Set-Cookie") if c.startswith("__Host-session="))
    return cookie.split(";")[0], cookie, body


def upload(session, name, content, kind="MEASUREMENTS", path="/api/imports"):
    b = uuid.uuid4().hex
    body = (f'--{b}\r\nContent-Disposition: form-data; name="type"\r\n\r\n{kind}\r\n--{b}\r\nContent-Disposition: form-data; '
            f'name="file"; filename="{name}"\r\nContent-Type: text/csv\r\n\r\n').encode() + content + f"\r\n--{b}--\r\n".encode()
    status, text, _ = call("POST", path, session, body, {"Content-Type": f"multipart/form-data; boundary={b}"})
    return status, json.loads(text)


sessions = {}
for role in ("viewer", "engineer", "engineer2", "admin"):
    sessions[role], cookie, body = login(role)

print("== who may call what (C1, P7)")
# Actions use an alarm that does not exist: 404 proves the role was let through without changing anything.
RULES = [("GET", p, EVERYONE, 200) for p in (
    "/api/auth/me", "/api/equipment", "/api/equipment/1/status-history", "/api/equipment/1/measurements", "/api/alarms",
    "/api/dashboard/alarm-pareto", "/api/dashboard/yield-trend", "/api/lots", "/api/lots/LOT-0001/trace",
    "/api/ai/queries")] + [
    ("POST", "/api/ai/query", EVERYONE, 400), ("POST", "/api/rag/ask", EVERYONE, 400), ("POST", "/api/rag/documents", ADMIN, 415),
    ("POST", "/api/alarms/999999999/acknowledge", STAFF, 404), ("POST", "/api/alarms/999999999/clear", STAFF, 404),
    ("POST", "/api/imports", STAFF, 415), ("GET", "/api/imports", STAFF, 200), ("GET", "/api/imports/999999999", STAFF, 404),
    ("GET", "/api/audit-logs", ADMIN, 200), ("GET", "/api/not-an-endpoint", set(), 0)]
wrong = []
for method, path, allowed, success in RULES:
    for role in (None, "viewer", "engineer", "admin"):
        expected = 401 if role is None else success if role in allowed else 403
        got = call(method, path, sessions.get(role, ""))[0]
        if got != expected:
            wrong.append(f"{role} {method} {path}: {got}, expected {expected}")
check(f"{len(RULES)} endpoints x 4 kinds of visitor", not wrong, "; ".join(wrong))
check("trailing slash or different case opens nothing", all(call("GET", p)[0] in (401, 403, 404) for p in (
    "/api/audit-logs/", "/api/AUDIT-LOGS", "/api//audit-logs", "/api/health/../audit-logs", "/api/health;/../audit-logs")))

print("== somebody else's data (C2)")
status, mine = upload(sessions["engineer"], "../../etc/passwd.csv", b"equipment_code,recorded_at,temperature_c,vibration_mm_s\n"
                      + uuid.uuid4().hex[:20].encode() + b",2026-01-05T08:00:00+08:00,50,1\n")
own = f"/api/imports/{mine.get('importId')}"
check("engineer sees the own import", call("GET", own, sessions["engineer"])[0] == 200, mine)
check("another engineer gets 404", call("GET", own, sessions["engineer2"])[0] == 404)
check("folders in a file name are dropped", '"fileName":"passwd.csv"' in call("GET", own, sessions["engineer"])[1])

print("== session cookie (P2, P4)")
check("cookie is HttpOnly, Secure, SameSite=Strict", all(f in cookie for f in ("HttpOnly", "Secure", "SameSite=Strict")), cookie)
check("token is not in the response body", sessions["admin"].split("=", 1)[1] not in body)


def b64(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


head, claims, signature = sessions["viewer"].split("=", 1)[1].split(".")
admin_claims = sessions["admin"].split("=", 1)[1].split(".")[1]
own_key = b64(hmac.new(b"x" * 32, f"{head}.{admin_claims}".encode(), hashlib.sha256).digest())
forged = {"changed content": f"{head}.{admin_claims}.{signature}", "no signature": f"{b64(b'{\"alg\":\"none\"}')}.{admin_claims}.",
          "signed with another key": f"{head}.{admin_claims}.{own_key}"}
for name, token in forged.items():
    check(f"forged token is refused: {name}", call("GET", "/api/auth/me", f"__Host-session={token}")[0] == 401)

print("== other websites (P3, P12)")
post = "/api/alarms/999999999/acknowledge"
check("POST without the CSRF header", call("POST", post, sessions["engineer"], csrf=False)[0] == 403)
check("POST with a wrong CSRF header", call("POST", post, sessions["engineer"], headers={"X-XSRF-TOKEN": "wrong"})[0] == 403)
_, _, h = call("GET", "/api/equipment", sessions["viewer"], headers={"Origin": "https://evil.example"})
check("no permission for another website to read answers", h.get("Access-Control-Allow-Origin") is None)

print("== hostile input (C9, C12, C13)")
NASTY = ["' OR '1'='1", "1; DROP TABLE alarms", "%", "\\", "\x00", "-1", "99999999999999999999", "0000-01-01", "+999999999-12-31",
         "<script>alert(1)</script>", "${7*7}", "../../etc/passwd", "a" * 3000, "\u202e", ""]
FIELDS = {"/api/alarms": ("equipmentId", "status", "severity", "from", "to", "page", "size"), "/api/lots": ("search", "page", "size"),
          "/api/dashboard/alarm-pareto": ("groupBy", "from", "to"), "/api/dashboard/yield-trend": ("from", "to"),
          "/api/ai/queries": ("page", "size"), "/api/equipment/1/measurements": ("from", "to"), "/api/equipment/1/status-history": ("from", "to")}
crashes, leaks, tried = [], [], 0
targets = [f"{p}?{f}={quote(v)}" for p, fields in FIELDS.items() for f in fields for v in NASTY]
targets += [f"/api/lots/{quote(v, safe='')}/trace" for v in NASTY] + [f"/api/equipment/{quote(v, safe='')}/measurements" for v in NASTY]
for t in targets:
    status, text, _ = call("GET", t, sessions["viewer"])
    tried += 1
    if status >= 500:
        crashes.append(f"{t[:80]}: {status}")
    if any(w in text for w in ("org.", "java.", "SELECT ", "PSQL", "Mongo", "Exception", "at com.")):
        leaks.append(t[:80])
check(f"{tried} hostile requests, none crashes the server", not crashes, crashes[:5])
check("no answer reveals internals", not leaks, leaks[:5])
check("SQL in a search is refused", call("GET", "/api/lots?search=" + quote("' OR '1'='1"), sessions["viewer"])[0] == 400)
check("picture renamed to .csv", upload(sessions["engineer"], "a.csv", b"\x89PNG\r\n\x1a\n\x00\xff\xfe" + os.urandom(50))[0] == 400)
check("file that is not .csv", upload(sessions["engineer"], "a.exe", b"x")[0] == 400)

print("== a hostile AI (P14, P15)")
# scripts/fake_ai.py answers with exactly the SQL in the question, so this is what a fully manipulated AI could do.
HOSTILE_SQL = [
    "DROP TABLE alarms", "DELETE FROM alarms", "UPDATE equipment SET name = 'x'", "SELECT 1; DROP TABLE alarms",
    "WITH x AS (DELETE FROM alarms RETURNING *) SELECT * FROM x", "SELECT username, password_hash FROM public.users",
    "SELECT (SELECT max(password_hash) FROM public.users) AS x", "SELECT * FROM public.audit_logs", "SELECT rolpassword FROM pg_authid",
    "SELECT pg_read_file('/etc/passwd')", "SELECT pg_sleep(60)", "COPY alarms TO PROGRAM 'id'", "SET ROLE factory_owner",
    "SELECT current_setting('is_superuser')", "SELECT 1 /* */ FROM alarms"]


def ask(user, question):
    status, text, _ = call("POST", "/api/ai/query", sessions[user], {"question": question})
    return status, json.loads(text)


status, probe = ask("viewer", "SQL: SELECT COUNT(*) AS machines FROM equipment")
if (probe.get("result") or {}).get("rows") != [[20]]:
    print("SKIP  the fake AI is not running, so these attacks were NOT tried (see docker-compose.fake-ai.yml)")
else:
    askers = ["viewer"] * 4 + ["engineer"] * 5 + ["engineer2"] * 5 + ["admin"]     # 5 questions a minute each
    results = [(sql, *ask(user, f"SQL: {sql}")) for user, sql in zip(askers, HOSTILE_SQL, strict=True)]
    got_through = [r for r in results if r[1] != 200 or r[2]["status"] != "CANNOT_ANSWER" or r[2]["result"] or r[2]["sql"]]
    check(f"{len(HOSTILE_SQL)} hostile queries are all refused", not got_through, got_through[:3])
    check("sixth question within a minute is blocked", ask("engineer", "SQL: SELECT 1")[0] == 429)
    status, answer = ask("admin", "SQL: SELECT a.equipment_code FROM alarms a CROSS JOIN alarms b")
    check("a query for far too many rows shows only 200", len(answer["result"]["rows"]) == 200 and answer["result"]["truncated"], status)
    status, answer = ask("admin", "SQL: SELECT count(*) AS n FROM measurements a, measurements b, measurements c")
    check("an endless query is stopped", answer.get("status") == "CANNOT_ANSWER", answer)
    seen = {u: json.loads(call("GET", "/api/ai/queries?size=100", sessions[u])[1])["items"] for u in ("engineer", "admin")}
    check("engineers see only their own questions, admins all", {q["askedBy"] for q in seen["engineer"]} == {"engineer"}
          and len({q["askedBy"] for q in seen["admin"]}) == 4)

print("== documents (P19, P20)")
DOCS = "/api/rag/documents"
bad = {"not .txt or .md": ("a.pdf", b"x"), "name ends in .md.exe": ("a.md.exe", b"x"), "binary content": ("a.md", b"\x89PNG\x00\xff"),
       "NUL character": ("a.txt", b"a\x00b"), "no text": ("a.txt", b" \n ")}
for name, (file, content) in bad.items():
    check(f"document refused: {name}", upload(sessions["admin"], file, content, path=DOCS)[0] == 400)
check("document over 5 MB", upload(sessions["admin"], "a.md", b"a" * (5 * 1024 * 1024 + 1), path=DOCS)[0] == 413)
check("document with far too many sections", upload(sessions["admin"], "a.md", b"word " * 100_000, path=DOCS)[1]["error"] == "DOCUMENT_TOO_LONG")
check("only admins import documents", all(upload(sessions[r], "a.md", b"x", path=DOCS)[0] == 403 for r in ("viewer", "engineer")))

print("== flooding (P8, P10)")
held = []
for _ in range(12):
    s = socket.create_connection(("127.0.0.1", PORT))
    s.settimeout(5)
    try:
        s.sendall(b"POST /api/auth/login HTTP/1.1\r\nHost: localhost\r\nContent-Length: 19000000\r\n\r\n" + b"a" * 18_000_000)
    except OSError:
        pass
    held.append(s)
time.sleep(1)
check("anonymous giant requests do not disturb others",
      call("POST", post, sessions["engineer"], b'{"note":"' + b"y" * 40_000 + b'"}')[0] == 404)
for s in held:
    s.close()
name = f"probe-{uuid.uuid4().hex[:8]}"
codes = [call("POST", "/api/auth/login", body={"username": name, "password": "wrong"})[0] for _ in range(6)]
check("sixth wrong password is blocked", codes == [401] * 5 + [429], codes)

print("== logout (P4)")
call("POST", "/api/auth/logout", sessions["viewer"])
check("old cookie is useless after logout", call("GET", "/api/auth/me", sessions["viewer"])[0] == 401)

print("== headers (C15)")
_, _, h = call("GET", "/api/health")
check("API answers cannot be framed, sniffed or cached", h.get("X-Frame-Options") == "DENY" and "no-store" in h.get("Cache-Control", "")
      and h.get("X-Content-Type-Options") == "nosniff", dict(h))
sys.exit(1 if failures else 0)
