"""Measure Atrium frames presented by SurfaceFlinger during the continuous D-pad trace."""
import csv
from collections import defaultdict
import os
import re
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


# Android's injected key-down and key-up share an event timestamp. Only
# count an app frame that started after input arrived on the main thread.
REMOTE_QUERY = """
WITH inputs AS (
    SELECT cast(substr(s.name, instr(s.name,'eventTimeNano=')+14) AS int) AS key_ns,
           min(s.ts) AS delivered_ns, count(*) AS events
    FROM slice s JOIN thread_track ON thread_track.id = s.track_id
    JOIN thread USING (utid) JOIN process USING (upid)
    WHERE process.name='app.lumen.launcher' AND thread.is_main_thread
      AND s.name GLOB 'deliverInputEvent *eventTimeNano=*'
    GROUP BY key_ns
), presentations AS (
    SELECT app.ts AS started_ns, display.ts+display.dur AS presented_ns
    FROM actual_frame_timeline_slice app
    JOIN actual_frame_timeline_slice display USING (display_frame_token)
    WHERE display.layer_name IS NULL AND display.dur>0
      AND app.layer_name LIKE '%app.lumen.launcher/app.lumen.launcher.MainActivity%'
      AND app.present_type NOT LIKE '%Dropped%'
)
SELECT key_ns,delivered_ns,events,min(presented_ns) AS presented_ns
FROM inputs LEFT JOIN presentations ON started_ns >= delivered_ns
GROUP BY key_ns,delivered_ns,events ORDER BY key_ns
"""

def key_timings(rows):
    """Reject partial traces instead of dropping a slow event at the end."""
    samples = []
    for row in rows:
        try:
            sent, delivered, seen = (int(row[k]) for k in ("key_ns", "delivered_ns", "presented_ns"))
        except (ValueError, TypeError):
            return None
        if row["events"] != "2" or not 0 < sent <= delivered < seen:
            return None
        samples.append(((delivered - sent) / 1e6, (seen - delivered) / 1e6, (seen - sent) / 1e6))
    return samples if len(samples) == 14 else None


def remote_timing(processor, trace):
    data = subprocess.check_output(
        [processor, "query", "--format", "csv", trace, REMOTE_QUERY], text=True, timeout=60
    )
    samples = key_timings(csv.DictReader(data.splitlines()))
    if samples is None:
        return None
    with trace.with_suffix(".keys.csv").open("w", newline="") as output:
        writer = csv.writer(output)
        writer.writerow(["delivery_ms", "app_to_display_ms", "key_to_display_ms"])
        writer.writerows(samples)
    times = [s[2] for s in samples]
    return statistics.median(times), statistics.quantiles(times, n=20, method="inclusive")[18]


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


def render_work(processor, trace):
    """Count work submitted by HWUI, including draws the display later drops."""
    query = """
    SELECT s.name, count(*) AS calls, sum(s.dur) AS elapsed_ns
    FROM slice s JOIN thread_track ON thread_track.id = s.track_id
    JOIN thread USING (utid) JOIN process USING (upid)
    WHERE process.name = 'app.lumen.launcher' AND thread.name = 'RenderThread'
      AND s.dur > 0 AND s.ts >= trace_start() + 1000000000
      AND (s.name GLOB 'Drawing *' OR s.name GLOB 'glDraw* encode'
           OR s.name GLOB 'drawLayer *' OR s.name = 'rcCreateSyncKHR encode')
    GROUP BY s.name
    """
    data = subprocess.check_output(
        [processor, "query", "--format", "csv", trace, query], text=True, timeout=60
    )
    return render_cost(csv.DictReader(data.splitlines()))


def render_cost(rows):
    frames = calls = pixels = sync_ns = 0
    for row in rows:
        name, count = row["name"], int(row["calls"])
        if name.startswith("Drawing "):
            frames += count
        elif name.startswith("glDraw"):
            calls += count
        elif name == "rcCreateSyncKHR encode":
            sync_ns += int(row["elapsed_ns"])
        elif size := re.search(r"^drawLayer .* (\d+(?:\.\d+)?) x (\d+(?:\.\d+)?)$", name):
            pixels += count * float(size[1]) * float(size[2])
    # Different graphics backends may omit the emulator-specific trace events.
    if not frames or not calls or not sync_ns:
        return None
    return calls / frames, pixels / frames / 1000, sync_ns / 1e6 / frames


def refresh_cpu(processor, trace):
    """Include the IO and decode workers in the two-update trace."""
    query = """
    SELECT sum(sched.dur) AS running_ns,
           sum(CASE WHEN thread.name GLOB 'DefaultDispatch*' THEN sched.dur ELSE 0 END) AS workers_ns
    FROM sched JOIN thread USING (utid) JOIN process USING (upid)
    WHERE process.name = 'app.lumen.launcher' AND sched.dur > 0
    """
    data = subprocess.check_output(
        [processor, "query", "--format", "csv", trace, query], text=True, timeout=60
    )
    row = next(csv.DictReader(data.splitlines()))
    return int(row["running_ns"]) / 1e6, int(row["workers_ns"]) / 1e6


def compare_trials(trials):
    """Give each run equal weight, even if a faster run produced more frames."""
    if not trials.get("base") or len(trials["base"]) != len(trials.get("candidate", [])):
        return []
    lines = ["", "### Median across navigation traces", "",
             "Change is relative to base. Lower times and higher FPS are better.", "",
             "| Metric | Base | Candidate | Change |", "|---|---:|---:|---:|"]
    labels = ["FPS", "Median gap (ms)", "p95 gap (ms)", "UI (ms)", "RenderThread (ms)"]
    if all(len(t) == 7 for group in trials.values() for t in group):
        labels.extend(["Key to frame median (ms)", "Key to frame p95 (ms)"])
    for i, label in enumerate(labels):
        base, candidate = [statistics.median(t[i] for t in trials[key]) for key in ("base", "candidate")]
        change = f"{(candidate / base - 1) * 100:+.1f}%" if base else "n/a"
        lines.append(f"| {label} | {base:.2f} | {candidate:.2f} | {change} |")
    return lines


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
    work = ["", "### Rendering work per HWUI frame", "",
            "Includes unpresented frames. Layer area counts recorded texture dimensions, "
            "not actual pixels shaded. Sync is elapsed time inside the emulator graphics driver.", "",
            "| Build | GL draws | Layer area (kpx) | Sync (ms) |", "|---|---:|---:|---:|"]
    remote = ["", "### Injected remote input", "",
              "Delay to the first presented launcher frame started after key delivery. "
              "This includes queueing and excludes the physical remote. "
              "Only complete 14-key traces are compared.", "",
              "| Build | Median (ms) | p95 (ms) |", "|---|---:|---:|"]
    render_rows = []
    trials = defaultdict(list)
    traces = sorted(results.glob("*/navigation*.perfetto-trace"), key=lambda t: (t.parent, len(t.name), t.name))
    if not traces:
        raise ValueError("Missing navigation trace")
    for trace in traces:
        data = subprocess.check_output(
            [processor, "query", "--format", "csv", trace, QUERY], text=True, timeout=60
        )
        suffix = trace.stem.removeprefix("navigation")
        label = trace.parent.name + (suffix or "-1")
        (trace.parent / f"presented{suffix}.csv").write_text(data)
        values = [int(row["presented_ns"]) for row in csv.DictReader(data.splitlines())]
        count, fps, median, p95, worst = pacing(values)
        lines.append(f"| {label} | {count} | {fps:.1f} | {median:.1f} | {p95:.1f} | {worst:.1f} |")
        ui, renderer = cpu_cost(processor, trace, values[0], values[-1], count)
        cpu.append(f"| {label} | {ui:.2f} | {renderer:.2f} |")
        keys = remote_timing(processor, trace)
        if keys is None:
            remote.append(f"| {label} | incomplete | — |")
        else:
            remote.append(f"| {label} | {keys[0]:.2f} | {keys[1]:.2f} |")
        trials[trace.parent.name].append((fps, median, p95, ui, renderer) + (keys or ()))
        cost = render_work(processor, trace)
        if cost:
            draws, area, sync = cost
            render_rows.append(f"| {label} | {draws:.1f} | {area:.1f} | {sync:.2f} |")
    lines.extend(cpu)
    lines.extend(remote)
    lines.extend(compare_trials(trials))
    if render_rows:
        lines.extend(work + render_rows)
    updates = sorted(results.glob("*/refresh.perfetto-trace"))
    if updates:
        lines.extend(["", "### Playback updates", "",
                      "Scheduled launcher CPU in the 10 s trace, including unrelated work. "
                      "DefaultDispatcher runs the provider reads and decoding.", "",
                      "| Build | All threads (ms) | DefaultDispatcher (ms) |", "|---|---:|---:|"])
    for trace in updates:
        total, workers = refresh_cpu(processor, trace)
        lines.append(f"| {trace.parent.name} | {total:.1f} | {workers:.1f} |")
    lines.extend(compare_screens(results))
    summary = "\n".join(lines) + "\n"
    print(summary)
    (results / "pacing.md").write_text(summary)
    if "GITHUB_STEP_SUMMARY" in os.environ:
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as out:
            out.write(summary)


if __name__ == "__main__":
    main(sys.argv[1])
