#!/usr/bin/env bash
# Responsibility: prove how the running containers are locked down: no root, no writable files, no unneeded
# secrets, networks or ports, and visitors who cannot fake their address. Adds one failed login to the audit log.
# Exits non-zero on any failure.
set -uo pipefail
cd "$(dirname "$0")/.."
set -a; . ./.env; set +a
web="http://localhost:${FRONTEND_PORT:-5173}"
fail=0
is() { if [ "$2" = "$3" ]; then echo "OK    $1"; else echo "FAIL  $1: expected '$2', got '$3'"; fail=1; fi; }
in_() { docker compose exec -T "$@" 2>&1; }

for s in frontend backend data-service; do
  is "$s does not run as root" yes "$([ "$(in_ "$s" id -u)" -gt 0 ] && echo yes)"
  is "$s cannot change its files" "yes" "$(in_ "$s" sh -c 'touch /probe 2>/dev/null || echo yes')"
  is "$s has no special rights" "0000000000000000" "$(in_ "$s" sh -c 'awk "/CapBnd/{print \$2}" /proc/1/status')"
  is "$s cannot gain rights" "1" "$(in_ "$s" sh -c 'awk "/NoNewPrivs/{print \$2}" /proc/1/status')"
done

is "backend has no owner password" 0 "$(in_ backend env | grep -cE "$POSTGRES_PASSWORD|$MONGO_ROOT_PASSWORD")"
is "web server and cleaning service have no secrets" 0 \
  "$( (in_ frontend env; in_ data-service env) | grep -cE 'PASSWORD|SECRET')"
is "images contain no .env" 0 "$(for s in frontend backend data-service; do in_ $s sh -c 'find / -xdev -name ".env*" -type f 2>/dev/null'; done | wc -l)"

reach() { in_ data-service /venv/bin/python -c "
import socket
try: socket.create_connection(('$1', $2), 3); print('reached')
except OSError: print('blocked')"; }
is "cleaning service answers itself (proves the probe works)" reached "$(reach 127.0.0.1 8000)"
is "cleaning service cannot reach PostgreSQL" blocked "$(reach postgres 5432)"
is "cleaning service cannot reach the internet" blocked "$(reach 1.1.1.1 443)"
from_web() { in_ frontend sh -c "nc -w 3 $1 $2 </dev/null >/dev/null 2>&1 && echo reached || echo blocked"; }
is "web server reaches the backend (proves the probe works)" reached "$(from_web backend 8080)"
is "web server cannot reach PostgreSQL" blocked "$(from_web postgres 5432)"
is "only the web page and the databases have ports, on this computer only" "127.0.0.1 127.0.0.1 127.0.0.1" \
  "$(docker compose ps -q | xargs docker inspect -f '{{range .NetworkSettings.Ports}}{{range .}}{{.HostIp}} {{end}}{{end}}' | xargs)"

headers="$(curl -si "$web/")"
is "page allows its own scripts only" 1 "$(grep -ci "^content-security-policy: default-src 'none'; script-src 'self';" <<<"$headers")"
is "web server hides its version" 0 "$(grep -ciE '^server: nginx/' <<<"$headers")"

name="probe-$RANDOM$RANDOM"
curl -s -o /dev/null "$web/api/auth/login" -H 'Content-Type: application/json' -H 'Cookie: __Host-XSRF-TOKEN=t' -H 'X-XSRF-TOKEN: t' \
  -H 'X-Forwarded-For: 6.6.6.6' -H 'Forwarded: for=6.6.6.6' -H 'X-Real-IP: 6.6.6.6' -d "{\"username\":\"$name\",\"password\":\"x\"}"
seen="$(docker compose exec -T postgres psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -tAc \
  "SELECT host(source_ip) FROM audit_logs ORDER BY id DESC LIMIT 1")"
web_ip="$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$(docker compose ps -q frontend)")"
is "address is a real one, not the faked one" yes "$([[ -n "$seen" && "$seen" != 6.6.6.6 && "$seen" != "$web_ip" ]] && echo yes || echo "$seen")"
exit $fail
