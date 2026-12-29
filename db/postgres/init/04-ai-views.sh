#!/bin/bash
# Responsibility: the only data the AI query can reach: read-only views in schema "ai", and an account
# that can read those views and nothing else. The views leave out people, notes and import details.
# "..._day" columns are factory days, so "yesterday" does not depend on the time zone of a connection.
set -euo pipefail
: "${AI_DB_USER:?}" "${AI_DB_PASSWORD:?}" "${FACTORY_TIME_ZONE:?}"

psql -v ON_ERROR_STOP=1 -v ai_user="$AI_DB_USER" -v ai_password="$AI_DB_PASSWORD" -v db="$POSTGRES_DB" \
     -v zone="$FACTORY_TIME_ZONE" --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
CREATE SCHEMA ai;

-- Every period of a machine's status; ended_at is NULL for the current one. Periods of zero length are left out.
CREATE VIEW ai.status_history AS
SELECT e.equipment_code, p.status, p.started_at, p.ended_at,
       (p.started_at AT TIME ZONE :'zone')::date AS started_day,
       round((extract(epoch FROM coalesce(p.ended_at, now()) - p.started_at) / 3600)::numeric, 2) AS hours
FROM (SELECT equipment_id, status, started_at,
             lead(started_at) OVER (PARTITION BY equipment_id ORDER BY started_at, id) AS ended_at
      FROM equipment_status_history) p
JOIN equipment e ON e.id = p.equipment_id
WHERE p.ended_at IS NULL OR p.ended_at > p.started_at;

CREATE VIEW ai.equipment AS
SELECT e.equipment_code, e.name, e.equipment_type, e.location, e.temperature_max, e.vibration_max,
       s.status AS current_status, s.started_at AS current_status_since
FROM equipment e
LEFT JOIN LATERAL (SELECT status, started_at FROM equipment_status_history h
                   WHERE h.equipment_id = e.id ORDER BY h.started_at DESC, h.id DESC LIMIT 1) s ON TRUE;

CREATE VIEW ai.measurements AS
SELECT e.equipment_code, m.recorded_at, (m.recorded_at AT TIME ZONE :'zone')::date AS recorded_day,
       m.temperature_c, m.vibration_mm_s,
       (m.temperature_c > e.temperature_max OR m.vibration_mm_s > e.vibration_max) AS is_over_limit
FROM measurements m JOIN equipment e ON e.id = m.equipment_id;

CREATE VIEW ai.alarms AS
SELECT a.id AS alarm_id, e.equipment_code, c.code AS alarm_code, c.name AS alarm_name, c.severity, a.status,
       a.raised_at, (a.raised_at AT TIME ZONE :'zone')::date AS raised_day,
       a.condition_ended_at, a.acknowledged_at, a.cleared_at
FROM alarms a JOIN equipment e ON e.id = a.equipment_id JOIN alarm_codes c ON c.id = a.alarm_code_id;

-- A run counts on the factory day it ended, as on the dashboard.
CREATE VIEW ai.lot_runs AS
SELECT l.lot_code, p.product_code, p.name AS product_name, r.step_no, e.equipment_code, r.started_at, r.ended_at,
       (r.ended_at AT TIME ZONE :'zone')::date AS ended_day, r.units_total, r.units_passed
FROM lot_equipment_runs r
JOIN production_lots l ON l.id = r.lot_id
JOIN products p ON p.id = l.product_id
JOIN equipment e ON e.id = r.equipment_id;

CREATE ROLE :"ai_user" LOGIN PASSWORD :'ai_password' NOSUPERUSER NOCREATEDB NOCREATEROLE CONNECTION LIMIT 5;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT CONNECT ON DATABASE :"db" TO :"ai_user";
GRANT USAGE ON SCHEMA ai TO :"ai_user";
GRANT SELECT ON ALL TABLES IN SCHEMA ai TO :"ai_user";

ALTER ROLE :"ai_user" SET default_transaction_read_only = on;
ALTER ROLE :"ai_user" SET search_path = ai;
-- CURRENT_DATE is the factory's day.
ALTER ROLE :"ai_user" SET TimeZone = :'zone';
ALTER ROLE :"ai_user" SET statement_timeout = '3s';
ALTER ROLE :"ai_user" SET idle_in_transaction_session_timeout = '10s';
ALTER ROLE :"ai_user" SET max_parallel_workers_per_gather = 0;
-- Only a superuser can change this one, so the account cannot fill the disk with sort files.
ALTER ROLE :"ai_user" SET temp_file_limit = '64MB';
SQL
