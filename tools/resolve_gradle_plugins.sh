#!/usr/bin/env bash
set -euo pipefail

# Resolve plugins before starting an emulator. Never retry a build or a test.
log=$(mktemp)
trap 'rm -f "$log"' EXIT

for attempt in 1 2 3; do
  if ./gradlew --no-daemon --console=plain help 2>&1 | tee "$log"; then
    exit 0
  else
    status=$?
  fi
  if (( attempt == 3 )) || ! grep -Fq 'could not resolve plugin artifact' "$log"; then
    exit "$status"
  fi
  delay=$((attempt * 10))
  echo "Gradle could not resolve a plugin. Retrying in ${delay}s..." >&2
  sleep "$delay"
done
