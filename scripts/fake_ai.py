#!/usr/bin/env python3
"""Responsibility: a stand-in for the AI provider that does what the question says, for tests without a key.

It lets check_security.py act as a fully manipulated AI, and gives browser checks answers that never change.
Started by docker-compose.fake-ai.yml. Never use it for anything but tests.

    SQL: SELECT ...                           proposes this query
    BAR equipment_code alarms: SELECT ...     the same with a chart (LINE works too): label and value column
    anything else                             declines

For questions about documents: "CITE 1,2: text" answers with that text and sources, anything else declines.
Its vectors only count words, so texts that share words are close.
"""

import json
import re
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# The backend and the page must treat text from the AI as text.
TITLE = "<img src=x onerror=alert(1)> Fake answer"


def vector(text):
    counts = [0.001] * 768
    for word in re.findall(r"\w+", text.lower()):
        counts[zlib.crc32(word.encode()) % 768] += 1
    return counts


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
        if self.path.endswith("/embeddings"):
            return self.reply({"data": [{"embedding": vector(text)} for text in request["input"]]})
        if request["response_format"]["json_schema"]["name"] == "document_answer":
            question = json.loads(request["messages"][-1]["content"])["question"]
            order = re.fullmatch(r"CITE ([\d,]+): (.+)", question)
            return self.answer({"answered": bool(order), "answer": order[2] if order else "",
                                "sources": [int(n) for n in order[1].split(",")] if order else []})
        question = next(m["content"] for m in request["messages"] if m["role"] == "user").removeprefix("Question: ")
        order = re.fullmatch(r"(SQL|BAR|LINE)(?: (\w+) (\w+))?: (.+)", question)
        if order:
            kind, label, value, sql = order.groups()
            proposal = {"can_answer": True, "sql": sql, "title": TITLE, "chart": "NONE" if kind == "SQL" else kind,
                        "chart_label": label, "chart_value": value, "reason": None}
        else:
            proposal = {"can_answer": False, "reason": "<b>The fake AI</b> only repeats SQL"}
        self.answer(proposal)

    def answer(self, content):
        self.reply({"choices": [{"finish_reason": "stop", "message": {"content": json.dumps(content)}}]})

    def reply(self, answer):
        body = json.dumps(answer).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8000), FakeAi).serve_forever()
