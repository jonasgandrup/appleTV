"""Flag substantial changes between release builds measured on the same virtual TV."""
import csv
import math
import os
from pathlib import Path
import statistics

from display_pacing import pacing
from tv_navigation import cold_start_ms, frame_times, fully_drawn_ms

# Require both a relative and an absolute change to limit emulator noise.
# These are review thresholds, not universal targets for real hardware.
LIMITS = {
    "First display": (0.15, 60),
    "Fully drawn signal": (0.15, 100),
    "Remote median": (0.10, 8),
    "Remote p95": (0.15, 12),
    "Frame gap p95": (0.10, 6),
    "Up to dock": (0.10, 8),
    "Down from dock": (0.10, 8),
    "Grid scroll": (0.10, 8),
}


def metrics(directory):
    launches = [(directory / f"launch-{i}.txt").read_text() for i in range(1, 6)]
    starts = [cold_start_ms(log) for log in launches]
    ready = [fully_drawn_ms("trial" + log, "trial") for log in launches]
    if not all(starts) or not all(ready):
        raise ValueError(f"{directory}: incomplete cold launch data")
    values = {"First display": starts, "Fully drawn signal": ready,
              "Remote median": [], "Remote p95": [], "Frame gap p95": []}
    for i, suffix in enumerate(("", "-2", "-3"), start=1):
        with (directory / f"navigation{suffix}.keys.csv").open() as stream:
            taps = [float(row["key_to_display_ms"]) for row in csv.DictReader(stream)]
        if len(taps) != 14 or not all(math.isfinite(x) and x > 0 for x in taps):
            raise ValueError(f"{directory}: incomplete remote trial {i}")
        values["Remote median"].append(statistics.median(taps))
        values["Remote p95"].append(statistics.quantiles(taps, n=20, method="inclusive")[18])
        with (directory / f"presented{suffix}.csv").open() as stream:
            timestamps = [int(row["presented_ns"]) for row in csv.DictReader(stream)]
        values["Frame gap p95"].append(pacing(timestamps)[3])
        for route, label in (("up", "Up to dock"), ("down", "Down from dock"), ("scroll", "Grid scroll")):
            times = list(frame_times((directory / f"{route}-{i}.txt").read_text()))
            if len(times) < 5:
                raise ValueError(f"{directory}: incomplete route {route}-{i}")
            values.setdefault(label, []).append(statistics.median(times))
    return {key: statistics.median(samples) for key, samples in values.items()}


def regressed(key, baseline, current):
    fraction, minimum = LIMITS[key]
    return current - baseline >= max(minimum, baseline * fraction)


def review(root):
    current = metrics(root / "candidate")
    lines = ["", "### Performance regression review", "",
             "Times in ms. Positive changes are slower. An alert requires both limits to be reached.", "",
             "| Reference | Metric | Reference ms | New ms | Change | Limits | Review |",
             "|---|---|---:|---:|---:|---:|---|"]
    for label in ("previous", "base"):
        if not (root / label).is_dir():
            continue
        reference = metrics(root / label)
        for key, (fraction, minimum) in LIMITS.items():
            a, b = reference[key], current[key]
            change = f"{b / a - 1:+.1%}"
            alert = regressed(key, a, b)
            if alert:
                print(f"::warning title=TV performance::{key} {change} vs {label} ({a:.1f} to {b:.1f} ms)")
            lines.append(f"| {label} | {key} | {a:.2f} | {b:.2f} | {change} | "
                         f"{fraction:.0%} and {minimum} ms | {'Check' if alert else 'OK'} |")
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    root = Path("tv-results")
    if (root / "base").is_dir():
        summary = review(root)
        (root / "regressions.md").write_text(summary)
        print(summary)
        if "GITHUB_STEP_SUMMARY" in os.environ:
            with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as out:
                out.write(summary)
