#!/usr/bin/env bash
# Responsibility: prove the database rules on a running, freshly seeded stack:
# seed contents, constraints, and what the backend's accounts are NOT allowed to do.
# Writes are rolled back, or removed by the owner account where a test needs two sessions.
# Exits non-zero on any failure.
set -uo pipefail
cd "$(dirname "$0")/.."
set -a; . ./.env; set +a
fail=0

owner() { docker compose exec -T postgres psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -tA -v ON_ERROR_STOP=1 -c "$1" 2>&1; }
app() { docker compose exec -T -e PGPASSWORD="$APP_DB_PASSWORD" postgres \
          psql -h 127.0.0.1 -U "$APP_DB_USER" -d "$POSTGRES_DB" -tA -v ON_ERROR_STOP=1 -c "$1" 2>&1; }
ai() { docker compose exec -T -e PGPASSWORD="$AI_DB_PASSWORD" postgres \
         psql -h 127.0.0.1 -U "$AI_DB_USER" -d "$POSTGRES_DB" -tA -v ON_ERROR_STOP=1 -c "$1" 2>&1; }
mongo() { docker compose exec -T mongo mongosh --quiet "mongodb://$APP_MONGO_USER:$APP_MONGO_PASSWORD@127.0.0.1/$MONGO_DB" --eval "$1" 2>&1; }
equals() { if [ "$2" = "$3" ]; then echo "OK    $1: $3"; else echo "FAIL  $1: expected '$2', got '$3'"; fail=1; fi; }
refused() { # description, expected message, output
  if grep -q "$2" <<<"$3"; then echo "OK    $1"; else echo "FAIL  $1: $3"; fail=1; fi; }

echo "== seed"
equals "machines" 20 "$(owner 'SELECT count(*) FROM equipment')"
equals "measurements" 14400 "$(owner 'SELECT count(*) FROM measurements')"
equals "days covered" 30 "$(owner "SELECT count(DISTINCT (recorded_at AT TIME ZONE '$FACTORY_TIME_ZONE')::date) FROM measurements")"
equals "most alarms yesterday" CVD-02 "$(owner "
  SELECT e.equipment_code FROM alarms a JOIN equipment e ON e.id = a.equipment_id
  WHERE (a.raised_at AT TIME ZONE '$FACTORY_TIME_ZONE')::date = (now() AT TIME ZONE '$FACTORY_TIME_ZONE')::date - 1
  GROUP BY 1 ORDER BY count(*) DESC LIMIT 1")"
equals "demo accounts" 4 "$(owner "SELECT count(*) FROM users WHERE is_demo")"
equals "passwords that are neither unset nor BCrypt" 0 "$(owner "SELECT count(*) FROM users WHERE password_hash <> 'DISABLED' AND password_hash NOT LIKE '\$2a\$12\$%'")"
equals "password hashes in the seed file" 0 "$(grep -c '\$2a\$' db/postgres/init/03-seed.sql)"
equals "over-limit readings outside an alarm" 0 "$(owner "
  SELECT count(*) FROM measurements m JOIN equipment e ON e.id = m.equipment_id
  WHERE (m.temperature_c > e.temperature_max OR m.vibration_mm_s > e.vibration_max)
    AND NOT EXISTS (SELECT 1 FROM alarms a WHERE a.equipment_id = m.equipment_id
                    AND m.recorded_at BETWEEN a.raised_at AND a.condition_ended_at)")"

echo "== constraints"
refused "duplicate machine event" "equipment_events_equipment_id_event_id_key" "$(owner "BEGIN;
  INSERT INTO equipment_events (equipment_id, event_id, event_type, payload_hash, occurred_at)
  SELECT equipment_id, event_id, event_type, payload_hash, occurred_at FROM equipment_events LIMIT 1")"
refused "duplicate measurement" "measurements_equipment_id_recorded_at_key" "$(owner "BEGIN;
  INSERT INTO measurements (equipment_id, recorded_at, temperature_c, vibration_mm_s)
  SELECT equipment_id, recorded_at, 1, 1 FROM measurements LIMIT 1")"
refused "CLEARED alarm without acknowledgement" "alarms_status_matches_timestamps" "$(owner "BEGIN;
  UPDATE alarms SET status = 'CLEARED' WHERE status = 'RAISED'")"
refused "CLEARED alarm whose condition has not ended" "alarms_cleared_after_condition_ended" "$(owner "BEGIN;
  UPDATE alarms SET condition_ended_at = NULL WHERE id = (SELECT min(id) FROM alarms WHERE status = 'CLEARED')")"
refused "alarm cleared before its condition ended" "alarms_cleared_after_condition_ended" "$(owner "BEGIN;
  UPDATE alarms SET condition_ended_at = cleared_at + INTERVAL '1 minute'
  WHERE id = (SELECT min(id) FROM alarms WHERE status = 'CLEARED')")"

# Raises two alarms on machine 1; $1 = end of the first one, $2 = code of the second one.
raise_twice() { owner "BEGIN;
  INSERT INTO equipment_events (id, equipment_id, event_id, event_type, payload_hash, occurred_at) VALUES
    (900001, 1, 'T-1', 'ALARM_RAISED', repeat('0', 64), now() - INTERVAL '1 hour'),
    (900002, 1, 'T-2', 'ALARM_RAISED', repeat('1', 64), now());
  INSERT INTO alarms (equipment_id, alarm_code_id, status, raised_event_id, raised_at, condition_ended_at)
    VALUES (1, 1, 'RAISED', 900001, now() - INTERVAL '1 hour', $1);
  INSERT INTO alarms (equipment_id, alarm_code_id, status, raised_event_id, raised_at) VALUES (1, $2, 'RAISED', 900002, now());
  SELECT 'both raised'; ROLLBACK" | grep -E 'both raised|uq_alarms' ; }
refused "same alarm raised again while still active" "uq_alarms_active_condition" "$(raise_twice NULL 1)"
equals "same alarm raised again after it ended" "both raised" "$(raise_twice "now() - INTERVAL '30 minutes'" 1)"
equals "different alarm while the first is active" "both raised" "$(raise_twice NULL 2)"

refused "final import status without a finish time" "import_batches_finished_when_final" "$(owner "BEGIN;
  INSERT INTO import_batches (file_name, file_sha256, import_type, status, submitted_by)
  VALUES ('x.csv', repeat('a', 64), 'MEASUREMENTS', 'FAILED', 2)")"
refused "more units passed than produced" "check constraint" "$(owner "BEGIN;
  UPDATE lot_equipment_runs SET units_passed = units_total + 1 WHERE id = 1")"

# $1 = number of the paragraph, $2 = how many numbers its vector has
add_chunk() { owner "BEGIN;
  INSERT INTO documents (id, file_name, file_sha256, chunk_count, uploaded_by) VALUES (900001, 'x.md', repeat('a', 64), 1, 1);
  INSERT INTO document_chunks (document_id, chunk_index, content, embedding)
    SELECT 900001, n, 'x', array_fill(1, ARRAY[$2])::vector FROM unnest(ARRAY[$1]) n;
  SELECT 'stored'; ROLLBACK" | grep -E 'stored|ERROR'; }
equals "document with two paragraphs" stored "$(add_chunk 1,2 768)"
refused "same paragraph number twice" "document_chunks_document_id_chunk_index_key" "$(add_chunk 1,1 768)"
refused "vector of the wrong size" "expected 768 dimensions" "$(add_chunk 1 767)"
refused "same document twice" "documents_file_sha256_key" "$(owner "BEGIN;
  INSERT INTO documents (file_name, file_sha256, chunk_count, uploaded_by)
  SELECT 'x.md', repeat('a', 64), 1, 1 FROM generate_series(1, 2)")"

echo "== two users upload the same file at the same time"
SHA="$(printf '%064d' 42)"
start_import() { # user id, seconds the transaction stays open
  app "BEGIN; INSERT INTO import_batches (file_name, file_sha256, import_type, status, submitted_by)
       VALUES ('race.csv', '$SHA', 'MEASUREMENTS', 'PROCESSING', $1); SELECT pg_sleep($2); COMMIT; SELECT 'started'"; }
first="$(mktemp)"
start_import 2 2 > "$first" & sleep 0.7
second="$(start_import 3 0)"; wait
equals "first upload starts" started "$(tail -1 "$first")"; rm -f "$first"
refused "simultaneous second upload" "uq_import_batches_active_file" "$second"
refused "later upload while still PROCESSING" "uq_import_batches_active_file" "$(start_import 3 0)"
app "UPDATE import_batches SET status = 'FAILED', finished_at = now() WHERE file_sha256 = '$SHA'" >/dev/null
equals "retry after FAILED" started "$(start_import 3 0 | tail -1)"
owner "DELETE FROM import_batches WHERE file_sha256 = '$SHA'" >/dev/null

echo "== backend PostgreSQL account"
equals "can read" 20 "$(app 'SELECT count(*) FROM equipment')"
refused "cannot drop a table" "must be owner" "$(app 'DROP TABLE alarms')"
refused "cannot create a table" "permission denied" "$(app 'CREATE TABLE public.x (id INT)')"
refused "cannot delete measurements" "permission denied" "$(app 'DELETE FROM measurements')"
refused "cannot change a role" "permission denied" "$(app "UPDATE users SET role = 'ADMIN'")"
refused "cannot edit audit_logs" "permission denied" "$(app "UPDATE audit_logs SET action = 'x'")"
refused "cannot delete audit_logs" "permission denied" "$(app 'DELETE FROM audit_logs')"
refused "cannot truncate audit_logs" "permission denied" "$(app 'TRUNCATE audit_logs')"
refused "cannot edit the question history" "permission denied" "$(app "UPDATE ai_queries SET question = 'x'")"
refused "cannot delete the question history" "permission denied" "$(app 'DELETE FROM ai_queries')"
refused "cannot edit a document" "permission denied" "$(app "UPDATE document_chunks SET content = 'x'")"
refused "cannot delete a document" "permission denied" "$(app 'DELETE FROM documents')"
equals "is not a superuser" f "$(app 'SELECT rolsuper FROM pg_roles WHERE rolname = current_user')"

echo "== AI PostgreSQL account"
equals "most alarms yesterday" CVD-02 "$(ai 'SELECT equipment_code FROM alarms WHERE raised_day = CURRENT_DATE - 1
  GROUP BY 1 ORDER BY count(*) DESC LIMIT 1' | tail -1)"
equals "readable tables and views" "ai.alarms ai.equipment ai.lot_runs ai.measurements ai.status_history" "$(owner "
  SELECT string_agg(n.nspname || '.' || c.relname, ' ' ORDER BY n.nspname, c.relname) FROM pg_class c
  JOIN pg_namespace n ON n.oid = c.relnamespace
  WHERE n.nspname NOT IN ('pg_catalog', 'information_schema', 'pg_toast') AND c.relkind IN ('r', 'v', 'm', 'p', 'f')
    AND has_schema_privilege('$AI_DB_USER', n.oid, 'USAGE') AND has_any_column_privilege('$AI_DB_USER', c.oid, 'SELECT')")"
equals "columns about people, notes or imports" 0 "$(owner "SELECT count(*) FROM information_schema.columns
  WHERE table_schema = 'ai' AND column_name ~ '(user|_by|note|import|password)'")"
refused "cannot read accounts" "permission denied" "$(ai 'SELECT * FROM public.users')"
refused "cannot read the audit log" "permission denied" "$(ai 'SELECT * FROM public.audit_logs')"
refused "cannot read documents" "permission denied" "$(ai 'SELECT * FROM public.document_chunks')"
refused "cannot write, even after switching read-only off" "permission denied" "$(ai "SET transaction_read_only = off;
  DELETE FROM public.alarms")"
refused "cannot create a temporary table" "permission denied" "$(ai "SET transaction_read_only = off;
  CREATE TEMP TABLE x (id INT)")"
refused "slow queries are stopped" "statement timeout" "$(ai 'SELECT pg_sleep(10)')"
equals "is not a superuser" f "$(ai 'SELECT rolsuper FROM pg_roles WHERE rolname = current_user')"

echo "== backend MongoDB account"
equals "can read" true "$(mongo 'db.raw_files.countDocuments() >= 0')"
refused "cannot delete import events" "not authorized" "$(mongo 'db.import_events.deleteMany({})')"
refused "cannot edit raw files" "not authorized" "$(mongo 'db.raw_files.updateMany({}, {$set: {x: 1}})')"
refused "cannot drop a collection" "not authorized" "$(mongo 'db.raw_files.drop()')"
exit $fail
