#!/usr/bin/env bash
# Responsibility: create .env from .env.example and fill every empty value with a random secret.
# An existing .env keeps all its values; only settings it does not have yet are added.
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
new=true
[ -e .env ] && new=false
$new || { [ -z "$(tail -c1 .env)" ] || echo >> .env; }

added=0
while IFS= read -r line; do
  if ! $new; then
    [[ "$line" =~ ^([A-Z0-9_]+)= ]] || continue
    grep -q "^${BASH_REMATCH[1]}=" .env && continue
    added=$((added + 1))
  fi
  if [[ "$line" =~ ^[A-Z0-9_]+=$ ]]; then
    # Hex only, so the value is safe in URLs, YAML and shells.
    line="$line$(od -An -N32 -tx1 /dev/urandom | tr -d ' \n')"
  fi
  printf '%s\n' "$line" >> .env
done < .env.example

if $new; then
  echo "Created .env with random secrets. Demo logins:"
  grep '^DEMO_' .env
else
  echo ".env already exists; added $added missing settings and changed nothing else"
fi
