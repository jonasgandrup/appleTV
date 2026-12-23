"""Exercise a release build on a disposable Android TV emulator."""
import csv
import json
import os
import re
from pathlib import Path
import statistics
import subprocess
import time
import traceback
import xml.etree.ElementTree as ET

from tv_fixtures import PREFIX, install_tiles

APP = "app.lumen.launcher"
LISTINGS = "android.permission.READ_TV_LISTINGS"
APK = Path("app/build/outputs/apk/release/app-release.apk")


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=90)


def shell(command):
    return adb("shell", command).decode().strip()


def frame_times(dump):
    """HWUI frame completion times in ms. Exclude flagged and unfinished frames."""
    for frame in frame_records(dump):
        yield (frame["FrameCompleted"] - frame["IntendedVsync"]) / 1e6


def frame_records(dump):
    """Only completed HWUI frames in this reset window, keyed by platform column name."""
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
            fields = {k: int(v) for k, v in zip(header, row) if k and v.isdigit()}
            start = fields.get("IntendedVsync", 0)
            end = fields.get("FrameCompleted", 0)
            if lower < start < end < upper:
                yield fields


def check_focus():
    focus = shell("dumpsys window displays | grep mCurrentFocus")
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
    if name == "continue-row-1":
        with (out / "summary.md").open("a") as summary:
            print("\nWith listings enabled and six seeded items.\n", file=summary)
            print("| Scenario | Frames | Median | p95 | Worst | Over 16.67 ms |", file=summary)
            print("|---|---:|---:|---:|---:|---:|", file=summary)
    slow = sum(t > 1000 / 60 for t in times)
    line = f"| {name} | {len(times)} | {statistics.median(times):.1f} | {p95:.1f} | {max(times):.1f} | {slow} |"
    print(line)
    with (out / "summary.md").open("a") as summary:
        print(line, file=summary)


def trace_navigation(out, name="navigation"):
    """Trace separately so Perfetto overhead stays out of the timing samples."""
    remote = "/data/misc/perfetto-traces/atrium.perfetto-trace"
    config = """
    buffers { size_kb: 32768 fill_policy: RING_BUFFER }
    duration_ms: 10000
    data_sources { config { name: "android.surfaceflinger.frametimeline" } }
    data_sources { config { name: "linux.process_stats" process_stats_config { scan_all_processes_on_start: true } } }
    data_sources { config {
      name: "linux.ftrace"
      ftrace_config {
        ftrace_events: "sched/sched_switch"
        ftrace_events: "sched/sched_wakeup"
        atrace_categories: "gfx"
        atrace_categories: "view"
        atrace_categories: "wm"
        atrace_categories: "am"
        atrace_categories: "dalvik"
      }
    } }
    """
    shell(f"echo '{config}' | perfetto --txt -c - -o {remote} & "
          "trace=$!; sleep 1; "
          "for key in 22 22 22 21 21 21 20 20 20 20 19 19 19 19; "
          "do input keyevent $key; sleep 0.22; done; wait $trace")
    adb("pull", remote, str(out / f"{name}.perfetto-trace"))
    check_focus()


def test_app_switch(out):
    """Select two neighboring tiles, then resume Atrium as a remote Home redirect would."""
    shell("input keyevent 20; sleep 1")
    packages = []
    for index in range(2):
        if index:
            shell("input keyevent 22; sleep 1")
        shell("input keyevent 23")
        for _ in range(20):
            time.sleep(0.35)
            focus = shell("dumpsys window displays | grep mCurrentFocus")
            match = re.search(r"test\.atrium\.tile[0-9]+", focus)
            if match:
                break
        if not match or match[0] in packages:
            raise RuntimeError(f"Expected a different {PREFIX} activity, got {focus}")
        packages.append(match[0])
        result = shell(f"am start -W -n {APP}/.MainActivity")
        (out / f"return-{index}.txt").write_text(f"From {match[0]}\n{result}\n")
        time.sleep(1)
        check_focus()
        (out / f"return-{index}.png").write_bytes(adb("exec-out", "screencap", "-p"))
    shell("input keyevent 4; sleep 1")
    check_focus()


def settings_direction(grid):
    """Align columns before descending into a partially filled final row."""
    focus = grid.find(".//node[@focused='true']")
    target = grid.find(".//node[@content-desc='Settings']")
    if focus is None or target is None:
        raise RuntimeError("Missing Settings or grid focus")
    if target in focus.iter():
        return None

    def center(node):
        x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", node.get("bounds")))
        return (x1 + x2) // 2, (y1 + y2) // 2

    x, y = center(focus)
    tx, ty = center(target)
    if abs(tx - x) > 10:
        return "22" if x < tx else "21"
    return "20" if y < ty else "19"


def focused_sample(tree):
    """Ignore visible neighbors and the copy of the program in the top shelf."""
    focus = tree.find(".//node[@focused='true']")
    if focus is not None:
        for node in focus.iter():
            match = re.search(r"Atrium sample (\d+)\b", node.get("content-desc", ""))
            if match:
                return int(match[1])
    return None


def test_removal(out):
    """The third tile's successor should take focus instead of resetting the row."""
    def snapshot(name):
        check_focus()
        shell("uiautomator dump /sdcard/atrium.xml")
        xml = shell("cat /sdcard/atrium.xml")
        (out / f"{name}.xml").write_text(xml)
        return ET.fromstring(xml)

    shell("input keyevent 22; sleep 0.6; input keyevent 22; sleep 1")
    if focused_sample(snapshot("before-removal")) != 3:
        raise RuntimeError("Could not focus the third Continue Watching tile")
    shell("input keyevent --longpress 23; sleep 1")
    menu = snapshot("remove-menu")
    if menu.find(".//node[@text='Remove from Continue Watching']") is None:
        raise RuntimeError("Holding Select did not open the program menu")
    shell("input keyevent 23; sleep 2")
    if focused_sample(snapshot("after-removal")) != 4:
        raise RuntimeError("Removing sample 3 did not leave focus on sample 4")
    (out / "after-removal.png").write_bytes(adb("exec-out", "screencap", "-p"))


def poster_reads(log, marker):
    before, found, updates = log.rpartition(marker)
    # Logcat spans both installs. Only this build's initial loads establish
    # that the probe is working before a possible zero-read refresh.
    _, calibrated, initial = before.rpartition(marker.replace("start-", "load-"))
    if not found or not calibrated or "Poster read" not in initial:
        raise RuntimeError("Missing poster read calibration or start marker")
    if "Updated advance rows=6" not in updates or "Updated reset rows=6" not in updates:
        raise RuntimeError("Both updates must affect six programs")
    return updates.count("Poster read")


def test_playback_updates(out):
    """Update all six positions twice without changing poster URLs or leaving Home."""
    marker = f"start-{out.name}"
    shell(f"log -p i -t AtriumFixture {marker}")
    provider = f"content://{PREFIX}00.posters"
    remote = "/data/misc/perfetto-traces/refresh.perfetto-trace"
    config = """
    buffers { size_kb: 16384 fill_policy: RING_BUFFER }
    duration_ms: 10000
    data_sources { config { name: "linux.process_stats" process_stats_config { scan_all_processes_on_start: true } } }
    data_sources { config { name: "linux.ftrace" ftrace_config { ftrace_events: "sched/sched_switch" } } }
    """
    update = f"content call --uri {provider} --method progress --arg"
    output = shell(f"echo '{config}' | perfetto --txt -c - -o {remote} & "
                   f"trace=$!; sleep 1; {update} advance; sleep 3; "
                   "uiautomator dump /sdcard/advance.xml; "
                   f"{update} reset; wait $trace")
    print(output)
    adb("pull", remote, str(out / "refresh.perfetto-trace"))
    check_focus()
    shell("uiautomator dump /sdcard/reset.xml")
    for action, minutes in [("advance", 54), ("reset", 55)]:
        tree = shell(f"cat /sdcard/{action}.xml")
        (out / f"{action}.xml").write_text(tree)
        if f"{minutes} min left" not in tree:
            raise RuntimeError(f"Focused program did not update after {action}")
    log = shell("logcat -d -s AtriumFixture:I")
    (out / "artwork.log").write_text(log)
    reads = poster_reads(log, marker)
    line = f"Poster opens after two six-program progress updates on {out.name}: {reads}"
    print(line)
    with (out / "summary.md").open("a") as summary:
        print("\n" + line, file=summary)


def recording_state(tree):
    labels = [node.get("text") for node in tree.iter() if node.get("text")]
    return labels[labels.index("Record Home performance") + 1]


def test_profiler(out):
    """Use only the TV remote, after all timed samples have been saved."""
    def read_page(name):
        check_focus()
        shell("uiautomator dump /sdcard/atrium.xml")
        tree = shell("cat /sdcard/atrium.xml")
        (out / f"{name}.xml").write_text(tree)
        return ET.fromstring(tree)

    def keys(sequence):
        shell(f"for key in {sequence}; do input keyevent $key; sleep 0.4; done; sleep 1")

    # Right at the end of a short row can jump diagonally up to a
    # different app. Verify focus after each move before sending Select.
    keys("20 20 20 20 20 20 20")
    for step in range(8):
        direction = settings_direction(read_page(f"settings-tile-{step}"))
        if direction is None:
            break
        keys(direction)
    else:
        raise RuntimeError("Could not reach the Settings tile")
    keys("23")
    # The fresh emulator has the default Home preference but no accessibility service.
    keys("20 20 20")
    if read_page("settings").find(".//node[@text='Service Off']") is None:
        raise RuntimeError("Missing Home Button warning in Settings")
    keys("23")
    home = read_page("home-button")
    focused = home.find(".//node[@focused='true']")
    if (home.find(".//node[@text='Inactive']") is None or focused is None
            or not any(n.get("text") == "Home Button Service" for n in focused.iter())):
        raise RuntimeError("Expected inactive Home with focus on the Accessibility shortcut")
    keys("4")
    keys("20 23")
    keys("20 20 20 23")
    page = read_page("performance")
    (out / "performance.png").write_bytes(adb("exec-out", "screencap", "-p"))
    labels = [n.get("text") for n in page.iter() if n.get("text")]
    for field in ("Home frames", "Remote samples"):
        if field not in labels or not int(labels[labels.index(field) + 1]):
            raise RuntimeError(f"No profiler data for {field}")
    for field, unit in (("Display · refresh / period", "Hz"), ("App heap · used / limit", "MiB"),
                        ("Remote · median / P95", "ms")):
        if field not in labels or unit not in labels[labels.index(field) + 1]:
            raise RuntimeError(f"No hardware measurements for {field}")
    # Performance Mode is the first row. Match the recorder's own value,
    # since checking for any "Off" also matches an unrelated switch.
    if recording_state(page) != "On":
        raise RuntimeError("Recording was not enabled at launch")
    keys("20 23")
    if recording_state(read_page("paused")) != "Off":
        raise RuntimeError("Recording did not pause")
    keys("20 23 23")
    cleared = [n.get("text") for n in read_page("cleared").iter() if n.get("text")]
    if cleared[cleared.index("Home frames") + 1] != "0":
        raise RuntimeError("Measurements did not clear")
    keys("19 23")
    if recording_state(read_page("resumed")) != "On":
        raise RuntimeError("Recording did not resume")
    keys("4 4 4")
    check_focus()


def cold_start_ms(result):
    """am start can time a system permission dialog instead of the launcher."""
    fields = dict(re.findall(r"^([A-Za-z]+): (.*)$", result, re.M))
    activity = fields.get("Activity", "")
    if (fields.get("Status") != "ok" or fields.get("LaunchState") != "COLD"
            or activity not in (f"{APP}/.MainActivity", f"{APP}/{APP}.MainActivity")):
        return None
    value = fields.get("TotalTime", "")
    return int(value) if value.isdigit() and int(value) > 0 else None


def fully_drawn_ms(log, marker):
    # ReportDrawnWhen waits until initial focus has been requested.
    _, found, window = log.rpartition(marker)
    if not found:
        return None
    match = re.search(
        rf"Fully drawn {re.escape(APP)}/(?:{re.escape(APP)})?\.MainActivity[^:]*: "
        r"\+(?:(\d+)s)?(\d+)ms", window)
    return int(match[1] or 0) * 1000 + int(match[2]) if match else None


def poster_times(log, marker):
    """When Continue Watching had opened all its posters, in ms after launch. Costs the launch nothing.

    Posters 4 to 6 are only in that row. A neighboring app's preview, which is meant to
    come later, reads the first three again.
    """
    _, found, window = log.rpartition(marker)
    if not found:
        return None
    started = re.findall(r"^\s*(\d+\.\d+)", log[:log.rindex(marker)], re.M)[-1]
    opened = {}
    for when, poster in re.findall(r"^\s*(\d+\.\d+).*Poster read (\d+)", window, re.M):
        opened.setdefault(int(poster), round((float(when) - float(started)) * 1000))
    return max(opened[i] for i in (4, 5, 6)) if {4, 5, 6} <= opened.keys() else None


def require_emulator():
    # Developers also import the individual benchmarks. On Android 14 a
    # force-stop removes Atrium Home Button from enabled accessibility services.
    if shell("getprop ro.kernel.qemu") != "1":
        raise RuntimeError("Run only on a disposable emulator. Force-stop can disable Atrium Home Button.")


def measure_launches(out):
    """Repeat process-cold starts with permissions granted and disk caches warm."""
    require_emulator()
    starts, ready, posters = [], [], []
    for trial in range(1, 6):
        marker = f"launch-{out.name}-{trial}"
        shell(f"am force-stop {APP}; log -t AtriumStartup {marker}")
        result = shell(f"am start -W -n {APP}/.MainActivity")
        time.sleep(3)
        check_focus()
        log = shell("logcat -d -s AtriumStartup:I ActivityTaskManager:I ActivityManager:I")
        opened = poster_times(shell("logcat -d -v epoch -s AtriumStartup:I AtriumFixture:I"), marker)
        if opened:
            posters.append(opened)
        elapsed = cold_start_ms(result)
        drawn = fully_drawn_ms(log, marker) if elapsed else None
        (out / f"launch-{trial}.txt").write_text(result + "\n" + log.rpartition(marker)[2])
        # Retain frame timestamps to distinguish a quick launch mark from a
        # slow Home draw. Sample after both timing signals, before force-stop.
        (out / f"startup-frames-{trial}.txt").write_text(shell(f"dumpsys gfxinfo {APP} framestats"))
        if elapsed is not None:
            starts.append(elapsed)
        if drawn is not None:
            ready.append(drawn)
    (out / "posters.json").write_text(json.dumps(posters))
    with (out / "summary.md").open("a") as summary:
        print("\nProcess-cold launches after granting TV listings. Disk caches are warm.", file=summary)
        for label, values in (("First display", starts), ("Fully drawn", ready)):
            median = f"{statistics.median(values)} ms" if len(values) >= 3 else "insufficient data"
            line = f"- {label} median {median} ({len(values)}/5 valid, samples in ms {values})"
            print(line)
            print(line, file=summary)


# Rows of pixels that only show each piece of Home once it has really been drawn.
# Coordinates are for the 1080p emulator: (y, first x, last x).
LANDMARKS = {
    "Apps": (900, 110, 320),
    "First app's programs": (450, 120, 820),
    "Continue Watching": (1070, 120, 460),
}


def content_times(started, samples):
    """When each landmark first matched the settled screen for good, in ms after launch.

    samples holds (nanoseconds, {landmark: pixel bytes}) in order. The last one is the reference.
    """
    final = samples[-1][1]
    times = {}
    for name, target in final.items():
        settled = None
        for when, rows in reversed(samples):
            row = rows[name]
            if len(row) != len(target) or not target:
                break
            # Channel average, so dithering and the last step of a fade still count as drawn.
            if sum(abs(a - b) for a, b in zip(row, target)) / len(target) > 6:
                break
            settled = when
        times[name] = (settled - started) / 1e6
    return times


def drop_disk_caches():
    """The closest thing to a TV that has just booted. Needs an emulator image with su."""
    try:
        return "dropped" in shell("su 0 sh -c 'sync; echo 3 > /proc/sys/vm/drop_caches && echo dropped' 2>&1")
    except subprocess.CalledProcessError:
        return False


def measure_content(out, trials=5, states=("warm disk", "cold disk"), name="content", wait=0):
    """Time process-cold launches from the outside, identically for any build.

    Taking screenshots slows a launch down a lot. Leave it alone for the first [wait] seconds.
    """
    require_emulator()
    remote = "/data/local/tmp/content"
    commands = "; ".join(
        f"dd if={remote}/frame bs=7680 skip={y} count=1 2>/dev/null >> {remote}/{i}"
        for i, (y, _, _) in enumerate(LANDMARKS.values()))
    results = {}
    for state in states:
        for trial in range(trials):
            shell(f"am force-stop {APP}; rm -rf {remote}; mkdir -p {remote}; sleep 1")
            if state == "cold disk" and not drop_disk_caches():
                print("No su on this image. Skipping launches with a cold disk.")
                break
            stamps = shell(
                f"date +%s%N; am start -n {APP}/.MainActivity >/dev/null; sleep {wait}; "
                f"for i in $(seq 1 50); do date +%s%N; screencap {remote}/frame; {commands}; done"
            ).split()
            started, times = int(stamps[0]), [int(t) for t in stamps[1:]]
            rows = [adb("exec-out", "cat", f"{remote}/{i}") for i in range(len(LANDMARKS))]
            samples = [(when, {
                # Each raw capture starts with a 16-byte header.
                name: rows[i][n * 7680 + 16 + left * 4:n * 7680 + 16 + right * 4]
                for i, (name, (_, left, right)) in enumerate(LANDMARKS.items())
            }) for n, when in enumerate(times)]
            check_focus()
            for part, elapsed in content_times(started, samples).items():
                results.setdefault(state, {}).setdefault(part, []).append(round(elapsed))
    shell(f"rm -rf {remote}")
    (out / f"{name}.json").write_text(json.dumps(results, indent=1))
    with (out / "summary.md").open("a") as summary:
        print("\nTime from launch until each part of Home is really on screen, sampled from "
              "screenshots. Process-cold, medians in ms.\n", file=summary)
        print("| Disk | Content | Median | Samples |\n|---|---|---:|---|", file=summary)
        for state, parts in results.items():
            for part, values in parts.items():
                line = f"| {state} | {part} | {statistics.median(values):.0f} | {values} |"
                print(line)
                print(line, file=summary)


def measure_remote_posters(out):
    """Launch with full rows whose posters each take 250 ms, as most apps' come from a server.

    Runs last. It leaves only the test apps enabled, so that the first tile is the one with programs.
    """
    require_emulator()
    provider = f"content://{PREFIX}00.posters"
    listed = shell("cmd package query-activities --brief -a android.intent.action.MAIN "
                   "-c android.intent.category.LEANBACK_LAUNCHER")
    others = sorted({p for p in re.findall(r"^\s*([\w.]+)/", listed, re.M)
                     if not p.startswith(PREFIX) and p not in (APP, "com.android.tv.settings")})
    disabled = [p for p in others if "new state: disabled" in shell(f"pm disable-user --user 0 {p} 2>&1 || true")]
    print(f"Disabled {disabled} of {others}")
    try:
        shell(f"content call --uri {provider} --method fill")
        shell(f"content call --uri {provider} --method latency --arg 250")
        shell(f"pm clear {APP}; pm grant {APP} {LISTINGS}; am start -W -n {APP}/.MainActivity; sleep 8")
        check_focus()
        (out / "remote-posters.png").write_bytes(adb("exec-out", "screencap", "-p"))
        shell("uiautomator dump /sdcard/atrium.xml")
        shown = re.findall(r"Atrium sample \d+", shell("cat /sdcard/atrium.xml"))
        print(f"Programs on screen: {shown}")
        measure_content(out, 10, ("remote posters",), "remote", wait=0.7)
    finally:
        shell(f"content call --uri {provider} --method latency --arg 0")
        shell(f"content call --uri {provider} --method trim")
        for package in disabled:
            shell(f"pm enable {package}")


def timed_launch(name, wait):
    """Launch from a stopped process. Returns what it logged and how long each stage took."""
    shell(f"am force-stop {APP}; sleep 1")
    shell(f"log -t AtriumStartup {name}")
    result = shell(f"am start -W -n {APP}/.MainActivity")
    time.sleep(wait)
    log = shell("logcat -d -v epoch -s AtriumStartup:I ActivityTaskManager:I ActivityManager:I "
                "AtriumFixture:I AppRepository:I")
    tiles = re.search(r"(?:Restored|Drew) \d+ .*tiles in (\d+) ms", log.rpartition(name)[2])
    return result + "\n" + log, {
        "first_display": cold_start_ms(result), "fully_drawn": fully_drawn_ms(log, name),
        "continue_watching": poster_times(log, name), "tiles": int(tiles[1]) if tiles else None}


def measure_slow(out, trials=7):
    """Launch with the whole emulator held to 0.7 of one host core.

    A Chromecast's four small cores together do roughly that much. This is a stand-in for a
    slow processor, not a model of that device: drawing also runs on this CPU here.
    """
    require_emulator()
    group = "/sys/fs/cgroup/atrium"
    pids = subprocess.check_output(["pgrep", "-f", "qemu-system"], text=True).split()

    def root(command):
        subprocess.run(["sudo", "sh", "-c", command], check=True)

    root(f"mkdir -p {group}; " + "; ".join(f"echo {pid} > {group}/cgroup.procs" for pid in pids))
    results = []
    try:
        root(f"echo '7000 10000' > {group}/cpu.max")
        for trial in range(1, trials + 1):
            log, times = timed_launch(f"slow-{out.name}-{trial}", 10)
            (out / f"slow-{trial}.txt").write_text(log)
            results.append(times)
            print(f"Slow launch {trial} on {out.name}: {times}")
    finally:
        root(f"echo max > {group}/cpu.max")
    (out / "slow.json").write_text(json.dumps(results))


def measure_boots(out, trials=5):
    """Launch once after each real restart, when nothing Atrium needs is in memory yet."""
    require_emulator()
    # The functional checks before this remove a program from only one build.
    shell(f"pm clear {APP}; pm grant {APP} {LISTINGS}; am start -W -n {APP}/.MainActivity; sleep 6; "
          f"am force-stop {APP}")
    # A restart empties the crash log.
    (out / "crashes.txt").write_text(shell("logcat -b crash -d"))
    results = []
    for trial in range(1, trials + 1):
        boot = shell("cat /proc/sys/kernel/random/boot_id")
        adb("reboot")
        for _ in range(90):
            time.sleep(2)
            try:
                if (shell("cat /proc/sys/kernel/random/boot_id") != boot
                        and shell("getprop sys.boot_completed") == "1"):
                    break
            except subprocess.SubprocessError:
                pass  # adb is away until the restart gets far enough.
        else:
            raise RuntimeError("The emulator did not finish starting")
        time.sleep(20)
        # Android may already have started Atrium. That launch would not be a cold one.
        running = shell(f"pidof {APP} || true")
        # The restart can come before Android has saved the grant above.
        shell(f"pm grant {APP} {LISTINGS}")
        log, times = timed_launch(f"boot-{out.name}-{trial}", 5)
        (out / f"boot-{trial}.txt").write_text(log)
        results.append({**times, "was_running": bool(running)})
        print(f"Boot {trial} on {out.name}: {results[-1]}")
    (out / "boots.json").write_text(json.dumps(results))
    if not any(r["fully_drawn"] for r in results):
        raise RuntimeError(f"No launch after a restart was timed: {log[:300]}")


def benchmark(label, apk):
    require_emulator()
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
        # Sideloaded apps normally wait for idle dexopt. Exercise the embedded
        # baseline profile on both builds before collecting any timed frames.
        profile = shell(f"am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE "
                        f"-n {APP}/androidx.profileinstaller.ProfileInstallReceiver")
        if not re.search(r"result=1\b", profile):
            raise RuntimeError(f"Profile installation failed: {profile}")
        shell(f"am force-stop {APP}")
        compiled = shell(f"cmd package compile -f -m speed-profile {APP}")
        (out / "compilation.txt").write_text(profile + "\n" + compiled)
        if "Success" not in compiled:
            raise RuntimeError(compiled)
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
            exercise(out, f"scroll-{run}", "20 20 20 20")
            if run == 1:
                (out / "grid.png").write_bytes(adb("exec-out", "screencap", "-p"))
            exercise(out, f"return-dock-{run}", "4")
        exercise(out, "left-edge", "21 21 21")
        test_app_switch(out)
        for run in (1, 2, 3):
            # Return to the top and the left edge before each trace, even
            # when the last upward press landed on another grid column.
            shell("input keyevent 4; sleep 1; input keyevent 21 21 21 21 21; sleep 1")
            trace_navigation(out, "navigation" if run == 1 else f"navigation-{run}")
        (out / "memory.txt").write_text(shell(f"dumpsys meminfo {APP}"))
        shell(f"am force-stop {APP}")
        shell(f"pm clear-permission-flags {APP} {LISTINGS} user-fixed")
        shell(f"log -p i -t AtriumFixture load-{label}")
        shell(f"pm grant {APP} {LISTINGS}")
        measure_launches(out)
        measure_content(out)
        measure_slow(out)
        shell(f"am start -W -n {APP}/.MainActivity")
        time.sleep(5)
        check_focus()
        (out / "listings-enabled.png").write_bytes(adb("exec-out", "screencap", "-p"))
        # The seeded provider is independent of YouTube and network availability.
        shell("input keyevent 20; sleep 1")
        (out / "continue.png").write_bytes(adb("exec-out", "screencap", "-p"))
        shell("uiautomator dump /sdcard/atrium.xml")
        tree = shell("cat /sdcard/atrium.xml")
        (out / "continue.xml").write_text(tree)
        if "Atrium sample 1" not in tree:
            raise RuntimeError("The first seeded Watch Next tile did not appear")
        for trial in range(1, 4):
            exercise(out, f"continue-row-{trial}", "22 22 21 21")
            exercise(out, f"continue-grid-{trial}", "20 19 20 19")
        # Keep a settled grid landing for checking that the label is not
        # clipped. This extra round trip is outside every timed scenario.
        shell("input keyevent 20; sleep 1")
        (out / "continue-grid.png").write_bytes(adb("exec-out", "screencap", "-p"))
        shell("input keyevent 19; sleep 1")
        check_focus()
        test_playback_updates(out)
        if label == "candidate":
            test_removal(out)
            test_profiler(out)
        test_hold(out)
        measure_boots(out)
        measure_remote_posters(out)
    finally:
        (out / "last.png").write_bytes(adb("exec-out", "screencap", "-p"))
        with (out / "crashes.txt").open("a") as crashes:
            crashes.write(shell("logcat -b crash -d"))
        if "GITHUB_STEP_SUMMARY" in os.environ:
            with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
                summary.write((out / "summary.md").read_text())


def dock_column(xml):
    """Use the focused tile's center, independent of title or focus scale."""
    root = ET.fromstring(xml)
    focus = root.find(".//node[@focused='true']")
    if focus is None:
        raise RuntimeError("No focus on dock")
    left, top, right, bottom = map(int, re.findall(r"-?\d+", focus.get("bounds")))
    # 1080p benchmark dock centers are 210, 510, ... 1710.
    column = round(((left + right) / 2 - 210) / 300)
    if not 0 <= column < 6 or abs((left + right) / 2 - (210 + column * 300)) > 40:
        raise RuntimeError(f"Unexpected dock tile bounds: {focus.get('bounds')}")
    return column


def dock_snapshot(out, name):
    check_focus()
    xml = shell("uiautomator dump /sdcard/dock.xml >/dev/null && cat /sdcard/dock.xml")
    (out / f"{name}.xml").write_text(xml)
    return dock_column(xml)


def test_hold(out):
    shell("input keyevent 4; sleep 1; input keyevent 21 21 21 21 21; sleep 1")
    if dock_snapshot(out, "before-hold") != 0:
        raise RuntimeError("Hold must start at the first dock tile")
    result = shell(f"am instrument -w '{PREFIX}00/.SeedActivity$HeldRight'")
    (out / "hold.txt").write_text(result)
    if "hold=complete" not in result:
        raise RuntimeError(f"Held input failed: {result}")
    time.sleep(1)
    end = dock_snapshot(out, "after-hold")
    shell("input keyevent 21; sleep 1")
    reverse = dock_snapshot(out, "after-reverse")
    if end == 0 or reverse != end - 1:
        raise RuntimeError(f"Held motion or reversal failed: {end} -> {reverse}")
    print(f"Held Right on {out.name}: {end} columns in 750 ms, reversal landed at {reverse}")


def test_wake():
    """After every timed trial, check same-process resume and remote focus."""
    require_emulator()
    out = Path("tv-results/recovery")
    out.mkdir(exist_ok=True)
    adb("install", str(APK))
    shell(f"pm set-permission-flags {APP} {LISTINGS} user-fixed")
    shell(f"am start -W -n {APP}/.MainActivity")
    time.sleep(5)
    pid = shell(f"pidof {APP}")
    if not pid:
        raise RuntimeError("Missing recovery process")
    for run in range(3):
        # Repeat enough dock and grid transitions to exercise the caches
        # across several activity stops, outside all timing measurements.
        shell("for i in 1 2 3 4; do "
              "input keyevent 22 22 22 21 21 21; sleep 0.3; "
              "input keyevent 20 20; sleep 0.4; input keyevent 4; sleep 0.6; done")
        check_focus()
        try:
            shell("input keyevent KEYCODE_SLEEP; sleep 2")
            asleep = shell("dumpsys power")
            (out / f"power-{run}.txt").write_text(asleep)
            if not re.search(r"mWakefulness=(Asleep|Dozing)", asleep):
                raise RuntimeError("Emulator did not enter standby")
        finally:
            shell("input keyevent KEYCODE_WAKEUP; sleep 2")
        # Atrium is sideloaded on this image. Android may show its stock
        # launcher on wake, just as on a TV without Home redirection.
        focus = shell("dumpsys window displays | grep mCurrentFocus")
        (out / f"wake-{run}.txt").write_text(focus)
        if APP not in focus:
            shell(f"am start -W -n {APP}/.MainActivity")
        shell("sleep 1; input keyevent 21 21 21 21 21; sleep 1")
        before = dock_snapshot(out, f"before-{run}")
        shell("input keyevent 22; sleep 1")
        after = dock_snapshot(out, f"after-{run}")
        if (before, after) != (0, 1) or shell(f"pidof {APP}") != pid:
            raise RuntimeError(f"Lost process or remote focus on wake {run}")
        (out / f"memory-{run}.txt").write_text(shell(f"dumpsys meminfo {APP}"))
        print(f"Wake {run + 1} passed, redirected={APP not in focus}, remote moved one tile")


def capture_motion():
    """Inspect temporary render paths separately from all performance samples."""
    out = Path("tv-results/recovery")
    # Warm up both directions after resume so adaptive quality can engage.
    shell("input keyevent 20; sleep 0.6; input keyevent 4; sleep 0.7")
    for direction, key in (("down", 20), ("up", 4)):
        png = adb("exec-out", f"input keyevent {key}; sleep 0.10; screencap -p")
        (out / f"moving-{direction}.png").write_bytes(png)
        time.sleep(0.7)
    check_focus()


def build_order(comparison, run):
    # Alternate which APK gets a warmed system image across Actions runs.
    # Preserve the order when rerunning the same job.
    candidate = ("candidate", APK)
    if not comparison.exists():
        return [candidate]
    base = ("base", comparison)
    previous = comparison.parent / "previous" / comparison.name
    if previous.exists():
        # Keep the new build next to both references on the same emulator.
        builds = [base, candidate, ("previous", previous)]
        return builds if run % 2 else builds[::-1]
    return [base, candidate] if run % 2 else [candidate, base]


def main():
    require_emulator()
    scale = shell("settings get global animator_duration_scale")
    if scale != "null" and float(scale) != 1:
        raise RuntimeError(f"Expected normal animation speed, got {scale}")
    install_tiles(adb)
    print(shell(f"am start -W -n {PREFIX}00/.SeedActivity"))
    print(shell("logcat -d -s AtriumFixture:I"))
    builds = build_order(Path("comparison") / APK, int(os.environ.get("GITHUB_RUN_NUMBER", "1")))
    order = " → ".join(label for label, _ in builds)
    print(f"Android TV installation order: {order}")
    if "GITHUB_STEP_SUMMARY" in os.environ:
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
            print(f"**Android TV installation order** {order}\n", file=summary)
    failures = []
    for index, build in enumerate(builds):
        if index:
            adb("uninstall", APP)
        try:
            benchmark(*build)
        except Exception as error:
            # Collect the other builds even if a functional check failed.
            print(f"{build[0]} failed: {error}")
            where = " < ".join(f"{f.name}:{f.lineno}" for f in reversed(traceback.extract_tb(error.__traceback__)))
            print(f"::error title={build[0]} failed::{repr(error)[:900]} at {where}")
            failures.append(error)
    if failures:
        raise failures[0]
    adb("uninstall", APP)
    test_wake()
    capture_motion()


if __name__ == "__main__":
    main()
