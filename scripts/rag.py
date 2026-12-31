#!/usr/bin/env python3
"""Responsibility: use the questions about documents from a terminal, and check them with the sample manual.

Needs the running app and .env loaded (set -a; . ./.env; set +a).

    scripts/rag.py import FILE...       stores .md or .txt files, as admin
    scripts/rag.py ask "QUESTION"       asks as viewer
    scripts/rag.py check                imports the sample manual if needed and asks 8 questions with known answers;
                                        waits so that it stays within 5 questions a minute
"""

import json
import os
import sys
import time
import uuid
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

BASE = os.environ.get("BACKEND_URL", f"http://localhost:{os.environ.get('FRONTEND_PORT', '5173')}")
MANUAL = Path(__file__).parent.parent / "data/sample/manuals/cvd-chamber-maintenance.md"
NOT_THERE = "文件中沒有相關資訊"
# Question, words the answer must contain (None: the manual does not say).
QUESTIONS = [
    ("How often must the vacuum pump oil be changed?", ["90"]),
    ("What is the correct torque for the pump mounting bolts?", ["25"]),
    ("真空泵震動過高時，應該先檢查什麼？", ["25"]),
    ("Which part number does the chamber door seal have?", ["DS-415"]),
    ("更換軸承後，震動必須低於多少？", ["2.0"]),
    ("What is the purchase price of the vacuum pump?", None),
    ("蝕刻機 ETCH-01 的保養週期是多久？", None),
    ("What is the capital of France?", None),
]


class Session:
    def __init__(self, user):
        self.cookies = "__Host-XSRF-TOKEN=t"
        with self.send("/api/auth/login", {"username": user, "password": os.environ[f"DEMO_{user.upper()}_PASSWORD"]}) as r:
            session = next(c for c in r.headers.get_all("Set-Cookie") if c.startswith("__Host-session="))
        self.cookies += "; " + session.split(";")[0]

    def send(self, path, body, content_type="application/json"):
        data = body if isinstance(body, bytes) else json.dumps(body).encode()
        return urlopen(Request(BASE + path, data, {"Cookie": self.cookies, "X-XSRF-TOKEN": "t",
                                                   "Content-Type": content_type}), timeout=80)

    def post(self, *args):
        try:
            with self.send(*args) as r:
                return r.status, json.load(r)
        except HTTPError as e:
            return e.code, json.loads(e.read())

    def import_file(self, path):
        b = uuid.uuid4().hex
        body = (f'--{b}\r\nContent-Disposition: form-data; name="file"; filename="{path.name}"\r\n'
                "Content-Type: text/plain\r\n\r\n").encode() + path.read_bytes() + f"\r\n--{b}--\r\n".encode()
        return self.post("/api/rag/documents", body, f"multipart/form-data; boundary={b}")

    def ask(self, question):
        return self.post("/api/rag/ask", {"question": question})


def show(status, body):
    if status >= 400:
        print(f"{body['error']}: {body['message']}")
    elif "answer" in body:
        print(body["answer"])
        for c in body["citations"]:
            print(f"  - {c['document']}, section {c['chunk']}")
    else:
        print(f"Stored {body['fileName']} in {body['chunkCount']} sections")
    return status < 400


def check():
    status, body = Session("admin").import_file(MANUAL)
    if status != 201 and body["error"] != "FILE_ALREADY_IMPORTED":
        sys.exit(f"Import failed: {body}")
    viewer, failures = Session("viewer"), 0
    for number, (question, words) in enumerate(QUESTIONS):
        if number == 5:
            time.sleep(61)
        started = time.time()
        status, body = viewer.ask(question)
        if status != 200:
            ok = False
        elif words is None:
            ok = not body["answered"] and body["answer"] == NOT_THERE and not body["citations"]
        else:
            ok = body["answered"] and all(w in body["answer"] for w in words) and bool(body["citations"])
        failures += not ok
        print(f"{'OK  ' if ok else 'FAIL'}  {question} ({time.time() - started:.1f} s)")
        show(status, body)
    return not failures


if __name__ == "__main__":
    command, args = (sys.argv + [""])[1], sys.argv[2:]
    if command == "check" and not args:
        done = check()
    elif command == "ask" and len(args) == 1:
        done = show(*Session("viewer").ask(args[0]))
    elif command == "import" and args:
        admin = Session("admin")
        done = all([show(*admin.import_file(Path(name))) for name in args])
    else:
        sys.exit(__doc__)
    sys.exit(0 if done else 1)
