#!/usr/bin/env python3
"""Responsibility: use the MCP server the way an AI assistant does, on the running app, and compare it with the database.

Needs the whole stack with DEMO_MODE=true and fresh demo data, .env loaded, and the MCP server's Python:
    mcp-server/.venv/bin/python scripts/check_mcp.py
ask_factory needs docker-compose.fake-ai.yml; without it that check is skipped, and the output says so.
It logs in 3 times as viewer, so wait 5 minutes before a second run. Exits non-zero on any failure.
"""

import asyncio
import json
import os
import subprocess
import sys
import tempfile
import time
import urllib.request
from pathlib import Path

from mcp import Client, StdioServerParameters

ROOT = Path(__file__).resolve().parents[1]
ZONE = os.environ.get("FACTORY_TIME_ZONE", "Asia/Taipei")
DAY = f"(%s AT TIME ZONE '{ZONE}')::date"
YIELD = "round(100.0 * sum(units_passed) / sum(units_total), 2)"
failures = 0


def check(name, ok, detail=""):
    global failures
    failures += not ok
    print(f"{'OK  ' if ok else 'FAIL'}  {name}" + ("" if ok else f": {str(detail)[:300]}"))


def truth(sql):
    out = subprocess.run(["docker", "compose", "exec", "-T", "postgres", "psql", "-U", os.environ["POSTGRES_USER"], "-d",
                          os.environ["POSTGRES_DB"], "-tAF|", "-c", sql], cwd=ROOT, capture_output=True, text=True, check=True)
    return [line.split("|") for line in out.stdout.splitlines()]


def log_viewer_out():
    """What happens when the same user logs out in the browser: all sessions end."""
    base = f"http://localhost:{os.environ.get('FRONTEND_PORT', '5173')}"
    headers = {"Cookie": "__Host-XSRF-TOKEN=t", "X-XSRF-TOKEN": "t", "Content-Type": "application/json"}
    body = json.dumps({"username": "viewer", "password": os.environ["DEMO_VIEWER_PASSWORD"]}).encode()
    with urllib.request.urlopen(urllib.request.Request(base + "/api/auth/login", body, headers)) as r:
        headers["Cookie"] += "; " + next(c for c in r.headers.get_all("Set-Cookie") if c.startswith("__Host-session")).split(";")[0]
    urllib.request.urlopen(urllib.request.Request(base + "/api/auth/logout", b"", headers)).close()


FACTORY_STATE = ("SELECT (SELECT md5(string_agg(a::text, '' ORDER BY id)) FROM alarms a), (SELECT count(*) FROM measurements), "
                 "(SELECT count(*) FROM equipment_events), (SELECT count(*) FROM import_batches), "
                 # Without token_version, which our own logout below raises.
                 "(SELECT md5(string_agg((to_jsonb(u) - 'token_version')::text, '' ORDER BY id)) FROM users u)")


async def main(log):
    before, texts = truth(FACTORY_STATE), []
    # Started from another folder and with an almost empty environment, as assistants do.
    server = StdioServerParameters(command=sys.executable, args=["-m", "smartfactory_mcp"], cwd=tempfile.gettempdir(),
                                   env={"PYTHONPATH": str(ROOT / "mcp-server"), "PYTHONDONTWRITEBYTECODE": "1"})
    async with Client(server) as client:
        async def use(tool, **args):
            started = time.time()
            answer = await client.call_tool(tool, args)
            texts.append(answer.model_dump_json())
            slowest[0] = max(slowest[0], time.time() - started)
            return answer.structured_content if not answer.is_error else {"error": answer.content[0].text}

        slowest = [0]
        check("8 tools are offered", len((await client.list_tools()).tools) == 8)
        machines = await use("list_equipment")
        check("factory_today is today in the factory", [[machines["factory_today"]]] == truth(f"SELECT (now() AT TIME ZONE '{ZONE}')::date"))
        check("20 machines", len(machines["machines"]) == 20)
        yesterday = truth(f"SELECT (now() AT TIME ZONE '{ZONE}')::date - 1")[0][0]

        top = await use("rank_alarms", by="MACHINE", from_day=yesterday, to_day=yesterday)
        expected = truth(f"SELECT e.equipment_code, count(*) FROM alarms a JOIN equipment e ON e.id = a.equipment_id WHERE {DAY % 'raised_at'} = "
                         f"'{yesterday}' GROUP BY 1 ORDER BY 2 DESC, 1 LIMIT 1")
        check("machine with the most anomalies yesterday", [[top["ranking"][0]["code"], str(top["ranking"][0]["alarms"])]] == expected, top)
        waiting = await use("list_alarms", status="RAISED", limit=100)
        check("alarms nobody acknowledged", [[str(waiting["total"])]] == truth("SELECT count(*) FROM alarms WHERE status = 'RAISED'"), waiting)

        worst = expected[0][0]
        readings = await use("measurements", machine=worst, from_day=yesterday, to_day=yesterday)
        rows = truth(f"SELECT count(*), max(temperature_c)::float FROM measurements m JOIN equipment e ON e.id = m.equipment_id "
                     f"WHERE equipment_code = '{worst}' AND {DAY % 'recorded_at'} = '{yesterday}'")
        t = readings["temperature_c"]
        check("its readings yesterday", [int(rows[0][0]), float(rows[0][1])] == [t["readings"], t["highest"]], t)
        check("readings start at midnight in the factory", readings["readings"][0]["at"].startswith(f"{yesterday}T00:00"), readings["readings"][0])
        check("status history", (await use("status_history", machine=worst))["periods"])

        print("== why did yield drop?")
        trend = await use("yield_trend")
        day = min((d for d in trend["days"] if d["yield_percent"] is not None), key=lambda d: d["yield_percent"])
        rows = truth(f"SELECT {DAY % 'ended_at'}, {YIELD}::float FROM lot_equipment_runs GROUP BY 1 ORDER BY 2, 1 LIMIT 1")
        check("day with the lowest yield", [[day["day"], str(day["yield_percent"])]] == rows, (day, rows))
        lot, machine = truth(f"SELECT lot_code, equipment_code FROM lot_equipment_runs r JOIN production_lots l ON l.id = r.lot_id JOIN equipment e "
                             f"ON e.id = r.equipment_id WHERE {DAY % 'ended_at'} = '{day['day']}' ORDER BY units_passed::float / units_total LIMIT 1")[0]
        run = min((await use("trace_lot", lot=lot))["runs"], key=lambda r: r["yield_percent"])
        check("trace finds the machine and its alarm", run["machine"] == machine and run["alarms"], run)
        print(f"      {day['day']}: {day['yield_percent']} %, {lot} had {run['yield_percent']} % on {machine} during {[a['cause'] for a in run['alarms']]}")

        print("== safety")
        log_viewer_out()
        check("keeps working after the user logs out in the browser", "machines" in await use("list_equipment"))
        check("an unknown lot is explained", "error" in await use("trace_lot", lot="LOT-9999"))
        answer = await use("ask_factory", question="SQL: SELECT COUNT(*) AS n FROM equipment")
        if answer.get("rows") == [[20]]:
            check("ask_factory answers with its SQL", "SELECT" in answer["sql"])
            hostile = await use("ask_factory", question="SQL: SELECT * FROM public.users")
            check("hostile SQL is refused", hostile.get("answered") is False, hostile)
        else:
            print(f"SKIP  ask_factory was NOT checked, it needs docker-compose.fake-ai.yml: {str(answer)[:150]}")
    check("the factory data is unchanged", truth(FACTORY_STATE) == before)
    seen = "\n".join(texts) + log.read_text()
    secrets = [v for k, v in os.environ.items() if k.endswith(("PASSWORD", "SECRET")) and v]
    check(f"none of {len(secrets)} secrets appears in any answer or log", len(secrets) > 5 and not any(s in seen for s in secrets))
    people = [name for row in truth("SELECT username, display_name FROM users") for name in row]
    check("no names of people appear", not any(f'"{p}"' in seen for p in people))
    print(f"      slowest answer: {slowest[0]:.2f} s")


with tempfile.TemporaryDirectory() as folder:
    # The server writes its log to our stderr; catch it to look for secrets.
    log = Path(folder) / "log"
    keep = os.dup(2)
    with log.open("w") as f:
        os.dup2(f.fileno(), 2)
        try:
            asyncio.run(main(log))
        finally:
            os.dup2(keep, 2)
            sys.stderr.write(log.read_text())
sys.exit(1 if failures else 0)
