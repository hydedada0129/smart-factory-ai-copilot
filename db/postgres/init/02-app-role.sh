#!/bin/bash
# Responsibility: create the least-privilege PostgreSQL account the backend uses.
# It can read and write rows but cannot change the schema, delete business data or alter audit_logs.
set -euo pipefail
: "${APP_DB_USER:?}" "${APP_DB_PASSWORD:?}"

psql -v ON_ERROR_STOP=1 -v app_user="$APP_DB_USER" -v app_password="$APP_DB_PASSWORD" -v db="$POSTGRES_DB" \
     --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
CREATE ROLE :"app_user" LOGIN PASSWORD :'app_password' NOSUPERUSER NOCREATEDB NOCREATEROLE;
REVOKE ALL ON DATABASE :"db" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"db" TO :"app_user";
GRANT USAGE ON SCHEMA public TO :"app_user";

GRANT SELECT ON ALL TABLES IN SCHEMA public TO :"app_user";
GRANT INSERT ON import_batches, import_rejections, equipment_events, equipment_status_history,
                alarms, measurements, production_lots, lot_equipment_runs, audit_logs, ai_queries,
                documents, document_chunks TO :"app_user";
GRANT UPDATE ON import_batches, alarms TO :"app_user";
GRANT UPDATE (password_hash, token_version) ON users TO :"app_user";
SQL
