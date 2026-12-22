"""Measure four remote moves from the dock using Android display presentation times.

From the first dock tile with Continue Watching visible, run
    python3 tools/measure_vertical.py SERIAL
Add --dock to isolate a Down followed immediately by the return to the dock.
Requires adb on PATH and a Chromecast with SurfaceFlinger latency reporting.
Resets Atrium frame counters and sends direction keys. Leave the remote alone during the test.
"""
import argparse
import json
from pathlib import Path
import shlex
import statistics
import subprocess

APP = "app.lumen.launcher"
LAYER = APP + "/" + APP + ".MainActivity#"
MOVES = ("Dock to Continue", "Continue to grid", "Grid to Continue", "Continue to dock")


def shell(serial, command):
    return subprocess.check_output(
        ["adb", "-s", serial, "shell", command], text=True, timeout=25
    )


def measure(serial, dock=False):
    if APP not in shell(serial, "dumpsys window displays | grep mCurrentFocus"):
        raise SystemExit("Open Atrium and focus the first dock tile.")
    layers = shell(serial, "dumpsys SurfaceFlinger --list").splitlines()
    matches = [line for line in layers if line.startswith(LAYER)]
    if len(matches) != 1:
        raise SystemExit("Expected one visible Atrium surface. Close overlays and retry.")
    latency = "dumpsys SurfaceFlinger --latency " + shlex.quote(matches[0])
    # A SurfaceFlinger buffer only holds 127 frames. Read each pair separately.
    result = []
    pairs = ((20, 19),) if dock else ((20, 20), (19, 19))
    for first, second in pairs:
        output = shell(serial, f"""dumpsys gfxinfo {APP} reset >/dev/null
            sleep 0.3
            for key in {first} {second}; do input keyevent $key; sleep 0.95; done
            sleep 0.3
            dumpsys gfxinfo {APP} | grep 'Stats since:' | head -1
            {latency}""")
        result.extend(intervals(output))
    return result


def intervals(output):
    lines = output.strip().splitlines()
    if not lines or not lines[0].startswith("Stats since:"):
        raise SystemExit("No Android frame statistics available.")
    start = int(lines[0].split()[2].removesuffix("ns"))
    # SurfaceFlinger reports desired, actual and ready times. Ignore pending fences.
    times = [int(row.split()[1]) for row in lines[2:] if len(row.split()) == 3]
    times = [t for t in times if start < t < 2**63 - 1]
    if any(b <= a for a, b in zip(times, times[1:])):
        raise SystemExit("Unordered SurfaceFlinger timestamps. Retry the pass.")
    groups = []
    for t in times:
        if not groups or t - groups[-1][-1] > 260_000_000:
            groups.append([])
        groups[-1].append(t)
    groups = [g for g in groups if len(g) >= 3]
    if len(groups) != 2 or len(times) >= 127:
        raise SystemExit("Could not isolate two movements. Check focus and retry.")
    return [[(b - a) / 1e6 for a, b in zip(g, g[1:])] for g in groups]


def move_record(durations, refresh_ms):
    """Keep gap positions within the move so early stutters stay visible."""
    return {
        "gaps_ms": durations,
        "late_intervals": [i for i, dt in enumerate(durations, 1) if dt > 1.5 * refresh_ms],
    }


def report(name, durations, refresh_ms):
    # Count gaps, not just average fps. A long pause and several short misses
    # can have the same average. Allow for timestamp jitter around each vsync.
    late = sum(duration > 1.5 * refresh_ms for duration in durations)
    fps = 1000 / statistics.mean(durations)
    p95 = statistics.quantiles(durations, n=20, method="inclusive")[18]
    print(f"{name:22} {fps:5.1f} fps   p95 {p95:5.1f} ms   "
          f"worst {max(durations):5.1f} ms   late {late}/{len(durations)}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="Device identifier from adb devices")
    parser.add_argument("--dock", action="store_true", help="Repeat the dock and Continue Watching pair only")
    parser.add_argument("--runs", type=int, default=3, help="Number of passes (default 3)")
    parser.add_argument("--warm-up", action="store_true", help="Run a separate unscored pass first")
    parser.add_argument("--json", type=Path, help="Save pass timings and one-based late interval numbers")
    args = parser.parse_args()
    if args.runs < 1:
        parser.error("--runs must be positive")
    period = shell(args.serial, "dumpsys SurfaceFlinger --latency | head -1").strip()
    if not period.isdigit() or int(period) == 0:
        raise SystemExit("No display refresh period available.")
    refresh_ms = int(period) / 1e6
    print(f"Display {1000 / refresh_ms:.2f} Hz ({refresh_ms:.2f} ms per refresh)")
    moves = (MOVES[0], MOVES[-1]) if args.dock else MOVES
    warm_up = measure(args.serial, args.dock) if args.warm_up else None
    runs = [measure(args.serial, args.dock) for _ in range(args.runs)]
    if args.json:
        def record(run):
            return {name: move_record(gaps, refresh_ms) for name, gaps in zip(moves, run)}
        args.json.write_text(json.dumps({
            "refresh_ns": int(period),
            "warm_up": record(warm_up) if warm_up else None,
            "passes": [record(run) for run in runs],
        }, indent=2) + "\n")
    for i, name in enumerate(moves):
        report(name, [dt for run in runs for dt in run[i]], refresh_ms)
    report("All moves", [dt for run in runs for group in run for dt in group], refresh_ms)
