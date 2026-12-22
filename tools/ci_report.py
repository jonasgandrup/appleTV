"""Post each build's measurements as annotations, readable from the run page or the checks API."""
import csv
import json
from pathlib import Path
import re
import statistics

from display_pacing import pacing
from tv_navigation import cold_start_ms, frame_times, fully_drawn_ms


def median(values):
    return round(statistics.median(values), 1) if values else None


def report(directory):
    """Whatever this build got as far as measuring. A partial run still reports what it has."""
    result = {}
    logs = [p.read_text() for p in sorted(directory.glob("launch-*.txt"))]
    result["first_display_ms"] = [t for t in map(cold_start_ms, logs) if t]
    result["fully_drawn_ms"] = [t for t in (fully_drawn_ms("trial" + log, "trial") for log in logs) if t]
    for name in ("content", "catalog", "posters", "slow", "boots"):
        path = directory / f"{name}.json"
        if path.exists():
            result[name] = json.loads(path.read_text())
    fps, gaps, keys = [], [], []
    for path in sorted(directory.glob("presented*.csv")):
        with path.open() as stream:
            _, rate, _, p95, _ = pacing([int(row["presented_ns"]) for row in csv.DictReader(stream)])
        fps.append(round(rate, 2))
        gaps.append(round(p95, 1))
    for path in sorted(directory.glob("navigation*.keys.csv")):
        with path.open() as stream:
            keys.append(round(statistics.median(float(r["key_to_display_ms"]) for r in csv.DictReader(stream)), 1))
    result.update(fps=fps, gap_p95_ms=gaps, key_to_display_ms=keys)
    result["frame_ms"] = {
        route: median([t for p in sorted(directory.glob(f"{route}-[0-9].txt")) for t in frame_times(p.read_text())])
        for route in ("dock", "down", "up", "scroll")}
    memory = directory / "memory.txt"
    if memory.exists() and (total := re.search(r"TOTAL PSS:\s+(\d+)", memory.read_text())):
        result["pss_mib"] = round(int(total[1]) / 1024, 1)
    crashes = directory / "crashes.txt"
    result["crashes"] = crashes.read_text().count("Process: app.lumen.launcher") if crashes.exists() else None
    return result


def escape(text):
    return text.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")


if __name__ == "__main__":
    for directory in sorted(Path("tv-results").glob("*/")):
        if (directory / "summary.md").exists():
            data = json.dumps(report(directory), separators=(",", ":"))
            print(f"::notice title=Measurements {directory.name}::{escape(data)}")
    screens = Path("tv-results/pacing.md")
    if screens.exists():
        _, _, table = screens.read_text().partition("### Settled screenshots")
        print(f"::notice title=Settled screenshots::{escape(table.strip())}")
