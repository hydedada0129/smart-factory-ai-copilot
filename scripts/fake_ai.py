#!/usr/bin/env python3
"""Responsibility: a stand-in for the AI provider that does what the question says, for tests without a key.

It lets check_security.py act as a fully manipulated AI, and gives browser checks answers that never change.
Started by docker-compose.fake-ai.yml. Never use it for anything but tests.

    SQL: SELECT ...                           proposes this query
    BAR equipment_code alarms: SELECT ...     the same with a chart (LINE works too): label and value column
    anything else                             declines
"""

import json
import re
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# The backend and the page must treat text from the AI as text.
TITLE = "<img src=x onerror=alert(1)> Fake answer"


class FakeAi(BaseHTTPRequestHandler):
    def read_body(self):
        """The backend sends its request in chunks, which http.server does not put together itself."""
        if self.headers.get("Transfer-Encoding") != "chunked":
            return self.rfile.read(int(self.headers["Content-Length"]))
        body = b""
        while size := int(self.rfile.readline().split(b";")[0], 16):
            body += self.rfile.read(size)
            self.rfile.readline()
        self.rfile.readline()
        return body

    def do_POST(self):
        request = json.loads(self.read_body())
        question = next(m["content"] for m in request["messages"] if m["role"] == "user").removeprefix("Question: ")
        order = re.fullmatch(r"(SQL|BAR|LINE)(?: (\w+) (\w+))?: (.+)", question)
        if order:
            kind, label, value, sql = order.groups()
            proposal = {"can_answer": True, "sql": sql, "title": TITLE, "chart": "NONE" if kind == "SQL" else kind,
                        "chart_label": label, "chart_value": value, "reason": None}
        else:
            proposal = {"can_answer": False, "reason": "<b>The fake AI</b> only repeats SQL"}
        body = json.dumps({"choices": [{"finish_reason": "stop", "message": {"content": json.dumps(proposal)}}]}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8000), FakeAi).serve_forever()
