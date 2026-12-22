"""Measure dock navigation with Atrium open.

Start on the first dock tile with at least three apps. Do not touch the remote
until the last pass finishes. This resets only Atrium's graphics counters.
"""
import argparse
import json
import re
import shlex
import statistics
import time
from pathlib import Path

from frame_deadlines import report as report_deadlines, timeline
from measure_vertical import APP, LAYER, report, shell
from tv_navigation import frame_records


def frame_stages(frame):
    """Elapsed wall time, including stalls. Android may omit some timestamps."""
    points = ("IntendedVsync", "HandleInputStart", "SyncQueued", "SyncStart", "FrameCompleted")
    stamps = [frame.get(key, 0) for key in points]
    if any(b < a for a, b in zip(stamps, stamps[1:])):
        return None
    labels = ("before_input", "ui", "sync_wait", "render_to_completion")
    return {key: (end - start) / 1e6 for key, start, end in zip(labels, stamps, stamps[1:])}


def deadline_counts(records):
    """Where was each frame relative to its own Android deadline? Counts are cumulative."""
    known = before_input = before_render = 0
    for frame in records:
        deadline = frame.get("FrameDeadline", 0)
        if not frame["IntendedVsync"] < deadline < 2**63 - 1 or frame_stages(frame) is None:
            continue
        known += 1
        before_input += frame["HandleInputStart"] > deadline
        before_render += frame["SyncQueued"] > deadline
    return dict(known=known, late_at_input=before_input, late_at_sync_queue=before_render)


def display_gaps(start, latency):
    # The first line is the refresh period. Keep long gaps during reversals,
    # but never bridge the idle time between two separate passes.
    stamps = [int(row.split()[1]) for row in latency.strip().splitlines()[1:] if len(row.split()) == 3]
    stamps = [t for t in stamps if start < t < 2**63 - 1]
    if not 5 < len(stamps) < 127 or any(b <= a for a, b in zip(stamps, stamps[1:])):
        raise ValueError("Incomplete or invalid SurfaceFlinger history")
    return [(b - a) / 1e6 for a, b in zip(stamps, stamps[1:])]


def check_focus(serial):
    if APP not in shell(serial, "dumpsys window displays | grep mCurrentFocus"):
        raise SystemExit("Open Atrium and focus the first dock tile.")


def burst(serial, vertical=False):
    # One shell command removes most of the process startup gaps on a
    # software emulator. Keep the four-tap hardware history separate.
    keys = " 20 20 19 19" if vertical else " 22 22 21 21"
    shell(serial, "cmd input keyevent" + keys * 3)
    time.sleep(3)


def measure(serial, rapid=False, vertical=False, *, continuous=False):
    check_focus(serial)
    layers = shell(serial, "dumpsys SurfaceFlinger --list").splitlines()
    matches = [line for line in layers if line.startswith(LAYER)]
    if len(matches) != 1:
        raise SystemExit("Expected one visible Atrium surface.")
    if rapid or vertical:
        shell(serial, f"dumpsys gfxinfo {APP} reset >/dev/null")
        burst(serial, vertical)
        output = shell(serial, f"""dumpsys SurfaceFlinger --latency {shlex.quote(matches[0])}
            echo FRAMESTATS
            dumpsys gfxinfo {APP} framestats""")
        latency, dump = output.split("FRAMESTATS\n")
    else:
        # Keep the same four hardware taps. A shorter pause starts the next
        # move before the backdrop settles, without filtering any long gaps.
        pause = "0.10" if continuous else "0.26"
        output = shell(serial, f"""dumpsys gfxinfo {APP} reset >/dev/null
            sleep 0.3
            for key in 22 22 21 21; do input keyevent $key; sleep {pause}; done
            sleep 0.9
            dumpsys gfxinfo {APP} framestats
            echo SURFACE
            dumpsys SurfaceFlinger --latency {shlex.quote(matches[0])}""")
        dump, latency = output.split("SURFACE\n")
    check_focus(serial)
    start = int(re.search(r"Stats since: (\d+)ns", dump)[1])
    jank = int(re.search(r"Janky frames: (\d+)", dump)[1])
    count = int(re.search(r"Total frames rendered: (\d+)", dump)[1])
    records = list(frame_records(dump))
    frames = [(row["FrameCompleted"] - row["IntendedVsync"]) / 1e6 for row in records]
    # Preserve the pairing with hwui_ms even on drivers with missing columns.
    stages = [frame_stages(row) for row in records]
    if count < 6 or len(frames) < 6:
        raise SystemExit("Insufficient Atrium frames. Check focus and retry.")
    deadlines = deadline_counts(records)
    deadlines["timeline"] = [timeline(row) for row in records]
    return display_gaps(start, latency), jank, count, frames, stages, deadlines


def pass_record(gaps, missed, count, frames, stages, deadlines):
    # Preserve separate runs. Long stalls belong in pooled FPS, while the
    # median pass rate describes how repeatable the result was.
    return {
        "fps": 1000 / statistics.mean(gaps),
        "presentation_gaps_ms": gaps,
        "janky_frames": missed,
        "rendered_frames": count,
        "hwui_ms": frames,
        "stages_ms": stages,
        "deadlines": deadlines,
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="Device identifier from adb devices")
    parser.add_argument("--runs", type=int, default=4)
    rapid = parser.add_mutually_exclusive_group()
    rapid.add_argument("--continuous", action="store_true",
                       help="Warm up once, then use 100 ms pauses between the four hardware taps")
    rapid.add_argument("--rapid", action="store_true",
                       help="Warm up once, then send twelve horizontal taps per pass in a single command")
    rapid.add_argument("--rapid-vertical", action="store_true",
                       help="On a slow emulator with Continue Watching visible, repeat Down Down Up Up three times")
    parser.add_argument("--json", type=Path, help="Save per-pass timings without the device identifier")
    args = parser.parse_args()
    if args.runs < 1:
        parser.error("--runs must be positive")
    period = int(shell(args.serial, "dumpsys SurfaceFlinger --latency | head -1"))
    if period <= 0:
        raise SystemExit("No display refresh period available.")
    if args.rapid or args.rapid_vertical:
        check_focus(args.serial)
        burst(args.serial, args.rapid_vertical)
    if args.continuous:
        measure(args.serial, continuous=True)
    passes = [measure(args.serial, args.rapid, args.rapid_vertical, continuous=args.continuous)
              for _ in range(args.runs)]
    label = "Rapid vertical" if args.rapid_vertical else "Rapid horizontal" if args.rapid else "Horizontal"
    if args.continuous:
        label = "Continuous horizontal"
    report(label, [gap for gaps, *_ in passes for gap in gaps], period / 1e6)
    records = [pass_record(*row) for row in passes]
    if args.json:
        args.json.write_text(json.dumps({
            "refresh_ns": period, "rapid": args.rapid or args.rapid_vertical,
            "vertical": args.rapid_vertical, "continuous": args.continuous, "passes": records,
        }, indent=2) + "\n")
    print(f"Median pass {statistics.median(row['fps'] for row in records):.2f} fps")
    missed = sum(row[1] for row in passes)
    total = sum(row[2] for row in passes)
    times = [ms for row in passes for ms in row[3]]
    p95 = statistics.quantiles(times, n=20, method="inclusive")[18]
    print(f"Android jank {missed}/{total} ({100 * missed / total:.1f}%)   render p95 {p95:.1f} ms")
    stages = [stage for row in records for stage in row["stages_ms"] if stage is not None]
    if stages:
        print(f"Median intervals ({len(stages)}/{len(times)} complete timelines)")
        for key in stages[0]:
            print(f"  {key:22} {statistics.median(s[key] for s in stages):6.1f} ms")
    known = sum(row["deadlines"]["known"] for row in records)
    if known:
        at_input = sum(row["deadlines"]["late_at_input"] for row in records)
        queued = sum(row["deadlines"]["late_at_sync_queue"] for row in records)
        print(f"Already late at input {at_input}/{known}, by render queue {queued}/{known}")
    print(report_deadlines([row for p in records for row in p["deadlines"]["timeline"]]))
