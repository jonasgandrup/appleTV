"""Measure Atrium frames presented by SurfaceFlinger during the continuous D-pad trace."""
import csv
import os
from pathlib import Path
import statistics
import subprocess
import sys


# Match the app surface to the display frame that carried it. Collapse multiple
# buffers presented together. The trace starts with one second without input.
QUERY = """
SELECT DISTINCT display.ts + display.dur AS presented_ns
FROM actual_frame_timeline_slice AS display
JOIN actual_frame_timeline_slice AS app USING (display_frame_token)
WHERE display.layer_name IS NULL AND display.dur > 0
  AND app.layer_name LIKE '%app.lumen.launcher/app.lumen.launcher.MainActivity%'
  AND app.ts >= trace_start() + 1000000000
  AND app.present_type NOT LIKE '%Dropped%'
ORDER BY presented_ns
"""


def pacing(timestamps):
    gaps = [(b - a) / 1e6 for a, b in zip(timestamps, timestamps[1:])]
    if len(gaps) < 2 or min(gaps) <= 0:
        raise ValueError("Expected distinct increasing presentation timestamps")
    return (len(gaps), 1000 / statistics.mean(gaps), statistics.median(gaps),
            statistics.quantiles(gaps, n=20, method="inclusive")[18], max(gaps))


def cpu_cost(processor, trace, start, end, intervals):
    """Time scheduled on CPU during exactly the measured presentation window."""
    query = f"""
    SELECT CASE WHEN thread.is_main_thread THEN 'ui' ELSE 'renderer' END AS role,
           sum(min(sched.ts + sched.dur, {end}) - max(sched.ts, {start})) AS running_ns
    FROM sched JOIN thread USING (utid) JOIN process USING (upid)
    WHERE process.name = 'app.lumen.launcher'
      AND (thread.is_main_thread OR thread.name = 'RenderThread')
      AND sched.dur > 0 AND sched.ts < {end} AND sched.ts + sched.dur > {start}
    GROUP BY role
    """
    data = subprocess.check_output(
        [processor, "query", "--format", "csv", trace, query], text=True, timeout=60
    )
    cost = {row["role"]: int(row["running_ns"]) / 1e6 / intervals
            for row in csv.DictReader(data.splitlines())}
    return cost["ui"], cost["renderer"]


def compare_screens(results):
    # Exclude Home's clock and any live recommendations from exact PNG checks.
    if not (results / "base").is_dir():
        return []
    lines = ["", "### Settled screenshots", "", "| Screen | Same PNG as base |", "|---|---|"]
    for name in ("below", "grid", "return-0", "return-1"):
        base = (results / "base" / f"{name}.png").read_bytes()
        candidate = (results / "candidate" / f"{name}.png").read_bytes()
        status = "Yes" if base and base == candidate else "Review artifact"
        lines.append(f"| {name} | {status} |")
    return lines


def main(processor):
    results = Path("tv-results")
    lines = [
        "### Display pacing during rapid navigation",
        "Android TV emulator using software graphics. Includes pauses between presses "
        "from the first to last presented app frame. These figures apply only to this run.",
        "",
        "| Build | Intervals | FPS | Median gap (ms) | p95 gap (ms) | Worst gap (ms) |",
        "|---|---:|---:|---:|---:|---:|",
    ]
    cpu = ["", "### CPU time per presentation interval", "",
           "Average scheduled time in milliseconds over the same window. "
           "Threads can overlap. Renderer time includes the emulator graphics driver.", "",
           "| Build | UI thread | RenderThread |", "|---|---:|---:|"]
    traces = sorted(results.glob("*/navigation.perfetto-trace"))
    if not traces:
        raise ValueError("Missing navigation trace")
    for trace in traces:
        data = subprocess.check_output(
            [processor, "query", "--format", "csv", trace, QUERY], text=True, timeout=60
        )
        (trace.parent / "presented.csv").write_text(data)
        values = [int(row["presented_ns"]) for row in csv.DictReader(data.splitlines())]
        count, fps, median, p95, worst = pacing(values)
        lines.append(f"| {trace.parent.name} | {count} | {fps:.1f} | {median:.1f} | {p95:.1f} | {worst:.1f} |")
        ui, renderer = cpu_cost(processor, trace, values[0], values[-1], count)
        cpu.append(f"| {trace.parent.name} | {ui:.2f} | {renderer:.2f} |")
    lines.extend(cpu)
    lines.extend(compare_screens(results))
    summary = "\n".join(lines) + "\n"
    print(summary)
    (results / "pacing.md").write_text(summary)
    if "GITHUB_STEP_SUMMARY" in os.environ:
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as out:
            out.write(summary)


if __name__ == "__main__":
    main(sys.argv[1])
