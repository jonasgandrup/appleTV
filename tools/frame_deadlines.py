"""Find the first observed deadline crossing per frame in Android gfxinfo dumps.

Run python3 tools/frame_deadlines.py capture*.txt on one or more
'dumpsys gfxinfo app.lumen.launcher framestats' captures after counter reset.
Durations are wall intervals. Android may adjust the Vsync timestamp and
deadline. The crossing is a location in the timeline, not a causal diagnosis.
"""
import argparse
from collections import Counter
from pathlib import Path
import statistics

from tv_navigation import frame_records

POINTS = ("IntendedVsync", "Vsync", "HandleInputStart", "AnimationStart",
          "PerformTraversalsStart", "DrawStart", "SyncQueued", "SyncStart",
          "IssueDrawCommandsStart", "SwapBuffers", "FrameCompleted")


def timeline(frame):
    """Preserve each frame's own deadline. Omit incomplete or unordered traces."""
    stamps = [frame.get(key, 0) for key in POINTS]
    deadline = frame.get("FrameDeadline", 0)
    if not 0 < stamps[0] < deadline < 2**63 - 1 or stamps[-1] >= 2**63 - 1:
        return None
    if any(b < a for a, b in zip(stamps, stamps[1:])):
        return None
    return {
        "budget_ms": (deadline - stamps[0]) / 1e6,
        "first_late": next((key for key, t in zip(POINTS, stamps) if t > deadline), None),
        "elapsed_ms": {key: (b - a) / 1e6 for key, a, b in zip(POINTS[1:], stamps, stamps[1:])},
    }


def completion_counts(frames):
    """Separate GPU fence and swap completion. Their intervals can overlap."""
    counts = dict(on_time=0, gpu_only=0, swap_only=0, both_late=0, unknown=0)
    for frame in frames:
        gpu = frame.get("GpuCompleted", 0)
        swap = frame.get("SwapBuffersCompleted", 0)
        deadline = frame.get("FrameDeadline", 0)
        # Some drivers return zero, a stale fence or an unknown timestamp.
        # Avoid inferring either component from FrameCompleted alone.
        if (timeline(frame) is None or min(gpu, swap) < frame["IssueDrawCommandsStart"]
                or swap < frame["SwapBuffers"] or max(gpu, swap) != frame["FrameCompleted"]):
            counts["unknown"] += 1
        elif gpu > deadline:
            counts["both_late" if swap > deadline else "gpu_only"] += 1
        else:
            counts["swap_only" if swap > deadline else "on_time"] += 1
    return counts


def report(rows):
    complete = [row for row in rows if row is not None]
    if not complete:
        return "No complete detailed frame timelines."
    counts = Counter(row["first_late"] for row in complete)
    lines = [f"Detailed timelines {len(complete)}/{len(rows)}, on time {counts[None]}",
             "Interval end             Median ms   First late   Late by then"]
    total = 0
    for key in POINTS[1:]:
        median = statistics.median(row["elapsed_ms"][key] for row in complete)
        total += counts[key]
        lines.append(f"{key:24} {median:9.2f} {counts[key]:12} {total:14}")
    return "\n".join(lines)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("captures", nargs="+", type=Path)
    args = parser.parse_args()
    frames = [f for path in args.captures for f in frame_records(path.read_text())]
    print(report([timeline(f) for f in frames]))
    print("Completion markers", completion_counts(frames))
