"""Exercise a release build on a disposable Android TV emulator."""
import csv
import os
from pathlib import Path
import statistics
import subprocess
import time

APP = "app.lumen.launcher"
OUT = Path("tv-results")


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=90)


def shell(command):
    return adb("shell", command).decode().strip()


def frame_times(dump):
    """HWUI frame completion times in ms. Exclude flagged and unfinished frames."""
    header = None
    for row in csv.reader(dump.splitlines()):
        if row and row[0] == "Flags":
            header = row
        elif header and row and row[0] == "0":
            fields = dict(zip(header, row))
            start = int(fields["IntendedVsync"])
            end = int(fields["FrameCompleted"])
            if 0 < start < end < 2**63 - 1:
                yield (end - start) / 1e6


def check_focus():
    focus = shell("dumpsys window | grep mCurrentFocus")
    if APP not in focus:
        raise RuntimeError(f"Atrium lost focus: {focus}")


def exercise(name, keys):
    check_focus()
    shell(f"dumpsys gfxinfo {APP} reset")
    shell(f"for key in {keys}; do input keyevent $key; sleep 0.35; done; sleep 1")
    check_focus()
    dump = shell(f"dumpsys gfxinfo {APP} framestats")
    (OUT / f"{name}.txt").write_text(dump)
    times = list(frame_times(dump))
    if len(times) < 10:
        raise RuntimeError(f"{name}: insufficient animation frames ({len(times)})")
    p95 = statistics.quantiles(times, n=20, method="inclusive")[18]
    slow = sum(t > 1000 / 60 for t in times)
    line = f"| {name} | {len(times)} | {statistics.median(times):.1f} | {p95:.1f} | {max(times):.1f} | {slow} |"
    print(line)
    with (OUT / "summary.md").open("a") as summary:
        print(line, file=summary)


def main():
    if shell("getprop ro.kernel.qemu") != "1":
        raise RuntimeError("Run only on a disposable emulator")
    OUT.mkdir(exist_ok=True)
    (OUT / "summary.md").write_text(
        "### Android TV emulator · HWUI frame duration (ms)\n"
        "Recent frames per scenario, including CPU and GPU work. These are not display FPS.\n\n"
        "| Scenario | Frames | Median | p95 | Worst | Over 16.67 ms |\n"
        "|---|---:|---:|---:|---:|---:|\n"
    )
    try:
        print(adb("install", "-r", "-g", "app/build/outputs/apk/release/app-release.apk").decode())
        print(shell(f"am start -W -n {APP}/.MainActivity"))
        time.sleep(6)
        check_focus()
        (OUT / "home.png").write_bytes(adb("exec-out", "screencap", "-p"))
        shell("input keyevent 22; sleep 1; input keyevent 21; sleep 1")
        exercise("dock", "22 22 21 21")
        exercise("down", "20")
        (OUT / "below.png").write_bytes(adb("exec-out", "screencap", "-p"))
        exercise("up", "19")
        exercise("rapid", "22 22 21 21 20 19")
        (OUT / "memory.txt").write_text(shell(f"dumpsys meminfo {APP}"))
    finally:
        (OUT / "last.png").write_bytes(adb("exec-out", "screencap", "-p"))
        (OUT / "crashes.txt").write_text(shell("logcat -b crash -d"))
        if "GITHUB_STEP_SUMMARY" in os.environ:
            with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
                summary.write((OUT / "summary.md").read_text())


if __name__ == "__main__":
    main()
