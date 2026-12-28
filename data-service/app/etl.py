"""Responsibility: check and normalise one CSV file of factory data (pandas). No I/O, no database.

Two kinds of problems, handled differently:

* A structural error makes the whole file untrustworthy (not CSV, missing columns, too many rows).
  It raises StructuralError and nothing is imported.
* A row error affects one row. That row is rejected with a reason; the others continue.

Only what the file itself can show is checked here. Anything that needs the database (unknown machines,
duplicates, conflicts, the alarm lifecycle) is decided by the backend. See docs/data-rules.md.
"""

from __future__ import annotations

import csv
import io
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone

import pandas as pd

MAX_ROWS = 20_000
MAX_SHOWN = 60                      # longest cell quoted in a message
MAX_RAW = 500                       # longest cell kept with a rejected row
MAX_CLOCK_AHEAD = timedelta(minutes=5)
EARLIEST = datetime(2000, 1, 1, tzinfo=timezone.utc)

COLUMNS = {
    "EQUIPMENT_EVENTS": ("event_id", "equipment_code", "event_type", "occurred_at", "status", "alarm_code"),
    "MEASUREMENTS": ("equipment_code", "recorded_at", "temperature_c", "vibration_mm_s"),
    "LOT_RUNS": ("lot_code", "product_code", "quantity", "step_no", "equipment_code", "started_at", "ended_at",
                 "units_total", "units_passed"),
}
EVENT_TYPES = ("STATUS_CHANGED", "ALARM_RAISED", "ALARM_ENDED")
STATUSES = ("RUNNING", "IDLE", "DOWN", "MAINTENANCE")

LOCAL_TIME = r"\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d{1,6})?)?"
OFFSET = r"(?:Z|[+-]\d{2}:\d{2})"


class StructuralError(Exception):
    """The file as a whole is unusable; nothing from it may be imported."""

    def __init__(self, code: str, message: str):
        super().__init__(message)
        self.code = code
        self.message = message


@dataclass
class CleanResult:
    total_rows: int
    accepted: list[dict]
    rejected: list[dict]

    def to_dict(self) -> dict:
        return {"totalRows": self.total_rows, "accepted": self.accepted, "rejected": self.rejected}


def clean_csv(csv_text: str, import_type: str, now: datetime | None = None) -> CleanResult:
    """Rows are identified by their line in the file. Accepted values are returned as normalised text."""
    now = now or datetime.now(timezone.utc)
    raw = _parse(csv_text, COLUMNS[import_type])
    df = raw.apply(lambda col: col.str.strip())
    checks = _Checks(df, now)
    values = {"EQUIPMENT_EVENTS": _events, "MEASUREMENTS": _measurements, "LOT_RUNS": _lot_runs}[import_type](checks)

    kept = raw.apply(lambda col: col.str.slice(0, MAX_RAW)).to_dict(orient="index")
    ok = checks.valid
    accepted = [{"rowNumber": int(line), "values": row, "raw": kept[line]}
                for line, row in values[ok].to_dict(orient="index").items()]
    rejected = [{"rowNumber": int(line), "reason": checks.reason[line], "message": checks.message[line],
                 "raw": kept[line]} for line in df.index[~ok]]
    return CleanResult(len(df), accepted, rejected)


# ---------------------------------------------------------------- one function per file type

def _events(c: _Checks) -> pd.DataFrame:
    df = c.df
    c.code("event_id", 64)
    c.code("equipment_code", 32)
    c.one_of("event_type", EVENT_TYPES)
    is_status = df["event_type"] == "STATUS_CHANGED"
    c.one_of("status", STATUSES, only=is_status)
    c.code("alarm_code", 32, only=~is_status)
    c.reject(is_status & (df["alarm_code"] != ""), "UNEXPECTED_VALUE",
             lambda i: "alarm_code must be empty for STATUS_CHANGED")
    c.reject(~is_status & (df["status"] != ""), "UNEXPECTED_VALUE",
             lambda i: "status must be empty for alarm events")
    return df.assign(occurred_at=c.timestamp("occurred_at"))


def _measurements(c: _Checks) -> pd.DataFrame:
    c.code("equipment_code", 32)
    recorded_at = c.timestamp("recorded_at")
    c.number("temperature_c", -50, 300)
    c.number("vibration_mm_s", 0, 100)
    return c.df.assign(recorded_at=recorded_at)


def _lot_runs(c: _Checks) -> pd.DataFrame:
    c.code("lot_code", 32)
    c.code("product_code", 32)
    c.code("equipment_code", 32)
    c.integer("quantity", 1, 999_999_999)
    c.integer("step_no", 1, 999)
    started_at, ended_at = c.timestamp("started_at"), c.timestamp("ended_at")
    # Both are in the same UTC format, so text order is time order.
    c.reject(ended_at <= started_at, "ENDED_BEFORE_STARTED", lambda i: "ended_at must be after started_at")
    total = c.integer("units_total", 1, 999_999_999)
    passed = c.integer("units_passed", 0, 999_999_999)
    c.reject(passed > total, "UNITS_PASSED_EXCEED_TOTAL", lambda i: "units_passed is larger than units_total")
    return c.df.assign(started_at=started_at, ended_at=ended_at)


class _Checks:
    """Column checks. The first failing rule wins: a row that already has a reason keeps it."""

    def __init__(self, df: pd.DataFrame, now: datetime):
        self.df = df
        self.now = now
        self.reason = pd.Series("", index=df.index, dtype=object)
        self.message = pd.Series("", index=df.index, dtype=object)

    @property
    def valid(self) -> pd.Series:
        return self.reason == ""

    def reject(self, mask: pd.Series, reason: str, message_for) -> None:
        mask = mask.fillna(True).astype(bool) & self.valid
        for line in mask.index[mask]:
            self.reason[line] = reason
            self.message[line] = message_for(line)

    def _shown(self, column: str, line: int) -> str:
        value = self.df.at[line, column]
        return f"{column} '{value[:MAX_SHOWN]}{'…' if len(value) > MAX_SHOWN else ''}'"

    def _required(self, column: str, only: pd.Series | None) -> pd.Series:
        """Rejects blanks and returns the rows this check applies to."""
        applies = pd.Series(True, index=self.df.index) if only is None else only
        self.reject(applies & (self.df[column] == ""), "MISSING_VALUE", lambda i: f"{column} is required")
        return applies

    def code(self, column: str, max_length: int, only: pd.Series | None = None) -> None:
        applies = self._required(column, only)
        ok = self.df[column].str.fullmatch(rf"[A-Za-z0-9][A-Za-z0-9._:-]{{0,{max_length - 1}}}")
        self.reject(applies & ~ok.astype(bool), "INVALID_CODE",
                    lambda i: f"{self._shown(column, i)} may contain only letters, digits and . _ : - "
                              f"(at most {max_length})")

    def one_of(self, column: str, allowed: tuple[str, ...], only: pd.Series | None = None) -> None:
        applies = self._required(column, only)
        self.reject(applies & ~self.df[column].isin(allowed), f"INVALID_{column.upper()}",
                    lambda i: f"{self._shown(column, i)} is not one of {', '.join(allowed)}")

    def number(self, column: str, low: int, high: int) -> None:
        self._required(column, None)
        ok = self.df[column].str.fullmatch(r"-?[0-9]{1,6}(?:\.[0-9]{1,6})?").astype(bool)
        self.reject(~ok, "INVALID_NUMBER", lambda i: f"{self._shown(column, i)} is not a number")
        value = pd.to_numeric(self.df[column].where(ok), errors="coerce")
        self.reject(~value.between(low, high), "OUT_OF_RANGE",
                    lambda i: f"{self._shown(column, i)} is not between {low} and {high}")

    def integer(self, column: str, low: int, high: int) -> pd.Series:
        self._required(column, None)
        ok = self.df[column].str.fullmatch(r"[0-9]{1,9}").astype(bool)
        self.reject(~ok, "INVALID_NUMBER", lambda i: f"{self._shown(column, i)} is not a whole number")
        value = pd.to_numeric(self.df[column].where(ok), errors="coerce").astype("Int64")
        self.reject(~value.between(low, high), "OUT_OF_RANGE",
                    lambda i: f"{self._shown(column, i)} is not between {low} and {high}")
        return value

    def timestamp(self, column: str) -> pd.Series:
        """Returns UTC text. A time without an offset is never guessed; it is rejected."""
        self._required(column, None)
        text = self.df[column]
        self.reject(text.str.fullmatch(LOCAL_TIME).astype(bool), "MISSING_TIME_ZONE",
                    lambda i: f"{self._shown(column, i)} has no offset such as +08:00 or Z")
        shaped = text.str.fullmatch(LOCAL_TIME + OFFSET).astype(bool)
        parsed = text.where(shaped).map(_to_utc, na_action="ignore")
        bad = parsed.isna() | parsed.map(lambda t: t < EARLIEST, na_action="ignore").eq(True)
        self.reject(bad, "INVALID_TIMESTAMP",
                    lambda i: f"{self._shown(column, i)} is not a valid ISO-8601 time from 2000 or later")
        latest = self.now + MAX_CLOCK_AHEAD
        self.reject(parsed.map(lambda t: t > latest, na_action="ignore").eq(True), "TIMESTAMP_IN_FUTURE",
                    lambda i: f"{self._shown(column, i)} is more than 5 minutes in the future")
        return parsed.map(lambda t: t.strftime("%Y-%m-%dT%H:%M:%S.%fZ"), na_action="ignore").astype(object).fillna("")


def _to_utc(text: str) -> datetime | None:
    try:
        return datetime.fromisoformat(text).astimezone(timezone.utc)
    except (ValueError, OverflowError):
        return None


def _parse(csv_text: str, required: tuple[str, ...]) -> pd.DataFrame:
    """Required columns only, as text, indexed by line number in the file (the header is line 1)."""
    text = csv_text.lstrip("\ufeff")
    if not text.strip():
        raise StructuralError("EMPTY_FILE", "the file is empty")
    if "\0" in text:
        raise StructuralError("INVALID_CSV", "the file contains NUL characters; it is not a text file")
    reader = csv.reader(io.StringIO(text, newline=""), strict=True)
    lines, rows = [], []
    try:
        header = [name.strip().lower() for name in next(reader)]
        missing = [name for name in required if name not in header]
        if missing:
            raise StructuralError("MISSING_COLUMNS", f"missing required columns: {', '.join(missing)}")
        repeated = [name for name in required if header.count(name) > 1]
        if repeated:
            raise StructuralError("INVALID_CSV", f"column appears more than once: {', '.join(repeated)}")
        positions = [header.index(name) for name in required]
        line = reader.line_num + 1
        for cells in reader:
            if any(cell.strip() for cell in cells):        # skip blank lines, but keep counting them
                if len(cells) > len(header):
                    raise StructuralError("INVALID_CSV", f"line {line} has more fields than the header")
                if len(rows) == MAX_ROWS:
                    raise StructuralError("TOO_MANY_ROWS", f"a file may have at most {MAX_ROWS} data rows")
                lines.append(line)
                rows.append([cells[p] if p < len(cells) else "" for p in positions])
            line = reader.line_num + 1
    except csv.Error as e:
        raise StructuralError("INVALID_CSV", f"cannot read line {reader.line_num}: {e}") from e
    if not rows:
        raise StructuralError("EMPTY_FILE", "the file has a header but no data rows")
    return pd.DataFrame(rows, columns=list(required), index=lines, dtype=object)
