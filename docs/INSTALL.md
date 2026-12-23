# Install and development

How to build Atrium, put it on a Chromecast with Google TV, and take it off again.
[Back to the overview](../README.md).

## Requirements

- JDK 17 or newer
- Android SDK with platform 35 and build-tools (Android Studio installs these, or use the command-line tools below)
- `adb` (from Android SDK platform-tools)

### Installing the SDK without Android Studio (macOS)

```sh
brew install --cask android-commandlinetools
export ANDROID_HOME="$(brew --prefix)/share/android-commandlinetools"
sdkmanager "platform-tools" "platforms;android-35" "build-tools;35.0.0"
echo "sdk.dir=$ANDROID_HOME" > local.properties
export PATH="$ANDROID_HOME/platform-tools:$PATH"   # for adb
```

Or open the project in Android Studio, which writes `local.properties` for you.

## Build the APK

```sh
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`. Install this one on the TV:
it's optimized with R8 and is much smoother on the Chromecast than a debug build.

`./gradlew assembleDebug` builds `app/build/outputs/apk/debug/app-debug.apk` for development.

### Sign with your own key

Android only updates an app with a build signed by the same key. Until you make one, releases are signed
with the debug key of the computer that built them, so a build from another computer won't install over
it. Make your own key once:

```sh
tools/create_signing_key.sh
```

It's saved in `~/.atrium`, outside this project, and every later `./gradlew assembleRelease` uses it.
**Back that folder up somewhere private and never commit it:** without it you can't update the app, and
anyone who has it can sign updates to yours. To build on another computer, copy the folder there. Set
`ATRIUM_SIGNING` to the path of `signing.properties` to keep it somewhere else.

An Atrium already on the TV has the old key, so it has to be uninstalled one last time. That resets
your layout, wallpapers and settings, so note down anything you want to set up again. If you use the
Home button service, [turn it off first](#restore-the-original-google-tv-launcher), then turn it on again afterwards.

```sh
adb uninstall app.lumen.launcher
adb install app/build/outputs/apk/release/app-release.apk
```

Later versions install over it with `adb install -r` and keep everything.

## Install on the Chromecast over Wi-Fi

1. **Enable Developer options:** Settings → System → About → select **Android TV OS build** seven
   times until it says you're a developer.
2. **Enable debugging:** Settings → System → Developer options → turn on **USB debugging**, then
   **Wireless debugging**. Open *Wireless debugging* → **Pair device with pairing code** and keep
   that screen open. Android 14 devices need this, including a Chromecast with Google TV that has
   updated to it. On older software, USB debugging alone opens port 5555; skip the pairing and
   connect to that port.
3. **Find the addresses:** the Wireless debugging screens show the IP address and port for pairing,
   and a different port for connecting. The connecting port can change after a reboot.
4. **Pair and connect** from your computer (same network):
   ```sh
   adb pair 192.168.1.50:<pairing-port>     # asks for the 6-digit code
   adb connect 192.168.1.50:<connect-port>
   ```
   Check with `adb devices`; it should say `device`, not `unauthorized`. If these fail with a
   connection error while the TV is clearly reachable, restart adb with `adb kill-server` and retry.
5. **Install and open:**
   ```sh
   adb install -r app/build/outputs/apk/release/app-release.apk
   adb shell cmd package compile -m speed -f app.lumen.launcher
   adb shell am start -n app.lumen.launcher/.MainActivity
   ```
   The middle line compiles Atrium for the TV's processor straight away. An app installed this way
   otherwise runs uncompiled until Android gets round to compiling it while the TV is idle, which
   can take a day, and every update starts over. It takes a few seconds and changes nothing else.
   Atrium also appears in the Google TV apps list.

### Make the Home button open Atrium

Google TV has no setting to change the default home app. Atrium includes an accessibility
service that brings Atrium back whenever the Google TV home appears.

1. In Android **Settings → System → Accessibility**, turn on **Atrium Home Button**.
   You can also reach Accessibility from **Atrium Settings → Remote and Home Button →
   Home Button Service**.
2. In Atrium, check **Remote and Home Button → Open Atrium with Home** is on.
   If the Settings list says **Service Off**, open **Remote and Home Button**.
   Atrium shows **Inactive** and focuses **Home Button Service**. Press Select
   to open Accessibility and enable **Atrium Home Button**.
3. Open Android Settings and press Home. Atrium should appear and stay in front.

If Home goes back to Google TV after testing, repeat step 1. On Android 14,
[force-stopping an app removes its accessibility service from the enabled list](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-14.0.0_r1/services/accessibility/java/com/android/server/accessibility/AccessibilityManagerService.java#L740-L772).
Reopening Atrium alone won't restore it. To check the service over ADB, run

```sh
adb shell dumpsys accessibility | grep 'Bound services:'
```

Look for **Atrium Home Button** in the output.

To enable the service over ADB instead of using the TV menu, first run
`adb shell settings get secure enabled_accessibility_services`. If the result is
`null`, run the command below. If other services are listed, use the TV menu
to keep them enabled. The command replaces the entire list.

```sh
adb shell settings put secure enabled_accessibility_services app.lumen.launcher/app.lumen.core.system.HomeOverrideService
```

[HOME_BUTTON.md](HOME_BUTTON.md) covers why this approach was chosen, the
alternatives, and how to test it.

### Add your own wallpapers

```sh
adb push my-photo.jpg /sdcard/Android/data/app.lumen.launcher/files/wallpapers/
```

Then pick it in Settings → Wallpaper. JPG, PNG and WebP work; 3840×2160 or 1920×1080
looks best.

### Add your profile picture

Google doesn't share a signed-in account's photo with other apps, so add your own:

```sh
adb push me.jpg /sdcard/Android/data/app.lumen.launcher/files/profile.jpg
```

It appears in Control Center the next time Atrium starts.

## Restore the original Google TV launcher

Atrium never modifies or disables the Google TV launcher by default, so restoring it is simple.
Start at step 1 and stop when things are back to normal:

1. **Turn off the redirect:** Atrium → Settings → Remote and Home Button → *Open Atrium with Home* → Off.
   Home now goes to Google TV.
2. **Turn off the service:** Settings → System → Accessibility → Atrium Home Button → Off.
3. **Uninstall Atrium:**
   ```sh
   adb uninstall app.lumen.launcher
   ```
   Or Settings → Apps → Atrium → Uninstall. This also removes the service.
4. **Only if you followed the advanced "disable Google TV home" route** in
   [HOME_BUTTON.md](HOME_BUTTON.md), re-enable it:
   ```sh
   adb shell pm enable com.google.android.apps.tv.launcherx
   adb shell pm enable com.google.android.tungsten.setupwraith
   adb reboot
   ```

**If the TV ever seems stuck:** ADB still works no matter what the screen shows. Connect with
`adb connect <ip>:<connect-port>` (or port 5555 on older software) and run steps 2–4. You can always reach Android Settings directly with
`adb shell am start -a android.settings.SETTINGS`. A factory reset (hold the button on the back
of the Chromecast) is the last resort and is never needed for the default setup.

## Project structure

```
app/                  Activity, HOME intent filters, navigation between screens, dependency wiring
core/designsystem/    Colors, type, spacing, liquid glass, focus-aware components (AppTile, MenuRow, …), wallpaper rendering
core/apps/            App discovery (PackageManager), icon/banner rasterizing, launching
core/settings/        DataStore-backed preferences, wallpaper model and library
core/system/          Home-button override (accessibility service), shortcuts into system screens
feature/home/         Home screen: stage, top row, Continue Watching, app grid, Control Center
feature/settings/     Settings screen, wallpaper picker, hidden apps
```

Dependencies only point inward: features depend on `core/*`; `core` modules don't depend on features.

## Development tips

- **Emulator:** create an *Android TV (1080p)* device with a Google TV system image in Android
  Studio's Device Manager. Use the arrow keys and Enter; hold Enter for options.
- **Logs:** `adb logcat --pid=$(adb shell pidof app.lumen.launcher)`
- **Screenshot:** `adb exec-out screencap -p > screen.png`
- **Reset Atrium's settings:** `adb shell pm clear app.lumen.launcher`
- **Custom font:** drop an `.ttf` into `core/designsystem/src/main/res/font/` and set `Family`
  in `Tokens.kt`; Inter or SF-like fonts fit the design.

## Cloud navigation tests

The **Android TV performance** GitHub Actions workflow runs the JVM and Python tests,
builds the R8 release APK and opens it on a fresh Android TV 14 emulator at 1080p.
Both releases and the 26 test packages build in parallel. Only preparation is
parallel. Navigation always runs sequentially on one emulator.
Draft updates compare against the previous push so an experiment measures just
that change. To compare several iterations with the same baseline, end a draft
push's head commit message with a `Benchmark-Base` trailer containing the full
40-character SHA of the previous revision or one of its ancestors.
For a three-way comparison, add a second trailer named `Benchmark-Previous`
with the full SHA of another previous revision. The candidate then runs
between the two references, starting with the base on odd runs and the
previous iteration on even runs. Use the per-build traces in `tv-results`
to compare all three. The change column always uses the base.
New, reopened and ready-for-review pull requests compare against
the target branch. Both build summaries record the exact revisions.
On pull requests both builds run on the same emulator with a clean install
for each. In a two-way comparison, odd workflow run numbers start with the base and even numbers start
with the candidate. Check the order in the job summary. Comparing both orders
can reveal bias from system caches or load changes. Each build gets a warm-up, three passes at normal animation speed and a left-edge focus test.
It installs 26 temporary TV apps to populate the grid, moves across the dock,
scrolls through four rows, then uses Back to return. It launches two neighboring
test activities with Select and verifies that Atrium regains focus after each
return. The launch targets are empty framework activities, so this measures launcher
behavior and excludes streaming startup. The separate Perfetto recording includes
SurfaceFlinger FrameTimeline events for inspecting presentation timing.
It checks that Atrium keeps window focus and records animation frames. TV listings stay off during
timing so recommendations arriving mid-run cannot skew the comparison. The script
then grants listings, force-stops the process for five cold launches and captures
a separate launch screenshot. Android disk caches stay warm. The report excludes
permission dialogs and any non-cold launches. First display and the app's
fully-drawn signal after initial focus are separate metrics. The latter depends
on Android logging the signal. Each requires at least three valid samples. A test-only
activity publishes six Watch Next entries with bundled art. The test verifies
the focused title, moves along Continue Watching and exercises transitions
between it and the grid three times. These samples are reported separately from the
listings-off scenarios. The test provider then advances all six playback
positions by one minute and resets them. Both builds must show 54 and then 55
minutes remaining on the first tile. Check `artwork.log` for actual requests
for posters after the initial load. The JPEG is bundled locally and each
program has its own stable URI. These counts measure provider reads, not
network speed. The separate `refresh.perfetto-trace` measures CPU during both
updates, including unrelated launcher work over the same ten seconds.

After timing, the candidate build also has to open
the menu on the third program, remove it and leave focus on the fourth.
The workflow saves XML snapshots before, during and after removal, plus
`after-removal.png` for checking the caption and progress bar.

Open the workflow run's summary for the timing table. The `tv-performance` artifact
retains screenshots, raw `gfxinfo` data, memory statistics and crash logs for
seven days. JVM reports are in `test-reports`. Open the separate navigation trace in Perfetto to inspect
thread scheduling, rendering and garbage collection during a sequence of remote presses.
The summary measures time from intended vsync to frame
completion. Pipelining can make this longer than one refresh even when the display
keeps up. Compare repeated runs of the same scenario. Software graphics and shared
runner load make an absolute 60 FPS pass/fail threshold unreliable here.

To reproduce on a disposable Android TV emulator, start the emulator, make it the
only connected device, and run from the project root with Python 3.9 or newer.
Set `ANDROID_HOME` to an SDK with platform 35 and build-tools 34.0.0, and put
`javac` and `keytool` on PATH. Use a fresh emulator each time as the test packages have a
temporary signing key and remain on the device until it is discarded.

```sh
python3 -m unittest discover -s tools
./gradlew testDebugUnitTest lintDebug :app:assembleRelease
python3 tools/tv_navigation.py
```

### Testing on a physical Chromecast

Keep cold launches on the emulator. On the TV, avoid `am force-stop` and
`am start -S` because they can [turn off the Home button](#make-the-home-button-open-atrium).
Use `adb install -r` for updates and open Atrium without `-S`. After testing,
press Home from Android Settings to verify the redirect still works.

For a presentation-time check on a Chromecast with Continue Watching populated,
open Atrium, focus the first dock tile, then leave the remote untouched and run
`python3 tools/measure_vertical.py SERIAL --runs 5`. This uses SurfaceFlinger
timestamps and reports frame gaps against the actual refresh period.

To isolate the dock boundary, stay on the first dock tile and run
`python3 tools/measure_vertical.py SERIAL --dock --warm-up --runs 12 --json dock-boundary.json`.
Each pass goes down to Continue Watching and straight back up. The file
keeps the warm-up separate. The first interval is the gap between the
first two displayed frames of a move. An empty `late_intervals` list
means every measured gap was within 1.5 refresh periods. This check
excludes the time between input and the first frame.

For horizontal moves, start on the first tile with at least three pinned apps.
Run `python3 tools/measure_dock.py SERIAL --runs 4` on each release with the
same apps in the same order. Each pass moves right twice and left twice.
The first line measures intervals between frames presented on screen. The
second reports Android's rendering deadlines and 95th percentile frame time.
Run once to warm the rows before comparing steady performance. Keep the
first pass separately to check how newly loaded artwork affects navigation.

For continuous dock movement, run
`python3 tools/measure_dock.py SERIAL --continuous --runs 5 --json dock.json`.
This runs a warm-up, then repeats the same four directions with a 100 ms
pause after each input command instead of 260 ms. The command itself also
takes time. Keep these results separate from the default test, which can
include idle time after an animation settles. Both measurements keep all
presentation gaps, including unrelated redraws after a pause.

### Checking artwork refreshes

A playback update should change the progress bar and caption without downloading
the same poster again. The JVM tests in `ProgramTest` update and reverse a full
twelve-item row, fail if the loader runs, and separately count how many distinct
sets of artwork enter the decoder. They also check that a failed download cannot
shift another program's image into the wrong slot.

For a device check, open a program from Continue Watching, advance playback,
then return Home after the app publishes the new position. Verify the elapsed
bar, remaining time and title together. Repeat with the network disconnected
to check cached artwork. Each compressed image is limited to 3 MiB. If the
poster is unavailable or too large, Atrium tries the app's landscape thumbnail.
A successful empty provider response clears that app's programs. A failed
query keeps its previous entries until the next successful refresh.

### Frame pacing and compilation

The release includes Atrium-specific Android Runtime baseline profile rules in
`app/src/main/baseline-prof.txt`. Android can precompile startup, input and
rendering code during idle optimization. CI explicitly installs each build's
profile and runs `speed-profile` compilation on the emulator before testing.

The **Display pacing** table uses three separate rapid-navigation Perfetto
traces per build. Each starts at the left of the dock. The comparison uses the
median of the three results for each metric, giving each trace equal weight.
Inspect individual traces for outliers, especially pauses around the clock
changing. Only compare builds from the same runner.
It joins Atrium surface frames to the display frames that presented them, excludes
the initial one-second wait and counts each presentation once. FPS is the number
of intervals divided by elapsed time, including stalls between the first and last
frame. This workload includes pauses between remote presses. Inspect
`presented.csv` for timestamps or run `python3 tools/display_pacing.py /path/to/trace_processor_shell`
from a directory containing the extracted `tv-results` folder. CI uses Perfetto
v60.0. Use the same emulator, graphics backend and input sequence when comparing
results. A real Chromecast has a different GPU and display pipeline.

The remote table pairs each injected key-down with the first presented launcher
frame started after the key reached the app. Each `navigation*.keys.csv` file
separates input delivery time from the subsequent wait for presentation. This
is a proxy for response. It cannot verify which pixels changed or include
Bluetooth latency. If any trace lacks a complete set of 14 key pairs and
presentations, the summary omits the remote comparison.

The CPU table uses scheduler events within those same first and last presentations.
It divides each thread's running time by the interval count. This helps separate
UI work from the software renderer. Neither number is a frame duration.

On the Android TV emulator the rendering table also reports OpenGL draw calls,
the combined area of layers redrawn and time inside `rcCreateSyncKHR encode`.
These are averages per HWUI draw, including frames that never reached the
display. A cached texture can be drawn without rebuilding it. Layer area only
counts rebuilds and does not measure total GPU work. Driver sync is elapsed
time and can overlap other work. Do not add it to CPU time.

The screenshot table compares exact PNG files for the first grid row, deep scroll
and both app returns. A difference calls for inspecting the artifact, since the
emulator can also capture an animation before it settles. Home's live clock and
provider content are excluded.

## Startup and frame pacing

See the [Chromecast performance history](CHROMECAST_PERFORMANCE.md) for measured results across releases.

During a cold app scan, Atrium shows its mark on the first frame while it
prepares the saved arrangement. This frame is the first display. The separate
fully drawn measurement waits for the Home screen to request focus. Returning
to an existing Home skips the launch mark. For each cold launch, the emulator
also saves Android's frame timings in `startup-frames-<trial>.txt` alongside
the launch log. On a fresh start with dock focus, the clock and grid labels
wait two frames so the visible tiles can draw first. During the scan, apps
can share a rendered tile bitmap only after a full pixel comparison.

The launcher's nonessential work waits for smooth frames at the current TV
refresh rate. During navigation, provider refreshes and speculative downloads
give the remote a brief head start. Continuous input can defer a refresh for
up to 700 ms. While moving, the dock samples its blurred background at up to
480 pixels across, including at native 4K. The resting dock stays sharp.
When moving between dock tiles, focus starts immediately. The cached
backdrop waits for the outgoing recommendations to fade before changing
the glass. A quick reversal cancels the pending background change.
On Android 13 and later, the stationary dock blends opaque backdrops in
a small software bitmap during fades to avoid an extra GPU render pass.
Repeated late frames during movement reduce the sample width to 320 pixels.
The controller measures existing dock draws without scheduling extra frames.
During fades and scrolling in this reduced mode, the renderer interpolates colors
from a grid over the opaque blurred backdrop. At rest it draws the original
bitmap. Twelve consecutive on-time frames restore the higher budget. The rim and tiles stay at full resolution. The controller runs
independently of the optional performance recorder. Leaving Home clears
inactive stage images and scratch buffers without recycling visible art.

Held directions use the remote’s repeat timestamps. Atrium rejects queued
repeats older than 160 ms and clears held state on pause. A new tap always
gets through. The emulator test sends a 750 ms hold with eight repeats and
checks the focused tile before and after reversing. After the measured runs,
it exercises the candidate through three standby cycles and checks process
survival and focus after wake. If the stock launcher takes over, the test
records that result and reopens Atrium before checking input. Finally it
saves two motion screenshots in the recovery directory for visual review.

The paired CI run adds a regression table to the job summary. It compares
the candidate with every reference using medians across the same runs.
GitHub flags a warning when a slowdown exceeds both an absolute and a
relative limit in `tools/tv_regressions.py`. For example, median input
latency must increase by at least 8 ms and 10%. Missing trials fail the
check. Review warnings against the raw data and repeat on hardware before
drawing conclusions about small differences.

## Performance on your TV

Use Atrium normally, then open **Atrium Settings → System → Performance**.
Recording starts automatically. The screen shows a snapshot, so reading it
doesn't add frames to the report. For a fresh test, select **Clear measurements**
twice, return Home, and use the remote as usual. A photo of that page is enough
to share the results. **Record Home performance** turns collection on or off.

- The last 1,800 valid Home frame reports stay in a fixed-size buffer on this TV.
  Atrium checkpoints the buffer in private, non-backed-up storage when Home pauses
  or you open Settings. Forced stops can lose the current session. Nothing is
  uploaded. There are no app names, titles, raw key codes or absolute times.
- **Over deadline** counts frames whose Android frame duration exceeded the app
  deadline, falling back to one refresh on older TVs. **Missing frame reports**
  counts callbacks Android skipped, which is separate from missed deadlines.
- **P95** is the duration at or below which 95% of samples fell, rounded to the
  nearest millisecond. Directional rows cover frames starting within half a
  second of the latest directional press. Draw and GPU timings are separate
  Android measurements. GPU timing requires Android 12 or later. A dash means
  there were no valid samples.
- **Display** shows the refresh rate when recording began and the matching
  frame period. **App heap** shows managed memory in use and its limit when
  the report was taken. This excludes GPU and native allocations. Neither
  value is saved to disk.
- **Remote · median / P95** estimates the interval from a D-pad event to completion
  of the first frame with an intended vsync at or after dispatch. It excludes
  repeats and waits over a second for a frame to start. A later key can replace
  a pending sample. The frame may still be part of an earlier animation.
- These timings measure work in Atrium's window. They cannot establish presented
  FPS, panel latency or how long another app takes to start streaming. Use the
  SurfaceFlinger check above for display timing.


### Comparing modes on a physical TV

For each mode, clear measurements and start from the first dock tile. Move
right three times and left three times. Go down through the grid, then return
with Up. Repeat five times with normal taps and then try holding a direction.
Open Performance and compare the remote median, P95, over-deadline fraction,
and GPU time with the same route in the other mode. Keep the same display
mode and apps for both passes. If GPU time often exceeds the refresh period,
Performance Mode is worth trying. The launcher leaves this choice to you.
