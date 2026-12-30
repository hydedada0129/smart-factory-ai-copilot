"""Responsibility: the tools an AI assistant can use. All of them only read.

Every result is put together field by field. Notes and people's names are left out on purpose: notes are free text and
could contain instructions meant to mislead the assistant, and it needs neither to explain a problem.
"""

from datetime import date, datetime, timedelta
from typing import Annotated, Any, Literal
from urllib.parse import quote
from zoneinfo import ZoneInfo

from mcp.server import MCPServer
from mcp.server.mcpserver.exceptions import ToolError
from mcp.types import ToolAnnotations
from pydantic import Field

from .backend import Backend, BackendError

INSTRUCTIONS = """Simulated data of one semiconductor factory: 20 machines with hourly readings, alarms, and production lots.
Days are factory days and times carry the factory's offset. Every result names factory_today; "yesterday" is the day before.
To explain a drop in yield: yield_trend finds the day, ask_factory finds the lots with the lowest yield on that day,
trace_lot shows the machines and the alarms during each run, and measurements shows the readings behind an alarm.
Alarms at the same time as low yield are a hint, not a proof. Prefer the specific tools; ask_factory is limited to
5 questions a minute and 50 a day, and another AI writes its query, so check the SQL it returns.
Nothing can be changed with these tools: alarms are acknowledged and cleared by people in the app."""

READ = ToolAnnotations(read_only_hint=True, open_world_hint=False)
MAX_DAYS, MAX_MEASUREMENT_DAYS = 92, 7

Machine = Annotated[str, Field(description="Machine code from list_equipment, e.g. CVD-02", max_length=32)]
FromDay = Annotated[date | None, Field(description="First factory day, YYYY-MM-DD")]
ToDay = Annotated[date | None, Field(description="Last factory day, included; default today")]


def create(backend: Backend) -> MCPServer:
    mcp = MCPServer("smart-factory", title="Smart Factory", instructions=INSTRUCTIONS, log_level="WARNING")

    def get(path: str, **params) -> Any:
        try:
            return backend.get(path, **params)
        except BackendError as e:
            raise ToolError(str(e)) from None

    def zone() -> ZoneInfo:
        try:
            return ZoneInfo(backend.time_zone())
        except BackendError as e:
            raise ToolError(str(e)) from None

    def today() -> date:
        return datetime.now(zone()).date()

    def local(utc: str | None) -> str | None:
        return utc and datetime.fromisoformat(utc).astimezone(zone()).isoformat(timespec="minutes")

    def period(first: date | None, last: date | None, default_days: int, max_days: int = MAX_DAYS) -> dict[str, date]:
        last = last or max(first or today(), today())
        first = first or last - timedelta(days=default_days - 1)
        if first > last:
            raise ToolError("from_day must not be after to_day")
        if (last - first).days >= max_days:
            raise ToolError(f"At most {max_days} days per call; ask for a shorter period")
        return {"from": first, "to": last}

    def result(**values) -> dict[str, Any]:
        return {"factory_today": today().isoformat(), **values}

    def machine_id(code: str) -> int:
        for machine in get("/api/equipment"):
            if machine["code"].lower() == code.strip().lower():
                return machine["id"]
        raise ToolError(f"There is no machine '{code}'; list_equipment shows all codes")

    def alarm(a: dict) -> dict[str, Any]:
        return {"cause": a["code"], "cause_name": a["name"], "severity": a["severity"], "raised_at": local(a["raisedAt"]),
                "condition_ended_at": local(a["conditionEndedAt"])}

    @mcp.tool(title="List machines", annotations=READ)
    def list_equipment() -> dict[str, Any]:
        """All machines with type, location, alarm limits and what each one is doing right now."""
        return result(machines=[{
            "code": m["code"], "name": m["name"], "type": m["type"], "location": m["location"],
            "temperature_limit_c": m["temperatureMax"], "vibration_limit_mm_s": m["vibrationMax"],
            "status": m["status"], "status_since": local(m["statusSince"])} for m in get("/api/equipment")])

    @mcp.tool(title="Machine status over time", annotations=READ)
    def status_history(machine: Machine, from_day: FromDay = None, to_day: ToDay = None) -> dict[str, Any]:
        """When one machine was RUNNING, IDLE, DOWN or in MAINTENANCE. Default: the last 7 days."""
        days = period(from_day, to_day, 7)
        history = get(f"/api/equipment/{machine_id(machine)}/status-history", **days)
        return result(machine=machine, **days_text(days), periods=[{
            "status": p["status"], "started_at": local(p["startedAt"]), "ended_at": local(p["endedAt"])} for p in history["periods"]])

    @mcp.tool(title="Machine readings", annotations=READ)
    def measurements(machine: Machine, from_day: FromDay = None, to_day: ToDay = None) -> dict[str, Any]:
        """Hourly temperature and vibration of one machine with its limits and a summary. At most 7 days per call; default: 2 days."""
        days = period(from_day, to_day, 2, MAX_MEASUREMENT_DAYS)
        trend = get(f"/api/equipment/{machine_id(machine)}/measurements", **days)
        points = trend["points"]
        return result(
            machine=machine, **days_text(days),
            temperature_c=summary([p["temperatureC"] for p in points], trend["temperatureMax"]),
            vibration_mm_s=summary([p["vibrationMmS"] for p in points], trend["vibrationMax"]),
            readings=[{"at": local(p["at"]), "temperature_c": p["temperatureC"], "vibration_mm_s": p["vibrationMmS"]} for p in points])

    @mcp.tool(title="List alarms", annotations=READ)
    def list_alarms(
        machine: Annotated[str | None, Field(description="Only this machine code", max_length=32)] = None,
        status: Annotated[Literal["RAISED", "ACKNOWLEDGED", "CLEARED"] | None,
                          Field(description="RAISED = nobody has reacted yet")] = None,
        severity: Literal["WARNING", "CRITICAL"] | None = None,
        from_day: FromDay = None, to_day: ToDay = None,
        limit: Annotated[int, Field(ge=1, le=100)] = 30,
    ) -> dict[str, Any]:
        """Alarms, newest first. Without days it searches all time. condition_ended_at is null while the problem lasts."""
        days = period(from_day, to_day, 30) if from_day or to_day else {}
        page = get("/api/alarms", equipmentId=machine_id(machine) if machine else None, status=status, severity=severity,
                   size=limit, **days)
        return result(**days_text(days), total=page["total"], shown=len(page["items"]), alarms=[
            {"machine": a["equipmentCode"], **alarm(a), "status": a["status"], "acknowledged_at": local(a["acknowledgedAt"]),
             "cleared_at": local(a["clearedAt"])} for a in page["items"]])

    @mcp.tool(title="Rank alarms", annotations=READ)
    def rank_alarms(by: Annotated[Literal["MACHINE", "CAUSE"], Field(description="What to count alarms per")],
                    from_day: FromDay = None, to_day: ToDay = None) -> dict[str, Any]:
        """Which machines or which causes had the most alarms (anomalies), most first. Default: the last 30 days."""
        days = period(from_day, to_day, 30)
        ranking = get("/api/dashboard/alarm-pareto", groupBy="EQUIPMENT" if by == "MACHINE" else "CODE", **days)
        return result(**days_text(days), total=ranking["total"], ranking=[{
            "code": i["key"], "name": i["label"], "alarms": i["count"], "cumulative_percent": i["cumulativePercent"]} for i in ranking["items"]])

    @mcp.tool(title="Yield per day", annotations=READ)
    def yield_trend(from_day: FromDay = None, to_day: ToDay = None) -> dict[str, Any]:
        """Yield (units passed / units total) per day and overall. Null means nothing was produced. Default: the last 30 days."""
        days = period(from_day, to_day, 30)
        trend = get("/api/dashboard/yield-trend", **days)
        return result(**days_text(days), overall_yield_percent=trend["yieldPercent"], units_total=trend["unitsTotal"], days=[{
            "day": p["date"], "yield_percent": p["yieldPercent"], "units_passed": p["unitsPassed"], "units_total": p["unitsTotal"],
            "runs": p["runs"]} for p in trend["points"]])

    @mcp.tool(title="Trace a lot", annotations=READ)
    def trace_lot(lot: Annotated[str, Field(description="Lot code, e.g. LOT-0061", min_length=1, max_length=32)]) -> dict[str, Any]:
        """Every machine a production lot ran on, in order, with yield and the alarms that were active during each run."""
        trace = get(f"/api/lots/{quote(lot.strip(), safe='')}/trace")
        return result(
            lot=trace["lot"]["code"], product=trace["lot"]["productCode"], quantity=trace["lot"]["quantity"],
            yield_percent=trace["lot"]["yieldPercent"], runs=[{
                "step": r["stepNo"], "machine": r["equipmentCode"], "started_at": local(r["startedAt"]), "ended_at": local(r["endedAt"]),
                "units_passed": r["unitsPassed"], "units_total": r["unitsTotal"], "yield_percent": r["yieldPercent"],
                "alarms": [alarm(a) for a in r["alarms"]]} for r in trace["runs"]])

    # Its answer comes from another AI service, hence "open world".
    @mcp.tool(title="Ask the factory data", annotations=ToolAnnotations(read_only_hint=True, open_world_hint=True))
    def ask_factory(question: Annotated[str, Field(min_length=1, max_length=300, description="One question in plain language, on one line")]
                    ) -> dict[str, Any]:
        """For questions no other tool answers: another AI writes one database query. Returns the rows and the SQL, or why not."""
        try:
            answer = backend.ask(question)
        except BackendError as e:
            raise ToolError(str(e)) from None
        if answer["status"] != "ANSWERED":
            return result(answered=False, reason=answer["message"])
        table = answer["result"]
        return result(answered=True, title=answer["title"], sql=answer["sql"], columns=table["columns"], rows=table["rows"],
                      more_rows_exist=table["truncated"])

    return mcp


def days_text(days: dict[str, date]) -> dict[str, str]:
    return {"from_day": days["from"].isoformat(), "to_day": days["to"].isoformat()} if days else {}


def summary(values: list[float], limit: float) -> dict[str, Any]:
    if not values:
        return {"limit": limit, "readings": 0}
    return {"limit": limit, "readings": len(values), "over_limit": sum(v > limit for v in values), "lowest": min(values),
            "average": round(sum(values) / len(values), 2), "highest": max(values)}
