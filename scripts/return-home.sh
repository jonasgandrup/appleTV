#!/usr/bin/env bash
# Time Android bringing Atrium forward from system Settings without force-stopping the launcher.
set -euo pipefail

if [[ "$(adb get-state 2>/dev/null)" != device ]]; then
  echo "Connect a single authorized test TV with adb first." >&2
  exit 1
fi

start_activity() {
  local output
  output=$(adb shell am start -W "$@" | tr -d '\r')
  if ! grep -q '^Status: ok' <<< "$output"; then
    echo "$output" >&2
    return 1
  fi
  printf '%s\n' "$output"
}

home=app.lumen.launcher/.MainActivity
start_activity -n "$home" > /dev/null
sleep 3
for round in 1 2 3 4 5; do
  start_activity -a android.settings.SETTINGS > /dev/null
  sleep 2
  output=$(start_activity -n "$home")
  wait_ms=$(awk '$1 == "WaitTime:" && $2 ~ /^[0-9]+$/ { print $2 }' <<< "$output")
  state=$(awk '$1 == "LaunchState:" { print $2 }' <<< "$output")
  if [[ -z "$wait_ms" ]]; then
    echo "Missing Android WaitTime for return $round" >&2
    exit 1
  fi
  printf 'Return %d: %s ms (%s)\n' "$round" "$wait_ms" "${state:-unknown}"
  sleep 3
done
