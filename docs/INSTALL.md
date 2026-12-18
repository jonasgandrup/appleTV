# Install and development

How to build Atrium, put it on a Chromecast with Google TV, and take it off again.
[Back to the overview](../README.md).

## Requirements

- JDK 17 or newer
- Android SDK with platform 37.1 and build-tools (Android Studio installs these, or use the command-line tools below)
- `adb` (from Android SDK platform-tools)

### Installing the SDK without Android Studio (macOS)

```sh
brew install --cask android-commandlinetools
export ANDROID_HOME="$(brew --prefix)/share/android-commandlinetools"
sdkmanager "platform-tools" "platforms;android-37.1" "build-tools;36.0.0"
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

Settings → About Atrium shows which build is on the TV, like `0.1.0 (52 · a1b2c3d)`: the number of
commits and the commit it was built from. The build number Android sees stays the same, so any
build, older or newer, installs over any other.

### Sign every build with the same key

Android only installs an update signed with the same key as what's installed. Getting past that
means uninstalling, and uninstalling loses all of Atrium's settings: favorites, folders, wallpapers.
Nothing is backed up.

Builds are signed with your computer's debug key unless you name another, and every computer has a
different one. So keep a copy of the key your installed Atrium was signed with, and sign every build
with that copy. Once, on the computer you've been installing from:

```sh
mkdir -p ~/keys && cp ~/.android/debug.keystore ~/keys/atrium.keystore
echo "atrium.signing.storeFile=$HOME/keys/atrium.keystore" >> ~/.gradle/gradle.properties
```

Back up `~/keys/atrium.keystore` somewhere safe, like a password manager, and put the same line in
`~/.gradle/gradle.properties` on any other computer you build on. It stays out of the repository.
For a key of your own rather than a copied debug key, also set `atrium.signing.storePassword`,
`atrium.signing.keyAlias` and `atrium.signing.keyPassword`.

**If `adb install` ever says `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, don't uninstall.** It means the
build was signed with another key: point `atrium.signing.storeFile` at the right one and build again.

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
service that brings Atrium back whenever the Google TV home appears. To turn it on:

- **On the TV:** Atrium → Settings → *Home Button Service* → turn on **Atrium Home Button**.
  (Or Settings → System → Accessibility → Atrium Home Button.)
- **Or over ADB:**
  ```sh
  adb shell settings put secure enabled_accessibility_services app.lumen.launcher/app.lumen.core.system.HomeOverrideService
  adb shell settings put secure accessibility_enabled 1
  ```
  This **replaces** the list of enabled accessibility services. If you use others (e.g. Button
  Mapper), first run `adb shell settings get secure enabled_accessibility_services` and append
  Atrium's entry with a `:` separator.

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

1. **Turn off the redirect:** Atrium → Settings → *Open Atrium with Home* → Off.
   Home now goes to Google TV.
2. **Turn off the service:** Settings → System → Accessibility → Atrium Home Button → Off.
   Or: `adb shell settings delete secure enabled_accessibility_services`
   (this clears *all* enabled services; re-add any others you use).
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
core/apps/            App discovery (PackageManager), icon/banner rasterizing, launching, programs from the TV provider
core/settings/        DataStore-backed preferences, and how they're written down
core/wallpaper/       The wallpaper model, and wallpapers and the profile picture on disk
core/system/          Home-button override (accessibility service), device status, shortcuts into system screens
feature/home/         Home screen: stage, top row, Continue Watching, app grid, Control Center
feature/settings/     Settings screen, wallpaper picker, hidden apps
build-logic/          What every module builds with: SDK levels, Java version, Compose
```

Dependencies only point inward: features depend on `core/*`; `core` modules don't depend on features.
`core/wallpaper` depends on nothing, and the design system depends on nothing but it.

SDK levels and the Java version are set once, in `build-logic/convention/src/main/kotlin/AndroidConventions.kt`.

### Home screen performance

- `ProgramRows` schedules reads when focus settles or Android reports a change. Watch Next
  and preview notifications are tracked separately because some TVs send only one of them.
- `WatchNextReader` normally queries all visible TV apps in one pass. If a provider omits
  package names or rejects the query, Atrium falls back to asking for one app at a time.
- `ProgramTileLoader` shares a budget across both rows, from download through rendering.
  Low-memory TVs process at most two tiles at once. Other devices process up to four.
  A playback position update reuses the poster and its color sample. The UI draws the progress bar.
- The glass dock keeps its current fade moving until the next backdrop is ready. Test this by
  pressing Left and Right quickly and pausing on a tile. The background should settle on that
  tile, and a progress update should leave focus on the same program.

## Checking a change

```sh
./gradlew testDebugUnitTest lintDebug assembleRelease
```

Runs the unit tests, lint and a release build with R8. GitHub runs the same on every push (see
`.github/workflows/build.yml`). Lint reports nothing today, so anything it finds is new. The tests
cover what can be decided without a TV: when rows of programs are read, which programs make up
Continue Watching and what their tiles say, how settings are saved, how the home screen is
rearranged, which apps are listed, and what the Home Button service does with Home and with the
stock home. Some run on Robolectric, an Android that runs on the computer, and one of them drives the
real home screen with the arrow keys, with stand-in apps, to check where focus lands after each
action. Their first run downloads Robolectric's copy of Android. How it looks and feels still needs
the TV.

## Development tips

- **Emulator:** create an *Android TV (1080p)* device with a Google TV system image in Android
  Studio's Device Manager. Use the arrow keys and Enter; hold Enter for options.
- **Logs:** `adb logcat --pid=$(adb shell pidof app.lumen.launcher)`
- **Smoothness:** `scripts/jank.sh` walks the home screen the same way every time and prints how many
  frames were janky, so you can run it before and after a change on the same TV and compare.
  `scripts/jank.sh --by-hand` counts while you use the TV yourself.
  Use `scripts/jank.sh --as-installed 5` to skip forced compilation for five rounds.
  Keep the TV, permissions, installed apps, wallpaper and starting tile the same for both builds.
  The release APK includes hand-written Baseline Profile rules for startup and navigation.
  Actual compilation depends on Android and how the app was installed.
- **Returning home** — Run `scripts/return-home.sh` to time five trips from Android Settings
  back to Atrium. Android's activity start wait time excludes the remote and can end before
  artwork is ready. This test leaves the Home Button service running.
- **Screenshot:** `adb exec-out screencap -p > screen.png`
- **Reset Atrium's settings:** `adb shell pm clear app.lumen.launcher`
- **Custom font:** drop an `.ttf` into `core/designsystem/src/main/res/font/` and set `Family`
  in `Tokens.kt`; Inter or SF-like fonts fit the design.
