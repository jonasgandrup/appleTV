#!/usr/bin/env bash
# Measures how smoothly Atrium's home screen moves on the TV, the same way every time, so two builds
# can be compared: it presses the same keys at the same pace and reads Android's own frame counts.
#
#   scripts/jank.sh [rounds]          Walks the home screen [rounds] times (default 3) and sums up each.
#   scripts/jank.sh --as-installed 5  Leaves Android compilation alone and runs five rounds.
#   scripts/jank.sh --by-hand         Counts frames while you use the TV yourself, until you press Enter.
#   scripts/jank.sh --parse FILE      Sums up a saved `adb shell dumpsys gfxinfo app.lumen.launcher`.
#
# Needs adb connected to the TV (see docs/INSTALL.md) and Atrium installed. Compare builds on the same
# TV, with nothing playing: the numbers are for telling two builds apart, not absolute. Each key press
# starts a small program on the TV, which costs the same in every run.
set -euo pipefail

PKG=app.lumen.launcher
# Pauses between key presses, in seconds: gliding along a row, and moving as someone watching would.
FAST=0.12
STEADY=0.5

# One line from dumpsys gfxinfo: frames drawn, the share of them janky, and how long frames took.
summarize() {
  awk '
    /Total frames rendered:/ && frames == "" { frames = $NF }
    $1 == "Janky" && $2 == "frames:" && janky == "" { janky = $3; pct = $4; gsub(/[()]/, "", pct) }
    $1 == "50th" && $2 == "percentile:" && p50 == "" { p50 = $3 }
    $1 == "90th" && $2 == "percentile:" && p90 == "" { p90 = $3 }
    $1 == "99th" && $2 == "percentile:" && p99 == "" { p99 = $3 }
    /Number Slow UI thread:/ && slow == "" { slow = $NF }
    END {
      if (frames == "" || frames == 0) { print "no frames counted: was Atrium on screen?"; exit 1 }
      printf "%5d frames  %4d janky (%6s)  50%%: %5s  90%%: %5s  99%%: %5s  slow UI thread: %s\n", frames, janky, pct, p50, p90, p99, slow
    }'
}

if [[ "${1:-}" == "--parse" ]]; then
  summarize < "${2:?name a file saved from dumpsys gfxinfo}"
  exit
fi

if [[ "$(adb get-state 2>/dev/null)" != "device" ]]; then
  echo "No TV connected over adb. See 'Install on the Chromecast over Wi-Fi' in docs/INSTALL.md." >&2
  exit 1
fi

echo "Build on the TV: $(adb shell dumpsys package "$PKG" | awk -F= '/versionName=/ { if (!seen++) print $2 }')"

# Keep the existing fully compiled comparison by default. To test normal installs, avoid overriding
# the device's current compilation state, which may include the app's Baseline Profile.
if [[ "${1:-}" == "--as-installed" ]]; then
  shift
  echo "Compilation left as installed"
else
  adb shell cmd package compile -m speed -f "$PKG" > /dev/null
fi

# Brought to the front, and given time to read its rows, so their pictures are in place before counting.
# Not force-stopped: that would also stop the Home Button service until it's turned on again.
adb shell am start -W -n "$PKG/.MainActivity" > /dev/null
sleep 8

if [[ "${1:-}" == "--by-hand" ]]; then
  adb shell dumpsys gfxinfo "$PKG" reset > /dev/null
  read -r -p "Counting frames. Use the TV, then press Enter here. "
  adb shell dumpsys gfxinfo "$PKG" | summarize
  exit
fi

ROUNDS=${1:-3}

# keys PAUSE COUNT:KEY... presses each key COUNT times, pausing after each press. The whole sequence runs
# on the TV in one go, so adb's round trips don't set the pace.
keys() {
  local pause=$1 script="" step count key
  shift
  for step in "$@"; do
    count=${step%%:*}
    key=${step#*:}
    for ((i = 0; i < count; i++)); do script+="input keyevent KEYCODE_$key; sleep $pause; "; done
  done
  adb shell "$script"
}

walk() {
  # Along the top row and back: the stage turns to each app passed, gliding and then at rest.
  keys "$FAST" 8:DPAD_RIGHT 8:DPAD_LEFT
  keys "$STEADY" 4:DPAD_RIGHT 4:DPAD_LEFT
  # Down into Continue Watching and along it, then into the grid of apps and down through it.
  keys "$STEADY" 1:DPAD_DOWN
  keys "$FAST" 6:DPAD_RIGHT 6:DPAD_LEFT
  keys "$STEADY" 4:DPAD_DOWN 3:DPAD_RIGHT
  # Back up to the top row, where the stage comes back.
  keys "$STEADY" 6:DPAD_UP
  sleep 1
}

echo "Warming up (not counted)..."
walk

for ((round = 1; round <= ROUNDS; round++)); do
  adb shell dumpsys gfxinfo "$PKG" reset > /dev/null
  walk
  printf 'Round %d: ' "$round"
  adb shell dumpsys gfxinfo "$PKG" | summarize
done
