"""Exercise a release build on a disposable Android TV emulator."""
import csv
import os
import re
from pathlib import Path
import statistics
import subprocess
import time

APP = "app.lumen.launcher"
LISTINGS = "android.permission.READ_TV_LISTINGS"
APK = Path("app/build/outputs/apk/release/app-release.apk")


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=90)


def shell(command):
    return adb("shell", command).decode().strip()


def frame_times(dump):
    """HWUI frame completion times in ms. Exclude flagged and unfinished frames."""
    # Some emulator drivers report stale fences or timestamps beyond uptime.
    # Limit samples to this reset window without discarding real long frames.
    reset = re.search(r"Stats since: (\d+)ns", dump)
    uptime = re.search(r"Uptime: (\d+)", dump)
    lower = int(reset[1]) if reset else 0
    upper = (int(uptime[1]) + 1) * 1_000_000 if uptime else 2**63 - 1
    header = None
    for row in csv.reader(dump.splitlines()):
        if row and row[0] == "Flags":
            header = row
        elif header and row and row[0] == "0":
            fields = dict(zip(header, row))
            start = int(fields["IntendedVsync"])
            end = int(fields["FrameCompleted"])
            if lower < start < end < upper:
                yield (end - start) / 1e6


def check_focus():
    focus = shell("dumpsys window | grep mCurrentFocus")
    if APP not in focus:
        raise RuntimeError(f"Atrium lost focus: {focus}")


def exercise(out, name, keys):
    check_focus()
    shell(f"dumpsys gfxinfo {APP} reset")
    shell(f"for key in {keys}; do input keyevent $key; sleep 0.35; done; sleep 1")
    check_focus()
    dump = shell(f"dumpsys gfxinfo {APP} framestats")
    (out / f"{name}.txt").write_text(dump)
    times = list(frame_times(dump))
    if len(times) < 5:
        raise RuntimeError(f"{name}: insufficient animation frames ({len(times)})")
    p95 = statistics.quantiles(times, n=20, method="inclusive")[18]
    slow = sum(t > 1000 / 60 for t in times)
    line = f"| {name} | {len(times)} | {statistics.median(times):.1f} | {p95:.1f} | {max(times):.1f} | {slow} |"
    print(line)
    with (out / "summary.md").open("a") as summary:
        print(line, file=summary)


def trace_navigation(out):
    """Trace separately so Perfetto overhead stays out of the timing samples."""
    remote = "/data/misc/perfetto-traces/atrium.perfetto-trace"
    shell(f"perfetto -o {remote} -t 8s -b 32mb sched freq am wm gfx view dalvik & "
          "trace=$!; sleep 1; "
          "for key in 22 22 21 21 20 19 20 19; do input keyevent $key; sleep 0.4; done; "
          "wait $trace")
    adb("pull", remote, str(out / "navigation.perfetto-trace"))
    check_focus()


def benchmark(label, apk):
    out = Path("tv-results") / label
    out.mkdir(parents=True, exist_ok=True)
    (out / "summary.md").write_text(
        f"### {label} · Android TV emulator · HWUI frame duration (ms)\n"
        "Listings off. Recent frames per scenario, including CPU and GPU work. These are not display FPS.\n\n"
        "| Scenario | Frames | Median | p95 | Worst | Over 16.67 ms |\n"
        "|---|---:|---:|---:|---:|---:|\n"
    )
    try:
        print(adb("install", "-r", str(apk)).decode())
        # The TV provider can publish a shelf halfway through one build's run.
        # Hold listings off for the comparison, then check live content separately.
        shell(f"pm revoke {APP} {LISTINGS}")
        shell(f"pm set-permission-flags {APP} {LISTINGS} user-fixed")
        print(shell(f"am start -W -n {APP}/.MainActivity"))
        time.sleep(6)
        check_focus()
        # Warm the dock backdrops and scroll paths before comparing releases.
        shell("for key in 22 22 21 21 20 19; do input keyevent $key; sleep 0.8; done; sleep 5")
        check_focus()
        (out / "home.png").write_bytes(adb("exec-out", "screencap", "-p"))
        for run in range(1, 4):
            exercise(out, f"dock-{run}", "22 22 21 21")
            exercise(out, f"down-{run}", "20")
            if run == 1:
                (out / "below.png").write_bytes(adb("exec-out", "screencap", "-p"))
            exercise(out, f"up-{run}", "19")
            exercise(out, f"mixed-{run}", "22 22 21 21 20 19")
        exercise(out, "left-edge", "21 21 21")
        trace_navigation(out)
        (out / "memory.txt").write_text(shell(f"dumpsys meminfo {APP}"))
        shell(f"am force-stop {APP}")
        shell(f"pm clear-permission-flags {APP} {LISTINGS} user-fixed")
        shell(f"pm grant {APP} {LISTINGS}")
        shell(f"am start -W -n {APP}/.MainActivity")
        time.sleep(8)
        check_focus()
        (out / "listings-enabled.png").write_bytes(adb("exec-out", "screencap", "-p"))
    finally:
        (out / "last.png").write_bytes(adb("exec-out", "screencap", "-p"))
        (out / "crashes.txt").write_text(shell("logcat -b crash -d"))
        if "GITHUB_STEP_SUMMARY" in os.environ:
            with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
                summary.write((out / "summary.md").read_text())


def main():
    if shell("getprop ro.kernel.qemu") != "1":
        raise RuntimeError("Run only on a disposable emulator")
    scale = shell("settings get global animator_duration_scale")
    if scale != "null" and float(scale) != 1:
        raise RuntimeError(f"Expected normal animation speed, got {scale}")
    comparison = Path("comparison") / APK
    if comparison.exists():
        benchmark("base", comparison)
        adb("uninstall", APP)
    benchmark("candidate", APK)


if __name__ == "__main__":
    main()
