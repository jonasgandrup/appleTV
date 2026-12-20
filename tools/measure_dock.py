"""Measure four horizontal moves on a real TV with Atrium open.

Start on the first dock tile with at least three apps. Do not touch the remote
until the last pass finishes. This resets only Atrium's graphics counters.
"""
import argparse
import re
import shlex
import statistics
import time

from measure_vertical import APP, LAYER, report, shell
from tv_navigation import frame_times


def display_gaps(start, latency):
    # The first line is the refresh period. Keep long gaps during reversals,
    # but never bridge the idle time between two separate passes.
    stamps = [int(row.split()[1]) for row in latency.strip().splitlines()[1:] if len(row.split()) == 3]
    stamps = [t for t in stamps if start < t < 2**63 - 1]
    if not 5 < len(stamps) < 127 or any(b <= a for a, b in zip(stamps, stamps[1:])):
        raise ValueError("Incomplete or invalid SurfaceFlinger history")
    return [(b - a) / 1e6 for a, b in zip(stamps, stamps[1:])]


def check_focus(serial):
    if APP not in shell(serial, "dumpsys window | grep mCurrentFocus"):
        raise SystemExit("Open Atrium and focus the first dock tile.")


def burst(serial):
    # One shell command removes most of the process startup gaps on a
    # software emulator. Keep the four-tap hardware history separate.
    shell(serial, "cmd input keyevent" + " 22 22 21 21" * 3)
    time.sleep(3)


def measure(serial, rapid=False):
    check_focus(serial)
    layers = shell(serial, "dumpsys SurfaceFlinger --list").splitlines()
    matches = [line for line in layers if line.startswith(LAYER)]
    if len(matches) != 1:
        raise SystemExit("Expected one visible Atrium surface.")
    if rapid:
        shell(serial, f"dumpsys gfxinfo {APP} reset >/dev/null")
        burst(serial)
        output = shell(serial, f"""dumpsys SurfaceFlinger --latency {shlex.quote(matches[0])}
            echo FRAMESTATS
            dumpsys gfxinfo {APP} framestats""")
        latency, dump = output.split("FRAMESTATS\n")
    else:
        output = shell(serial, f"""dumpsys gfxinfo {APP} reset >/dev/null
            sleep 0.3
            for key in 22 22 21 21; do input keyevent $key; sleep 0.26; done
            sleep 0.9
            dumpsys gfxinfo {APP} framestats
            echo SURFACE
            dumpsys SurfaceFlinger --latency {shlex.quote(matches[0])}""")
        dump, latency = output.split("SURFACE\n")
    check_focus(serial)
    start = int(re.search(r"Stats since: (\d+)ns", dump)[1])
    jank = int(re.search(r"Janky frames: (\d+)", dump)[1])
    count = int(re.search(r"Total frames rendered: (\d+)", dump)[1])
    frames = list(frame_times(dump))
    if count < 6 or len(frames) < 6:
        raise SystemExit("Insufficient Atrium frames. Check focus and retry.")
    return display_gaps(start, latency), jank, count, frames


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="Device identifier from adb devices")
    parser.add_argument("--runs", type=int, default=4)
    parser.add_argument("--rapid", action="store_true",
                        help="Warm up once, then send twelve taps per pass in a single command")
    args = parser.parse_args()
    if args.runs < 1:
        parser.error("--runs must be positive")
    period = int(shell(args.serial, "dumpsys SurfaceFlinger --latency | head -1"))
    if period <= 0:
        raise SystemExit("No display refresh period available.")
    if args.rapid:
        check_focus(args.serial)
        burst(args.serial)
    passes = [measure(args.serial, args.rapid) for _ in range(args.runs)]
    report("Rapid horizontal" if args.rapid else "Horizontal", [gap for gaps, *_ in passes for gap in gaps], period / 1e6)
    missed = sum(row[1] for row in passes)
    total = sum(row[2] for row in passes)
    times = [ms for row in passes for ms in row[3]]
    p95 = statistics.quantiles(times, n=20, method="inclusive")[18]
    print(f"Android jank {missed}/{total} ({100 * missed / total:.1f}%)   render p95 {p95:.1f} ms")
