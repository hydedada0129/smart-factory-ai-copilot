#!/usr/bin/env python3
"""Responsibility: generate the simulated factory data (no real factory data anywhere).

The random seed is fixed, so re-running produces byte-identical files. Times are written as
minutes before "today 00:00" in the factory time zone and turned into real timestamps when
PostgreSQL loads the file. The data therefore always covers the 30 full days up to yesterday.

Outputs:
  db/postgres/init/03-seed.sql                 20 machines, 30 days, injected faults
  data/sample/{equipment_events,measurements,lot_runs}.csv   clean + dirty rows for upload demos

Usage:  python3 scripts/generate_seed.py
"""

from __future__ import annotations

import hashlib
import random
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SEED_SQL = ROOT / "db" / "postgres" / "init" / "03-seed.sql"
SAMPLES = ROOT / "data" / "sample"

SEED = 20261227
DAYS = 30
HOUR = 60
DAY = 24 * HOUR
START = -DAYS * DAY          # minutes relative to today 00:00 factory time

USERS = [
    (1, "admin", "Demo Admin", "ADMIN"),
    (2, "engineer", "Demo Engineer", "ENGINEER"),
    (3, "engineer2", "Demo Engineer Two", "ENGINEER"),
    (4, "viewer", "Demo Viewer", "VIEWER"),
]

# type -> (name, location, normal temperature, temperature limit, normal vibration, vibration limit)
TYPES = {
    "LITHO": ("Lithography Scanner", "Bay A", 23.0, 27.0, 0.6, 1.5),
    "ETCH": ("Plasma Etcher", "Bay B", 65.0, 80.0, 1.8, 4.0),
    "CVD": ("CVD Chamber", "Bay C", 120.0, 140.0, 1.5, 3.5),
    "CMP": ("CMP Polisher", "Bay D", 38.0, 50.0, 3.0, 6.0),
    "DIFF": ("Diffusion Furnace", "Bay E", 180.0, 205.0, 0.9, 2.5),
}
MACHINES_PER_TYPE = 4
STEP_ORDER = ["LITHO", "ETCH", "CVD", "CMP", "DIFF"]

ALARM_CODES = [
    (1, "TEMP_HIGH", "Temperature above limit", "CRITICAL"),
    (2, "VIB_HIGH", "Vibration above limit", "CRITICAL"),
    (3, "PRESSURE_LOW", "Process pressure low", "WARNING"),
    (4, "LOAD_JAM", "Loader jam", "WARNING"),
    (5, "DOOR_OPEN", "Safety door open", "WARNING"),
    (6, "COMM_LOST", "Communication lost", "WARNING"),
]
CODE_ID = {code: i for i, code, _, _ in ALARM_CODES}
BACKGROUND_CODES = ["PRESSURE_LOW", "LOAD_JAM", "LOAD_JAM", "DOOR_OPEN", "COMM_LOST"]

PRODUCTS = [(1, "PMIC-A1", "Demo Power Management IC"), (2, "MCU-B2", "Demo Microcontroller")]

# Injected faults: (machine, alarm code, start, end, share of the limit reached at the peak).
FAULTS = [
    ("ETCH-03", "TEMP_HIGH", -21 * DAY + 9 * HOUR, -21 * DAY + 15 * HOUR, 1.12),
    ("CMP-01", "VIB_HIGH", -12 * DAY + 2 * HOUR, -10 * DAY + 20 * HOUR, 1.25),   # bearing wear, ramps up
    ("DIFF-04", "TEMP_HIGH", -5 * DAY + 18 * HOUR, -4 * DAY + 4 * HOUR, 1.08),
] + [   # CVD-02 repeatedly overheats yesterday: the clear answer to "most alarms yesterday"
    ("CVD-02", "TEMP_HIGH", -DAY + h * HOUR, -DAY + (h + 2) * HOUR, 1.06 + h / 400) for h in (1, 4, 8, 12, 16, 20)
]


def machines() -> list[dict]:
    out = []
    for kind, (name, bay, temp, temp_max, vib, vib_max) in TYPES.items():
        for n in range(1, MACHINES_PER_TYPE + 1):
            out.append({"id": len(out) + 1, "code": f"{kind}-{n:02d}", "name": f"{name} {n}", "type": kind,
                        "location": bay, "temp": temp, "temp_max": temp_max, "vib": vib, "vib_max": vib_max})
    return out


def fault_at(code: str, minute: int):
    return next((f for f in FAULTS if f[0] == code and f[2] <= minute < f[3]), None)


def measurement_rows(rng: random.Random, fleet: list[dict]) -> list[tuple]:
    rows = []
    for m in fleet:
        for minute in range(START, 0, HOUR):
            # Normal readings stay well below the limit: at most ~35% of the gap between normal and limit.
            temp = m["temp"] + (m["temp_max"] - m["temp"]) * max(-0.35, min(0.35, rng.gauss(0, 0.12)))
            vib = m["vib"] + (m["vib_max"] - m["vib"]) * max(-0.35, min(0.35, rng.gauss(0, 0.12)))
            fault = fault_at(m["code"], minute)
            if fault:
                _, alarm, start, end, peak = fault
                share = 1.01 + (peak - 1.01) * (minute - start) / (end - start)
                if alarm == "TEMP_HIGH":
                    temp = m["temp_max"] * share
                else:
                    vib = m["vib_max"] * share
            rows.append((m["id"], minute, f"{temp:.2f}", f"{vib:.3f}"))
    return rows


def simulate_events(rng: random.Random, fleet: list[dict]):
    """Status changes and alarms, each backed by one event in the ledger."""
    events, statuses, alarms = [], [], []
    counters = {m["id"]: 0 for m in fleet}

    def event(m, kind, minute, payload):
        counters[m["id"]] += 1
        event_id = f"SEED-{counters[m['id']]:05d}"
        digest = hashlib.sha256(f"{m['code']}|{event_id}|{kind}|{minute}|{payload}".encode()).hexdigest()
        events.append((len(events) + 1, m["id"], event_id, kind, digest, minute))
        return len(events)

    def status(m, value, minute):
        statuses.append((len(statuses) + 1, m["id"], value, minute, event(m, "STATUS_CHANGED", minute, value)))

    def alarm(m, code, start, end):
        raised = event(m, "ALARM_RAISED", start, code)
        event(m, "ALARM_ENDED", end, code)
        # Yesterday's alarms are still being worked on; older ones are finished.
        age_open = start >= -DAY
        state = rng.choice(["RAISED", "RAISED", "ACKNOWLEDGED"]) if age_open else "CLEARED"
        ack = clear = ack_by = clear_by = r"\N"
        if state != "RAISED":
            ack, ack_by = min(start + rng.randint(3, 45), -1), 2
        if state == "CLEARED":
            clear, clear_by = max(end, ack) + rng.randint(5, 90), rng.choice([2, 3])
        alarms.append((len(alarms) + 1, m["id"], CODE_ID[code], state, raised, start, end, ack, ack_by, clear, clear_by))

    for m in fleet:
        status(m, "RUNNING", START)
        for day in range(-DAYS, 0):
            base = day * DAY
            roll = rng.random()
            # Skip routine stops on fault days so they cannot overlap the injected story.
            if not any(f[0] == m["code"] and f[2] < base + DAY and f[3] > base for f in FAULTS):
                if roll < 0.30:
                    t = base + rng.randint(1 * HOUR, 20 * HOUR)
                    status(m, "IDLE", t)
                    status(m, "RUNNING", t + rng.randint(20, 90))
                elif roll < 0.36:
                    t = base + rng.randint(6 * HOUR, 12 * HOUR)
                    status(m, "MAINTENANCE", t)
                    status(m, "RUNNING", t + rng.randint(2 * HOUR, 5 * HOUR))
            if rng.random() < 0.16:   # occasional minor alarm on any machine
                t = base + rng.randint(1 * HOUR, 21 * HOUR)
                alarm(m, rng.choice(BACKGROUND_CODES), t, t + rng.randint(4, 40))
        for code, name, start, end, _ in FAULTS:
            if code == m["code"]:
                alarm(m, name, start, end)
                if end - start > 4 * HOUR:      # long faults stop the machine once they end
                    status(m, "DOWN", end)
                    status(m, "RUNNING", end + 3 * HOUR)
    return events, statuses, alarms


def simulate_lots(rng: random.Random, fleet: list[dict]):
    lots, runs = [], []
    by_type = {k: [m for m in fleet if m["type"] == k] for k in STEP_ORDER}
    for day in range(-DAYS, -1):
        for n in range(3):
            lot_id = len(lots) + 1
            begin = day * DAY + n * 8 * HOUR + rng.randint(0, 60)
            quantity = rng.choice([400, 500, 600])
            lots.append((lot_id, f"LOT-{lot_id:04d}", rng.choice([1, 2]), quantity, begin))
            t = begin
            for step, kind in enumerate(STEP_ORDER, start=1):
                m = rng.choice(by_type[kind])
                end = t + rng.randint(150, 230)
                loss = rng.uniform(0.005, 0.025)
                if any(fault_at(m["code"], x) for x in range(t, end, 15)):
                    loss = rng.uniform(0.14, 0.24)       # running through a fault costs yield
                runs.append((len(runs) + 1, lot_id, m["id"], step, t, end, quantity, round(quantity * (1 - loss))))
                t = end + rng.randint(10, 40)
    return lots, runs


def q(v: object) -> str:
    if isinstance(v, bool):
        return str(v).upper()
    return str(v) if isinstance(v, (int, float)) else "'" + str(v).replace("'", "''") + "'"


def insert(table: str, columns: str, rows: list[tuple], suffix: str = "") -> str:
    values = ",\n".join("  (" + ", ".join(q(v) for v in r) + ")" for r in rows)
    return f"INSERT INTO {table} ({columns}) VALUES\n{values}{suffix};\n"


def copy(table: str, columns: str, rows: list[tuple]) -> str:
    return f"COPY {table} ({columns}) FROM stdin;\n" + "".join("\t".join(map(str, r)) + "\n" for r in rows) + "\\.\n"


def write_sql(fleet, measurements, events, statuses, alarms, lots, runs) -> None:
    out = [r"""-- Responsibility: simulated demo data. GENERATED by scripts/generate_seed.py; do not edit by hand.
-- Times are minutes relative to today 00:00 in FACTORY_TIME_ZONE, so the data always ends yesterday.
-- Safe to re-run: it replaces the demo data (and any imports) but keeps users and audit_logs.
\set ON_ERROR_STOP on
\set tz 'Asia/Taipei'
\getenv tz FACTORY_TIME_ZONE
BEGIN;
SET LOCAL client_min_messages = warning;
CREATE FUNCTION pg_temp.at(minutes INT) RETURNS TIMESTAMPTZ LANGUAGE sql STABLE AS
  $$ SELECT date_trunc('day', now() AT TIME ZONE current_setting('seed.tz')) AT TIME ZONE current_setting('seed.tz')
            + minutes * INTERVAL '1 minute' $$;
SELECT set_config('seed.tz', :'tz', true) \g /dev/null
TRUNCATE lot_equipment_runs, production_lots, products, measurements, alarms, alarm_codes,
         equipment_status_history, equipment_events, import_rejections, import_batches, equipment RESTART IDENTITY;
"""]
    out.append(insert("users", "id, username, display_name, role, is_demo",
                      [(*u, True) for u in USERS], "\nON CONFLICT DO NOTHING"))
    out.append(insert("equipment", "id, equipment_code, name, equipment_type, location, temperature_max, vibration_max",
                      [(m["id"], m["code"], m["name"], m["type"], m["location"], m["temp_max"], m["vib_max"])
                       for m in fleet]))
    out.append(insert("alarm_codes", "id, code, name, severity", ALARM_CODES))
    out.append(insert("products", "id, product_code, name", PRODUCTS))

    def staged(table: str, temp_columns: str, columns: str, select: str, rows: list[tuple]) -> None:
        names = ", ".join(c.split()[0] for c in temp_columns.split(", "))
        out.append(f"CREATE TEMP TABLE s ({temp_columns}) ON COMMIT DROP;\n")
        out.append(copy("s", names, rows))
        out.append(f"INSERT INTO {table} ({columns}) SELECT {select} FROM s;\nDROP TABLE s;\n")

    staged("equipment_events", "id INT, eq INT, ev TEXT, kind TEXT, hash TEXT, t INT",
           "id, equipment_id, event_id, event_type, payload_hash, occurred_at, received_at",
           "id, eq, ev, kind, hash, pg_temp.at(t), pg_temp.at(t)", events)
    staged("equipment_status_history", "id INT, eq INT, status TEXT, t INT, ev INT",
           "id, equipment_id, status, started_at, event_id", "id, eq, status, pg_temp.at(t), ev", statuses)
    staged("alarms", "id INT, eq INT, code INT, status TEXT, ev INT, raised INT, ended INT, "
                     "ack INT, ack_by INT, clr INT, clr_by INT",
           "id, equipment_id, alarm_code_id, status, raised_event_id, raised_at, condition_ended_at, "
           "acknowledged_at, acknowledged_by, cleared_at, cleared_by",
           "id, eq, code, status, ev, pg_temp.at(raised), pg_temp.at(ended), pg_temp.at(ack), ack_by, "
           "pg_temp.at(clr), clr_by", alarms)
    staged("measurements", "eq INT, t INT, temp NUMERIC, vib NUMERIC",
           "equipment_id, recorded_at, temperature_c, vibration_mm_s", "eq, pg_temp.at(t), temp, vib", measurements)
    staged("production_lots", "id INT, code TEXT, product INT, qty INT, t INT",
           "id, lot_code, product_id, quantity, created_at", "id, code, product, qty, pg_temp.at(t)", lots)
    staged("lot_equipment_runs", "id INT, lot INT, eq INT, step INT, t0 INT, t1 INT, total INT, passed INT",
           "id, lot_id, equipment_id, step_no, started_at, ended_at, units_total, units_passed",
           "id, lot, eq, step, pg_temp.at(t0), pg_temp.at(t1), total, passed", runs)

    # Explicit ids were inserted, so move each identity sequence past them.
    for table in ("users", "equipment", "alarm_codes", "products", "equipment_events", "equipment_status_history",
                  "alarms", "production_lots", "lot_equipment_runs"):
        out.append(f"SELECT setval(pg_get_serial_sequence('{table}', 'id'), (SELECT max(id) FROM {table})) "
                   "\\g /dev/null\n")
    out.append("COMMIT;\nANALYZE;\n")
    SEED_SQL.write_text("\n".join(out), encoding="utf-8")


def write_samples() -> None:
    """Fixed dates in the past; the last rows of each file are dirty on purpose."""
    SAMPLES.mkdir(parents=True, exist_ok=True)
    files = {
        "equipment_events.csv": """\
event_id,equipment_code,event_type,occurred_at,status,alarm_code
DEMO-0001,ETCH-01,STATUS_CHANGED,2026-01-05T08:00:00+08:00,RUNNING,
DEMO-0002,ETCH-01,ALARM_RAISED,2026-01-05T09:10:00+08:00,,PRESSURE_LOW
DEMO-0003,ETCH-01,ALARM_ENDED,2026-01-05T09:25:00+08:00,,PRESSURE_LOW
DEMO-0004,CMP-02,ALARM_RAISED,2026-01-05T10:00:00+08:00,,VIB_HIGH
DEMO-0004,CMP-02,ALARM_RAISED,2026-01-05T10:00:00+08:00,,VIB_HIGH
DEMO-0004,CMP-02,ALARM_RAISED,2026-01-05T11:30:00+08:00,,VIB_HIGH
DEMO-0005,NOPE-99,STATUS_CHANGED,2026-01-05T12:00:00+08:00,IDLE,
DEMO-0006,ETCH-01,STATUS_CHANGED,2026-01-05T12:00:00,IDLE,
DEMO-0007,ETCH-01,STATUS_CHANGED,2026-01-05T12:30:00+08:00,SLEEPING,
DEMO-0008,DIFF-01,ALARM_ENDED,2026-01-05T13:00:00+08:00,,DOOR_OPEN
""",
        "measurements.csv": """\
equipment_code,recorded_at,temperature_c,vibration_mm_s
ETCH-01,2026-01-05T08:00:00+08:00,66.20,1.910
ETCH-01,2026-01-05T09:00:00+08:00,67.05,1.870
CMP-02,2026-01-05T00:00:00Z,39.10,3.050
CMP-02,2026-01-05T08:00:00+08:00,39.10,3.050
ETCH-01,2026-01-05T09:00:00+08:00,99.99,1.870
ETCH-01,2026-01-05T10:00:00+08:00,hot,1.900
ETCH-01,2026-01-05T11:00:00+08:00,66.00,-2
ETCH-01,2199-01-01T00:00:00Z,66.00,1.900
""",
        "lot_runs.csv": """\
lot_code,product_code,quantity,step_no,equipment_code,started_at,ended_at,units_total,units_passed
LOT-DEMO-1,PMIC-A1,500,1,LITHO-01,2026-01-05T08:00:00+08:00,2026-01-05T11:00:00+08:00,500,495
LOT-DEMO-1,PMIC-A1,500,2,ETCH-01,2026-01-05T11:20:00+08:00,2026-01-05T14:00:00+08:00,500,488
LOT-DEMO-1,PMIC-A1,500,3,CVD-01,2026-01-05T14:20:00+08:00,2026-01-05T17:00:00+08:00,500,501
LOT-DEMO-1,PMIC-A1,500,4,CMP-02,2026-01-05T20:00:00+08:00,2026-01-05T18:00:00+08:00,500,490
""",
    }
    for name, text in files.items():
        (SAMPLES / name).write_text(text, encoding="utf-8")


def main() -> None:
    rng = random.Random(SEED)
    fleet = machines()
    measurements = measurement_rows(rng, fleet)
    events, statuses, alarms = simulate_events(rng, fleet)
    lots, runs = simulate_lots(rng, fleet)
    write_sql(fleet, measurements, events, statuses, alarms, lots, runs)
    write_samples()
    print(f"{len(fleet)} machines, {len(measurements)} measurements, {len(events)} events, "
          f"{len(statuses)} status rows, {len(alarms)} alarms, {len(lots)} lots, {len(runs)} runs")


if __name__ == "__main__":
    main()
