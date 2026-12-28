"""Responsibility: every structural and row rule of the CSV cleaning."""

import time
from datetime import datetime, timezone

import pytest

from app.etl import MAX_ROWS, StructuralError, clean_csv

NOW = datetime(2026, 1, 10, tzinfo=timezone.utc)
M = "equipment_code,recorded_at,temperature_c,vibration_mm_s"
E = "event_id,equipment_code,event_type,occurred_at,status,alarm_code"
L = "lot_code,product_code,quantity,step_no,equipment_code,started_at,ended_at,units_total,units_passed"
T = "2026-01-05T08:00:00+08:00"
T2 = "2026-01-05T10:00:00+08:00"


def run(kind, header, *rows):
    return clean_csv("\n".join([header, *rows]) + "\n", kind, NOW)


def outcome(kind, header, row):
    """'OK', or the reason one row was rejected."""
    result = run(kind, header, row)
    assert result.total_rows == 1
    return "OK" if result.accepted else result.rejected[0]["reason"]


def structural(text, kind="MEASUREMENTS"):
    with pytest.raises(StructuralError) as e:
        clean_csv(text, kind, NOW)
    return e.value.code


@pytest.mark.parametrize("row, expected", [
    (f"ETCH-01,{T},66.2,1.9", "OK"),
    (f" ETCH-01 , {T} , 66.2 , 1.9 ", "OK"),
    (f"ETCH-01,{T},-50,0", "OK"),
    (f",{T},66,1", "MISSING_VALUE"),
    (f"ETCH-01,{T},66", "MISSING_VALUE"),
    (f"=cmd(),{T},66,1", "INVALID_CODE"),
    (f"<b>x</b>,{T},66,1", "INVALID_CODE"),
    (f"{'X' * 33},{T},66,1", "INVALID_CODE"),
    (f"ETCH-01,{T},NaN,1", "INVALID_NUMBER"),
    (f"ETCH-01,{T},1e2,1", "INVALID_NUMBER"),
    (f"ETCH-01,{T},٦٦,1", "INVALID_NUMBER"),
    (f"ETCH-01,{T},300.01,1", "OUT_OF_RANGE"),
    (f"ETCH-01,{T},66,-0.001", "OUT_OF_RANGE"),
])
def test_measurements(row, expected):
    assert outcome("MEASUREMENTS", M, row) == expected


@pytest.mark.parametrize("time_text, expected", [
    ("2026-01-05T08:00:00Z", "OK"),
    ("2026-01-05 08:00+08:00", "OK"),
    ("2026-01-05T08:00:00.123456Z", "OK"),
    ("2026-01-05T08:00:00", "MISSING_TIME_ZONE"),
    ("2026-01-05 08:00", "MISSING_TIME_ZONE"),
    ("2026-02-30T08:00:00Z", "INVALID_TIMESTAMP"),
    ("2026-01-05T08:00:00+99:00", "INVALID_TIMESTAMP"),
    ("0001-01-01T00:00:00+08:00", "INVALID_TIMESTAMP"),
    ("1999-12-31T23:59:59Z", "INVALID_TIMESTAMP"),
    ("05/01/2026", "INVALID_TIMESTAMP"),
    ("1767571200", "INVALID_TIMESTAMP"),
    ("2026-01-10T00:05:00Z", "OK"),
    ("2026-01-10T00:05:01Z", "TIMESTAMP_IN_FUTURE"),
    ("2199-01-01T00:00:00Z", "TIMESTAMP_IN_FUTURE"),
])
def test_timestamps(time_text, expected):
    assert outcome("MEASUREMENTS", M, f"ETCH-01,{time_text},66,1") == expected


def test_times_are_returned_in_utc():
    result = run("MEASUREMENTS", M, f"ETCH-01,{T},66,1")
    assert result.accepted[0]["values"]["recorded_at"] == "2026-01-05T00:00:00.000000Z"


@pytest.mark.parametrize("row, expected", [
    (f"E1,ETCH-01,STATUS_CHANGED,{T},RUNNING,", "OK"),
    (f"E1,ETCH-01,ALARM_RAISED,{T},,VIB_HIGH", "OK"),
    (f"E1,ETCH-01,ALARM_ENDED,{T}", "MISSING_VALUE"),
    (f"E1,ETCH-01,EXPLODED,{T},,", "INVALID_EVENT_TYPE"),
    (f"E1,ETCH-01,STATUS_CHANGED,{T},,", "MISSING_VALUE"),
    (f"E1,ETCH-01,STATUS_CHANGED,{T},running,", "INVALID_STATUS"),
    (f"E1,ETCH-01,STATUS_CHANGED,{T},RUNNING,VIB_HIGH", "UNEXPECTED_VALUE"),
    (f"E1,ETCH-01,ALARM_RAISED,{T},DOWN,VIB_HIGH", "UNEXPECTED_VALUE"),
    (f",ETCH-01,STATUS_CHANGED,{T},RUNNING,", "MISSING_VALUE"),
    (f"{'E' * 65},ETCH-01,STATUS_CHANGED,{T},RUNNING,", "INVALID_CODE"),
])
def test_events(row, expected):
    assert outcome("EQUIPMENT_EVENTS", E, row) == expected


@pytest.mark.parametrize("row, expected", [
    (f"L1,P1,500,1,ETCH-01,{T},{T2},500,500", "OK"),
    (f"L1,P1,0,1,ETCH-01,{T},{T2},500,500", "OUT_OF_RANGE"),
    (f"L1,P1,500,1000,ETCH-01,{T},{T2},500,500", "OUT_OF_RANGE"),
    (f"L1,P1,500,1.5,ETCH-01,{T},{T2},500,500", "INVALID_NUMBER"),
    (f"L1,P1,99999999999,1,ETCH-01,{T},{T2},500,500", "INVALID_NUMBER"),
    (f"L1,P1,500,1,ETCH-01,{T2},{T},500,500", "ENDED_BEFORE_STARTED"),
    (f"L1,P1,500,1,ETCH-01,{T},{T},500,500", "ENDED_BEFORE_STARTED"),
    (f"L1,P1,500,1,ETCH-01,{T},{T2},500,501", "UNITS_PASSED_EXCEED_TOTAL"),
    (f"L1,P1,500,1,ETCH-01,{T},{T2},0,0", "OUT_OF_RANGE"),
])
def test_lot_runs(row, expected):
    assert outcome("LOT_RUNS", L, row) == expected


@pytest.mark.parametrize("text, code", [
    ("", "EMPTY_FILE"),
    ("\ufeff \n", "EMPTY_FILE"),
    (M + "\n", "EMPTY_FILE"),
    (M + "\n\n\n", "EMPTY_FILE"),
    ("equipment_code,recorded_at\nA,B\n", "MISSING_COLUMNS"),
    (f"{M}\nETCH-01,{T},66,1,extra\n", "INVALID_CSV"),
    (f"{M}\n\"ETCH-01,{T},66,1\n", "INVALID_CSV"),
    (f"{M},recorded_at\nETCH-01,{T},66,1,{T}\n", "INVALID_CSV"),
    (f"{M}\nETCH\0-01,{T},66,1\n", "INVALID_CSV"),
    ("PK\x03\x04\x14\0\0\0", "INVALID_CSV"),
])
def test_structural_errors(text, code):
    assert structural(text) == code


def test_row_numbers_are_lines_in_the_file():
    text = f'{M}\r\n\r\nETCH-01,{T},66,1\r\n"ETCH\r\n-01",{T},66,1\r\nETCH-01,{T},x,1\r\n'
    result = clean_csv(text, "MEASUREMENTS", NOW)
    assert [r["rowNumber"] for r in result.accepted] == [3]
    assert [r["rowNumber"] for r in result.rejected] == [4, 6]


def test_extra_columns_are_dropped_and_header_case_is_ignored():
    result = run("MEASUREMENTS", M.upper() + ",operator", f"ETCH-01,{T},66,1,Someone")
    assert "operator" not in result.accepted[0]["raw"]


def test_long_cells_are_shortened():
    row = run("MEASUREMENTS", M, f"ETCH-01,{T},{'9' * 5000},1").rejected[0]
    assert len(row["message"]) < 120
    assert len(row["raw"]["temperature_c"]) == 500


def test_row_limit_and_worst_case_speed():
    rows = [f"ETCH-01,{T},hot,1"] * MAX_ROWS
    started = time.monotonic()
    result = run("MEASUREMENTS", M, *rows)
    assert len(result.rejected) == MAX_ROWS
    assert time.monotonic() - started < 20
    assert structural("\n".join([M, *rows, rows[0]])) == "TOO_MANY_ROWS"
