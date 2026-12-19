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
    for trace in sorted(results.glob("*/navigation.perfetto-trace")):
        data = subprocess.check_output(
            [processor, "query", "--format", "csv", trace, QUERY], text=True, timeout=60
        )
        (trace.parent / "presented.csv").write_text(data)
        values = [int(row["presented_ns"]) for row in csv.DictReader(data.splitlines())]
        count, fps, median, p95, worst = pacing(values)
        lines.append(f"| {trace.parent.name} | {count} | {fps:.1f} | {median:.1f} | {p95:.1f} | {worst:.1f} |")
    summary = "\n".join(lines) + "\n"
    print(summary)
    (results / "pacing.md").write_text(summary)
    if "GITHUB_STEP_SUMMARY" in os.environ:
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as out:
            out.write(summary)


if __name__ == "__main__":
    main(sys.argv[1])
