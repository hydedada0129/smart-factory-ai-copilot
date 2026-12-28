#!/usr/bin/env bash
# Responsibility: create .env from .env.example and fill every empty value with a random secret.
# Never overwrites an existing .env.
set -euo pipefail
cd "$(dirname "$0")/.."
if [ -e .env ]; then echo ".env already exists; leaving it unchanged"; exit 0; fi

umask 077
while IFS= read -r line; do
  if [[ "$line" =~ ^[A-Z0-9_]+=$ ]]; then
    # Hex only, so the value is safe in URLs, YAML and shells.
    line="$line$(od -An -N32 -tx1 /dev/urandom | tr -d ' \n')"
  fi
  printf '%s\n' "$line"
done < .env.example > .env
echo "Created .env with random secrets. Demo logins:"
grep '^DEMO_' .env
