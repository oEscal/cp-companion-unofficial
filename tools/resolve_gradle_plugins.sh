#!/usr/bin/env bash
set -euo pipefail

# Resolve plugins before starting an emulator. Never retry a build or a test.
log=$(mktemp)
trap 'rm -f "$log"' EXIT

for attempt in 1 2 3; do
  args=(--no-daemon --console=plain)
  if (( attempt > 1 )); then
    args+=(--refresh-dependencies)
  fi
  if (( attempt == 3 )); then
    args+=(--info)
  fi
  if ./gradlew "${args[@]}" help 2>&1 | tee "$log"; then
    # Keep the working repository order for the actual build on this runner.
    if [[ ${CP_USE_CENTRAL_MIRROR:-} == true && -n ${GITHUB_ENV:-} ]]; then
      echo 'CP_USE_CENTRAL_MIRROR=true' >> "$GITHUB_ENV"
    fi
    exit 0
  else
    status=$?
  fi
  if (( attempt == 3 )) || ! grep -Fq 'could not resolve plugin artifact' "$log"; then
    exit "$status"
  fi
  export CP_USE_CENTRAL_MIRROR=true
  delay=$((attempt * 10))
  echo "Retrying plugin resolution in ${delay}s with Google's Maven Central mirror and refreshed metadata." >&2
  sleep "$delay"
done
