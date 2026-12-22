# Chromecast performance history

## 20 December 2026 · Dock pacing

Chromecast with Google TV, Android 14, 59.94 Hz. Each release used Android's
speed compilation, the same apps and the same dock order.

### Full navigation runs

| Measurement | Original main (`36ba426`) | Artwork refresh (`af35f08`) | Dock fix |
|---|---:|---:|---:|
| Home ready after a warm restart | 1,037 ms | 716 ms | 619 ms |
| Dock to Continue Watching | 467.1 ms | 266.9 ms | 250.3 ms |
| Median directional input to frame | 60.4 ms | 51.6 ms | 51.0 ms |
| Median horizontal input to frame | 67.7 ms | 49.3 ms | 56.3 ms |
| Vertical FPS | 56.3 | 55.9 | 59.5 |
| Dock FPS | 59.2 | 53.6 | 54.5 |
| Dock frames Android marked as janky | 2.7% | 7.8% | 5.1% |

Compared with the original main build, Home reached initial focus 40% sooner
and the transition to Continue Watching took 46% less time. Horizontal input
reached the next frame 17% sooner. The original dock still had fewer uneven
frames. The dock fix's fifth pass included a 333.7 ms gap near the end of the
sequence. Its cause is unknown. The full results include that gap.

### Dock-only retests

| Measurement | Artwork refresh | Dock fix |
|---|---:|---:|
| Dock FPS | 54.1 | 57.1 |
| 95th percentile frame gap | 33.4 ms | 16.7 ms |
| Longest frame gap | 66.7 ms | 33.4 ms |
| Dock frames Android marked as janky | 26/385 (6.8%) | 19/412 (4.6%) |
| Median horizontal input to frame | 51.6 ms | 55.1 ms |

The fix gives the tile lift priority over the cached backdrop fade, reuses
the first frame and blends the glass in a small bitmap. The retest showed
smoother movement than the artwork refresh, with a 3.5 ms increase in median
horizontal response time. Five rapid Right taps followed by four Left taps
landed on the second tile. One more Left returned to the first tile.

### How to compare future builds

- Use the [physical TV tests](INSTALL.md#testing-on-a-physical-chromecast) on the same display and app order.
  Run one warm-up and five measured passes. Each dock pass goes right twice
  and left twice. Only the full runs interleave two Down and two Up taps.
  Dock FPS includes gaps between taps. Vertical timing isolates each move.
- Keep force-stop trials on the emulator to preserve Atrium Home Button.
  For warm returns on the TV, measure from pressing Home in Settings until
  the dock has focus. Report the median of five returns separately from the
  restart numbers above.
- For input, use three Perfetto traces of 14 injected taps each. Move right
  three times, left three times, then repeat two Down and two Up taps twice.
  Take the median of the three trace medians. Timing ends at the first
  presented frame that began after input delivery. Bluetooth and panel
  latency are excluded. Small differences can vary between runs.

The dock fix was verified on the TV before commit. Its tested APK has SHA-256
`3ade937a7901ddc97e893489a72343f667e7ad82bc5bbf59ac263b3139615930`.

## Cloud rendering trials against `a8813a2`

The display in the hardware runs above refreshes at 59.94 Hz. It has about
16.68 ms per refresh. The following measurements isolate CPU work in Android
software drawing and Kotlin. They exclude Compose scheduling, texture uploads,
GPU work, display presentation and remote input. They cannot establish a change
in FPS or input latency.

### Reproduce the comparison

For this historical comparison use the test harness at `90239bf` with
`a8813a2` in its history and the normal Android build prerequisites.
Run separately from other builds.

```sh
./gradlew -I tools/render_bench.gradle :core:designsystem:testDebugUnitTest --tests '*RenderBench'
```

The opt-in Gradle script loads the two original source files from Git into the
test build. Robolectric 4.14.1 runs Android 14 native graphics on the host.
Each comparison uses the same seeded artwork and shuffles the order of the
two implementations. It warms up for five batches, then takes the median
of 15 batch averages. Each batch contains 144 dock draws, 12 first draws or
36 blurs. Recording uses nanoseconds per operation.

### What changed

- Combining the tint and reflections once removed two gradient draws per
  frame. Caching the rounded crop of the outgoing image also saved one
  resampling pass on subsequent horizontal frames. A changed image,
  position, scale or corner radius invalidates that crop.
- Building the caches synchronously made the first draw slower. The dock
  now prepares both sizes on a worker and uses the existing animated shader
  until ready. The prepared test excludes worker setup. The cold test
  deliberately includes construction to track that cost. It does not time
  the shader. At 480 × 54 and 320 × 36, five ARGB buffers per size need
  about 731 KiB total at peak, compared with about 304 KiB for the original
  three buffers at the larger size. Each cache also references one source.
- For artwork blur, trials compared division, constant-radius loops,
  reciprocal multiplication and integer lookup tables. Tables preserved
  the original floor division exactly and performed consistently across
  sizes. Sharing the three production tables costs about 47 KiB.
- The blur must match byte for byte. The dock test checks every pixel of
  48 frames per case, including moving the dock during a fade and changing
  the corner radius. Alpha matched exactly. The largest RGB difference
  weighted by alpha was 3 out of 255. The resting glass, sharp rim, focus
  animation and remote repeat timings are unchanged.

### Results

Median of three run medians in milliseconds on a Linux x86-64 cloud host.
Negative changes mean less time. The larger prepared first draw varied from
11% faster to 0.5% slower. Treat it as inconclusive. The moving and overlap
tests exercise the software lens directly. The initial candidate used it
during vertical movement only under frame pressure. The follow-up uses
it as soon as the buffers are ready for opaque stage art.

| CPU operation | Base | Candidate | Change |
|---|---:|---:|---:|
| Blur 160 × 90 | 0.625 | 0.451 | -27.9% |
| Blur 96 × 54 | 0.230 | 0.173 | -24.9% |
| Blur 192 × 108 | 0.906 | 0.684 | -24.5% |
| Dock 480 × 54 fade | 0.314 | 0.101 | -67.9% |
| Dock 480 × 54 move | 0.223 | 0.080 | -64.3% |
| Dock 480 × 54 overlap | 0.285 | 0.153 | -46.4% |
| Dock 480 × 54 prepared | 0.856 | 0.797 | -6.8% |
| Dock 480 × 54 cold | 0.686 | 1.307 | +90.6% |
| Dock 320 × 36 fade | 0.138 | 0.045 | -67.2% |
| Dock 320 × 36 move | 0.105 | 0.038 | -63.6% |
| Dock 320 × 36 overlap | 0.139 | 0.072 | -48.1% |
| Dock 320 × 36 prepared | 0.342 | 0.274 | -19.8% |
| Dock 320 × 36 cold | 0.337 | 0.675 | +100.0% |

### Android TV emulator comparison

Original `a8813a2` and candidate `76bff22`, R8 releases, Android TV 14
x86 at 1280 × 720, SwiftShader and software CPU emulation without KVM.
Seven fixture apps, listings disabled, same emulator and app data. This
machine often took longer to complete a single frame than the whole 145 ms
dock fade. Every measured frame missed its deadline. Android can skip
intermediate animation frames under these conditions.

For each pass, inject Right, Right, Left, Left three times in a single
`cmd input keyevent` call. Allow three seconds to settle. Count consecutive
SurfaceFlinger presentations for the activity after the gfxinfo reset,
including gaps within the pass. Never bridge two passes. Reproduce the
sequence from the first dock tile with at least three apps in view, after
warming the apps and dismissing any prompts.

```sh
python3 tools/measure_dock.py emulator-5554 --rapid --runs 5
```

The first set ran the candidate first. The second reversed that order.
Each five-pass set followed one unmeasured burst. The three-pass exploratory
runs and post-install warmups are separate from these sets. An earlier
console-key trial failed to produce reliable input and was discarded.
The launcher had focus after startup even when Android's launch wait timed out.

| Rapid horizontal navigation | Original | Candidate |
|---|---:|---:|
| FPS, first five passes | 4.981 | 5.163 |
| FPS, second five passes | 4.844 | 4.490 |
| Presentation intervals, all ten | 286 | 299 |
| FPS, total intervals / total time | 4.912 | 4.827 |
| Median of ten pass FPS values | 5.153 | 5.240 |
| p95 presentation gap | 409.9 ms | 384.9 ms |
| Worst presentation gap | 3,686.9 ms | 995.4 ms |
| Median HWUI frame completion | 246.4 ms | 291.4 ms |
| p95 HWUI frame completion | 579.9 ms | 659.0 ms |

The long pause in the original is included. Its cause is unknown. A separate
slower sequence using individual input commands and 350 ms sleeps gave
different results. Median HWUI completion fell from 361.2 to 341.9 ms over
three four-tap dock passes and from 446.6 to 387.5 ms over two Down/Up passes.
HWUI duration includes queued work and does not measure displayed FPS.
Input-tagged frame durations also varied and cannot isolate a press from
its release or measure remote-to-display latency.

There is no consistent end-to-end speedup on this emulator. Use the physical
test protocol above before drawing conclusions about Chromecast performance.

## Rendering changes since `perf/frame-pacing` (`90239bf`)

The following tests compare `90239bf` with the rendering changes in
`5f3687c` and `57fee8a`, using the harness in `59c1592`.

The baseline already caches the outgoing dock crop and its lighting.
The new version reuses the blend visible behind the dock. During an opaque
horizontal fade it submits one transparent lighting texture and a sharp rim.
The dock observes the fade boundaries while the stage tracks frame pressure.
This skips repeated blending, cropping and uploading of the dock image.
At rest the original refracting shader returns. Scrolling over the darker
grid still needs a separate sample. A moving crop now goes straight into
the next output buffer.

All three moving buffers per size are now allocated on the worker. At
480 × 54 and 320 × 36, total dock pixel storage after preparation goes from
439 KiB to 686 KiB, including the new overlay. Peak storage falls from
731 KiB to 686 KiB once both sizes have been used. These figures exclude GPU
copies. The dock no longer holds the two outgoing source images.

Focus updates change the tile highlight layer's opacity. This costs one
extra layer per tile and avoids re-recording gradients on every spring tick.
Adjacent grid tiles use direct left/right focus targets within a row.
The backdrop observes focus outside composition. No timing constants, tile
sizes, repeat thresholds or performance mode defaults changed.

### CPU comparison

Run three times with the baseline in the local Git history. The render
tests are opt-in and do not ship in the APK.

```sh
./gradlew --max-workers=3 -I tools/render_bench.gradle -PrenderBase=90239bf \
  :core:designsystem:testDebugUnitTest --tests '*RenderBench' --tests '*PixelBlurTest'
```

Median of three run medians in elapsed milliseconds per operation on a
Linux x86-64 host with JDK 17 and Robolectric native graphics on Android 14.
Each run shuffles the two versions within each batch. Five warm-up batches
precede 15 timed batches. The measurements include host scheduling noise.
They do not measure emulator FPS or Chromecast hardware.

| Operation | Before | After | Change |
|---|---:|---:|---:|
| Opaque stage blur, 160 × 90 | 0.5370 | 0.3584 | −33.3% |
| Opaque grid blur, 96 × 54 | 0.1705 | 0.1317 | −22.7% |
| Opaque window blur, 192 × 108 | 0.7192 | 0.5533 | −23.1% |
| Grid backdrop including scaling and color correction, opaque | 1.0483 | 0.9298 | −11.3% |
| Grid backdrop, translucent | 0.9989 | 0.9993 | +0.0% |
| Horizontal dock fade including 1840 × 208 blit | 1.2592 | 0.8483 | −32.6% |
| 480 × 54 move | 0.0854 | 0.0872 | +2.2% |
| 480 × 54 simultaneous move and fade | 0.1861 | 0.1606 | −13.7% |
| 480 × 54 prepared first draw | 0.7105 | 0.4439 | −37.5% |
| 480 × 54 construction and first draw | 1.2279 | 1.0104 | −17.7% |
| 320 × 36 move | 0.0377 | 0.0388 | +3.0% |
| 320 × 36 simultaneous move and fade | 0.0739 | 0.0704 | −4.7% |
| 320 × 36 prepared first draw | 0.2887 | 0.1798 | −37.7% |
| 320 × 36 construction and first draw | 0.2836 | 0.4738 | +67.1% |

The horizontal test compares 24 full-size composites on blurred backgrounds.
The largest channel difference was 3/255. Timings exclude the common stage
draw, worker preparation and rim, and include the full-size software bitmap
draw for both versions. Previous timings that only measured the small crop
are not comparable. The other dock rows measure the moving lens alone.
All movement and overlap pixels matched. Both implementations now construct
the lens outside the timed batch for the prepared case. Construction timings
varied, especially at 320 × 36 (−21%, +67%, −4% in individual runs).
Pure vertical sampling was slightly slower in these runs.

The opaque blur sums red and blue in separate 16-bit lanes. Translucent
pixels retain premultiplication and larger windows use the original loop.
The reference convolution covers the maximum packed radius and the first
larger radius. Stage and grid color correction now reuse the blur array,
avoiding 76.5 KiB of array allocations per pair. All tested blur pixels and
the 16 opaque/translucent grid outputs matched exactly.

### Android TV comparison against `90239bf`

Android TV 14, x86, 1280 × 720, 60 Hz. Both R8 releases used speed
compilation on one software emulator with SwiftShader and no KVM. The
emulator kept its data and the same seven test apps. TV listings were
off for both runs. TV recommendations, Google search, Play Store and
Play services were disabled on this disposable emulator.

Start on the first dock tile. Warm the first three dock tiles, enter
the grid, move right, move left and press Back. With the new timing
script, run the following against each installed release, giving
each a separate output file.

```sh
python3 tools/measure_dock.py emulator-5554 --rapid --runs 5 --json timings.json
```

The two comparisons ran in opposite orders. The first started with the
baseline. The optimized build stayed installed between sets. The baseline
was reinstalled and warmed again before its second set. Each five-pass
set started with one additional unmeasured warm-up burst. Each pass
sends Right, Right, Left, Left three times in a single command and
allows three seconds for settling. Pooled FPS uses every presentation
interval within each pass, including long gaps. A clock refresh or
other late redraw can add a gap after input stops. Android's HWUI
counters and SurfaceFlinger presentations are separate measurements.

| Rapid horizontal navigation | Before | After |
|---|---:|---:|
| First set FPS | 4.852 | 6.889 |
| Second set FPS | 7.289 | 7.104 |
| First set p95 gap, ms | 381.9 | 273.1 |
| Second set p95 gap, ms | 283.2 | 261.7 |
| Measured passes | 10 | 10 |
| Presentation intervals | 334 | 315 |
| Pooled FPS | 5.784 | 6.994 |
| Median pass FPS | 5.739 | 7.016 |
| Median presentation gap, ms | 145.7 | 126.2 |
| p95 presentation gap, ms | 335.0 | 271.8 |
| Worst gap, ms | 2,878.0 | 1,800.3 |
| Median HWUI completion, ms | 269.8 | 213.5 |
| p95 HWUI completion, ms | 573.5 | 436.0 |
| Android janky frames | 327/327 | 313/313 |

The pooled rate improved by 20.9%, but the second set favored the
baseline by 0.19 FPS. The large change in the baseline itself makes
an FPS gain inconclusive. The p95 presentation gap and median HWUI
completion time fell in both sets. Android marked every app frame
late. Median completion took longer than the 145 ms dock fade on
both builds, so the emulator can skip intermediate animation frames.
Physical Chromecast FPS and remote latency remain unmeasured.

The five settled views were the first and second dock tiles, the first
and second grid tiles and the return to the dock. All RGB pixels outside
the clock and its shadow matched in every pair. The final screenshots
after the rapid runs also matched outside that area. The comparison used
the upper-right 200 × 110 pixels as the status area.

Two extra checks on the optimized build ran outside the timed samples.
In the five-tile grid row, four Right taps reached Settings and four Left
taps restored the first tile. With TV listings enabled and six programs
from the test provider, Down and Up from the second Continue Watching
program restored the same program and progress display pixel for pixel.
Back restored the first dock tile.

## Second rendering pass against `7dca6cd`

The second pass (`f9d3dcf`, `bd2005c`, tests in `ac398ef`) keeps the
same poster sizes, glass shape, focus motion and animation timings.

- For opaque images that cover the entire dock, drawing the new crop
  preserves the previous rounded alpha mask. Each of the three rotating
  buffers tracks its own radii. A clipped crop or a changed radius
  forces a clean redraw. This adds no new bitmap.
- Opaque blur reads consecutive rows. Both passes transpose on write,
  so the second restores the original orientation without an extra copy.
- Continue Watching skips its unused 192 × 108 ARGB backdrop images.
  This removes 81 KiB of pixel storage per distinct poster, or 486 KiB
  for six and 972 KiB for twelve. Top Shelf still prepares its glows.
- Poster selection reads each candidate header once. An opaque sRGB
  ARGB decode at the correct size can skip a redundant bitmap draw.
  The reader fills bounded chunks directly and retains the 3 MiB cap.

### Paired software tests

Run three times with the emulator off. The baseline must be available
in local Git history. Use the same JDK and host for both versions.

```sh
./gradlew --no-parallel --max-workers=2 -I tools/render_bench.gradle -PrenderBase=7dca6cd \
  :core:designsystem:testDebugUnitTest --tests '*RenderBench.glass' \
  --tests '*RenderBench.movingMask*' --tests '*RenderBench.artwork' \
  --tests '*PixelBlurTest' :core:apps:testDebugUnitTest --tests '*ArtworkBench'
```

Elapsed **microseconds** per operation, median of three run medians.
Each trial shuffles the two versions and uses five warm-up batches and
15 timed batches. The reads start from an in-memory stream and exclude
network and decode. The glass tests isolate the moving lens. The
changing-radius case alternates the radius every frame to invalidate
the mask. The prepared case excludes construction. The cold case
includes it. These tests run on Linux x86-64, JDK 17, Android 14 native
graphics under Robolectric.

| Operation | Round 1 | Round 2 | Change |
|---|---:|---:|---:|
| Read 48 KiB | 21.66 | 15.64 | -27.8% |
| Read 256 KiB | 67.12 | 47.68 | -29.0% |
| Read 3072 KiB | 1603.36 | 965.96 | -39.8% |
| Blur 160 × 90 | 355.62 | 357.05 | +0.4% |
| Blur 96 × 54 | 135.89 | 124.86 | -8.1% |
| Blur 192 × 108 | 605.67 | 504.68 | -16.7% |
| Dock 480 × 54 move | 89.55 | 76.37 | -14.7% |
| Dock 480 × 54 move + fade | 162.91 | 146.97 | -9.8% |
| Dock 480 × 54 changing radius | 154.41 | 153.77 | -0.4% |
| Dock 480 × 54 prepared | 215.18 | 209.28 | -2.7% |
| Dock 480 × 54 cold | 1117.74 | 1105.55 | -1.1% |
| Dock 320 × 36 move | 40.08 | 34.98 | -12.7% |
| Dock 320 × 36 move + fade | 74.96 | 67.00 | -10.6% |
| Dock 320 × 36 changing radius | 69.58 | 68.36 | -1.8% |
| Dock 320 × 36 prepared | 178.92 | 182.26 | +1.9% |
| Dock 320 × 36 cold | 545.60 | 559.61 | +2.6% |

Both dock sizes took less time to move with a fixed radius in all
three runs, with and without a simultaneous fade. The 160 × 90 blur
was effectively unchanged. The smaller cold dock was 2.6% slower by
the median, with mixed individual results. The 3 MiB read varied from
68% faster to 91% slower. Treat that size as inconclusive.

The stress test compared 192 frames pixel for pixel across both sample
sizes, including partially clipped frames, changing height, radius and
fade. The decoder tests compared small and large outputs from five
fixtures including letterboxed, translucent and subsampled artwork.

### Android TV checks

The updated APK installed in place on the same Android TV 14 emulator
with six test programs. Android's network service crashed twice in setup.
The first navigation run lost its focused window and Android closed
Atrium during system service timeouts. The emulator's remote and Cast
services were disabled during recovery. On retry, six settled views
matched the saved first-round captures outside the clock and its shadow
(upper-right 200 × 110 pixels). Both Continue Watching selections, the
grid and the restored selection matched over the entire image.

The new vertical smoke test starts on the first dock tile with Continue
Watching visible. It sends Down, Down, Up, Up three times per pass.

```sh
python3 tools/measure_dock.py emulator-5554 --rapid-vertical --runs 1 --json vertical.json
```

After the warm-up and one measured pass, focus returned to the first
tile. All 24 measured app frames missed their deadlines on software
emulation. There is no paired FPS result for this round. Physical TV
performance remains unmeasured.

## Round 3 · Why rapid vertical navigation missed deadlines

The original 24-frame capture has Android jank totals and completion times
(139–651 ms) but lacks individual pipeline timestamps. It cannot tell us
where each of those 24 frames was delayed. To reproduce the issue, run the
following on both releases from the first dock tile with Continue Watching
visible, after the launcher has settled.

```sh
python3 tools/measure_dock.py emulator-5554 --rapid-vertical --runs 4 --json vertical.json
```

Each four-pass set warms up once, then repeats Down, Down, Up, Up three times per
pass. It records SurfaceFlinger gaps separately from HWUI frames. For
each completed, unflagged HWUI record in the reset window, the JSON
includes four elapsed intervals in `stages_ms`. Missing or nonmonotone
timestamps give a null entry. The intervals include time spent waiting.

| Interval | Android timestamps | Interpretation |
|---|---|---|
| Before input | IntendedVsync → HandleInputStart | Frame start delay, including scheduling or earlier work |
| UI | HandleInputStart → SyncQueued | Input phase through animation, traversal and recording |
| Queue wait | SyncQueued → SyncStart | Waiting for the render thread |
| Render to completion | SyncStart → FrameCompleted | Synchronization, rendering, buffer and completion waits |

The input phase is a frame marker. It does not time the remote key's
delivery. The last interval is also broader than GPU execution. Compare
against each frame's own `FrameDeadline` because Android can adjust the
deadline after stalls. The two late counts are cumulative. The app and
display have different histories and may have different sample counts.
Focus checks now query current displays, excluding window history from
a previous Android input timeout.

### Setup and control

Same Android TV 14 x86 emulator, 1280 × 720, nominal 60 Hz, two guest
cores, no KVM, SwiftShader, six local Watch Next programs. Round 2
(`ea6b190`) ran first, then the R8 release built from the app code at
`88a933c`, installed in place. The installed round 2 SHA-256 matched
the saved release. Then the order was reversed for another four passes
per release, with the previous version installed in place last. Both
used the same local debug certificate. No builds ran during timed passes.
The first attempted warm-up timed out
during Android startup with system input timeouts and missing listings.
It yielded no measured pass.

A separate full-screen Android View continuously moved a single solid
rectangle using `postInvalidateOnAnimation`. Android marked **135 of 149**
frames late after warm-up, even with no Compose tree, glass, artwork or
remote navigation. An earlier control overlapping compilation timed out
during data collection and was excluded. The control demonstrates the
emulator's limits. Its workload is different and its times cannot be
subtracted from Atrium's.

### Changes

- The dock and Continue Watching point directly to each other's focus
  groups. Each group's restorer still selects the last visited tile.
  Without both groups, normal focus search remains available.
- A snapshot observer starts the stage transition and return scroll
  together without waiting for home-screen recomposition. Reversing
  cancels both. A test drives this with an explicit Compose frame clock.
- Program captions follow the tile's existing focus spring, including
  reversals. This removes a separate fade animation per program. The
  caption slot retains its height. The dock travel curve, timing, tile
  size, wallpaper and glass effects are unchanged.

### Animation start and navigation checks

```sh
./gradlew -I tools/navigation.gradle :feature:home:testDebugUnitTest --tests '*BrowseStartTest'
```

With the same Compose recomposer, focus change and easing function, the
position first changed on the second clock tick after the change, versus
the third with the original keyed effect. This held at simulated 30, 50,
60 and 120 Hz. One tick at 60 Hz is 16.7 ms. This isolates animation
scheduling and does not include physical key delivery, layout, drawing
or presentation.

Six settled views matched the previous release outside the clock and
its shadow. The two program selections, grid and restored selection
matched across every pixel. Up restored the second program, and Back
returned to the first dock tile.

### Eight rapid passes per release

| Measurement | Round 2 | Round 3 |
|---|---:|---:|
| Presentation FPS, first set | 3.47 | 3.03 |
| Presentation FPS, reversed order | 2.92 | 3.27 |
| Pooled presentation FPS | 3.17 | 3.15 |
| Display intervals | 249 | 199 |
| Median display gap | 239.2 ms | 252.9 ms |
| 95th percentile display gap | 743.8 ms | 719.7 ms |
| Worst display gap | 1580.3 ms | 885.9 ms |
| Android deadline misses | 242/242 | 196/196 |
| Already late at input | 172/242 | 138/196 |
| Late by render queue | 203/242 | 159/196 |
| Median frame completion | 462.4 ms | 448.1 ms |
| 95th percentile completion | 1064.7 ms | 921.3 ms |
| Median before input | 272.2 ms | 255.1 ms |
| Median UI | 81.1 ms | 89.0 ms |
| Median queue wait | 1.8 ms | 2.1 ms |
| Median render to completion | 81.5 ms | 82.9 ms |

Each set finished back on the first tile. Pooled FPS uses the number of
presentation intervals divided by their summed duration, excluding the
idle time between passes. Stage medians do not sum to the median total.

**Interpretation.** On the previous build, 172 of 242 frames were late
before the frame's input phase. Another 31 were late by render handoff,
and the remaining 39 missed during or after handoff. The largest median
interval came before input. This can include earlier work and CPU
scheduling delays. It cannot be assigned entirely to Android or the app.
Both UI and rendering intervals were also far over one 60 Hz refresh on
this emulator.

The updated build began moving earlier in the clock test. It also
recorded fewer frames per burst. Median UI time and display gap rose
while the long-tail completion and display gaps fell. Both releases
missed every deadline. The FPS ranking flipped with run order and the
pooled rates were essentially unchanged. Treat the build as a candidate
for physical testing. There is no demonstrated sustained FPS increase.
For a real TV, use the paced four-move test in `tools/measure_vertical.py`
and check the new stage breakdown in `tools/measure_dock.py` on both APKs.

## Round 4 · Sharing the tile focus clock

When a D-pad press transfers focus, the incoming tile grows while the
outgoing tile shrinks. A fast reversal can also leave earlier tiles in
motion. In Round 3 each tile started its own coroutine and cancellation
path for its focus spring. Round 4 uses one frame callback for the active
tiles on Home, stopping when the last one settles. Each tile still owns
its progress, so a change only updates layers that read that tile.
The clock uses Compose's float spring with the same damping, stiffness,
initial lift and visibility threshold. At a reversal it samples the
velocity at the last displayed position. An edge nudge is ignored if
focus has left and returned between frames.

### Controlled measurements

Compare Round 3 (`614d9a7`) with Round 4 app code (`e640c2b`).
Times are **microseconds of host execution per 12 focus changes**.
Allocations are cumulative bytes allocated on that thread in the same
burst. A callback is one subscription delivered on a simulated display
tick. Several callbacks may run during a single tick.

| Tap interval | Round 3 time | Round 4 time | Reduction | Round 3 bytes | Round 4 bytes | Reduction | Callbacks |
|---|---:|---:|---:|---:|---:|---:|---:|
| 267 ms | 559.6 | 167.9 | 70.0% | 138,077 | 41,377 | 70.0% | 228 → 120 |
| 83 ms | 405.4 | 66.8 | 83.5% | 166,484 | 22,537 | 86.5% | 169 → 64 |
| 50 ms | 217.7 | 41.4 | 81.0% | 146,889 | 14,969 | 89.8% | 133 → 42 |

Compare within a row. Shorter gaps provide fewer clock ticks per burst.
This isolates the cost of advancing the focus animation, including
scheduling and state writes. The largest elapsed saving is about 0.39 ms
across a whole burst on this machine. Android input delivery, drawing,
layout, other animations and actual frame presentation are outside this
test. These percentages do not predict the launcher's FPS or total memory.

The host used Linux x86-64 and JDK 17. Start on tile 1 with its spring
settled. Move right twice and left twice, repeating that sequence three
times. Inject the next move after 16, 5 or 3 ticks of a 60 Hz Compose
frame clock. Give both versions another 15 ticks to settle. The original
callback is preserved in the test sources. The harness delivers ticks
synchronously and alternates implementation order on every batch.
Each of five JVM runs uses 12 warm-up batches and 20 measured batches
of 40 bursts per cadence and implementation. Take the median of the
batch averages, then the median of the five runs. The shared clock
was faster in all five run medians at every cadence.

Run the following command five times. Each FOCUS line gives the gap in
ticks, batch index, shared-clock flag, ns, allocated bytes and delivered
callbacks per burst. The TRACE test compares the first four moves at
each cadence, including all three tile positions on each tick.

```sh
./gradlew --max-workers=2 -I tools/focus_bench.gradle :core:designsystem:testDebugUnitTest --tests '*FocusBench'
./gradlew --max-workers=2 -I tools/focus_bench.gradle :core:designsystem:testDebugUnitTest --tests '*FocusTrace'
```

Unit tests compare the spring position against the original at 30, 50,
60 and 120 Hz, with animation speed settings of 0, 0.5, 1 and 2 times
the default duration. A separate 500-tick test covers dropped frames,
irregular intervals and multiple changes between ticks across six tiles.
All 3,000 comparisons in that test matched within 0.00001 on the
0–1 progress scale. The tests also check cancellation, idle frames,
same-frame reversals and stale edge nudges.

### Release checks

The R8 APK installed in place on the 1280 × 720 Android TV 14 x86
emulator, using the same local debug certificate as Round 3. The first
launch lacked Continue Watching. Android closed the next attempt after
an input dispatch timeout with no focused window. These attempts did
not produce comparable measurements. The cause of the timeout was
not isolated. The same symptom occurred during Round 2 testing.

On retry, the six test programs were available. Up from the grid restored
the second program. Back returned to the first dock tile. Separate
12-tap horizontal and vertical bursts both ended on that tile.
Captures from the emulator console differed from the Round 3 Android
screenshots by at most 2 levels per RGB channel outside the clock.
A subsequent visit to Continue Watching correctly returned to the
second program. After selecting the first program again to match the
reference route, Android screencap reproduced all six Round 3 views
pixel for pixel outside the clock and its shadow. The four views
without a clock matched across the entire screen.

This is a functional check. There was no
paired FPS measurement or physical TV test in this round.

## Round 5 · Reusing vertical backdrop frames

Compare the Round 4 release at `afbc4ff` with `d0057e5`. As the dock
moves, the background transitions between two small, opaque images.
Each intermediate blend originally rewrote a rotating bitmap. A later
trip through the same transition often uses the same eight-bit paint
alpha, even when the exact floating-point position differs.

The new path remembers up to 24 blends for **one** stage and frosted
background pair. A match returns the original bitmap without changing
its Android generation ID, so Android can reuse a resident texture.
A change to either input invalidates all keys. Slot ages survive
invalidation to protect the two most recent submissions. On a longer
transition, the three existing scratch buffers draw overflow frames
without evicting earlier ones. This prevents a 120 Hz sweep from
continually replacing frames just before they repeat.

The cache adds 1,382,400 bytes (1.32 MiB) of bitmap pixels plus object
overhead and possible GPU copies. A worker prepares it on entering
the lower rows with a frosted background. The first draw never waits
for it. Home drops the buffers on stop. Only the normal, opaque
vertical blend uses these entries. Horizontal fades, simultaneous
three-image blends, photo overlays and the adaptive mesh keep their
previous paths. No change to layout, blur radius, color, focus scale,
spring, easing, duration or resolution thresholds. The release ART
profile also names the tile clock, backdrop cache, mesh, motion
pressure and moving dock classes. The emulator test uses the verify
compiler filter and does not isolate a profile effect.

### How much work does a hit save?

Run on JDK 17 with Android SDK 35. The opt-in suite uses Robolectric
native graphics on Linux x86-64 and an explicit Compose frame clock.

```sh
./gradlew -I tools/navigation.gradle :feature:home:testDebugUnitTest \
  --tests '*StageBlendTest*' --tests '*BrowseStartTest*' --rerun
grep 'Stage .*reused' feature/home/build/test-results/testDebugUnitTest/TEST-*StageBlendTest*.xml
```

The timing comparison calls the same bitmap code with the cache
unprepared and then prepared, randomizing the order within each pair.
Each batch runs four Down/Up trips three times. Discard five warm-up
batches, take the median of 15, then the median of three JVM runs.
The "reused" column counts unchanged bitmap generations on the first
four trips, including initial misses. The timing columns measure warm
execution in **microseconds per intermediate blend**. Source images are
160 × 90 and 96 × 54. The jitter case uses independent traces per
batch with up to 2 ms of variation in each frame interval.

| Simulated clock | Reused | Uncached µs | Warm µs | Time saved |
|---|---:|---:|---:|---:|
| 30 Hz | 38/48 | 47.947 | 0.114 | 99.8% |
| 50 Hz | 60/80 | 43.823 | 0.044 | 99.9% |
| 60 Hz | 74/96 | 42.411 | 0.044 | 99.9% |
| 60 Hz with jitter | 22/96 | 43.526 | 37.805 | 13.1% |
| 120 Hz | 80/192 | 43.292 | 19.636 | 54.6% |
| 60 Hz, new art each frame | 0/96 | 42.830 | 42.102 | 1.7% |

The largest absolute reduction here is under 0.05 ms per frame on the
host. Drawing the result, GPU uploads, composition, layout, cache
construction and display presentation are outside the timed section.
The new-art case has no hits and the small difference varies in sign
across runs. No speedup is established there.

The tests compare every bitmap in the initial traces against uncached
output. A separate 900-frame test changes both inputs, overlaps fades,
overflows the cache and checks that the two prior submissions retain
their generation IDs. It also checks matching paint alpha and clearing
on stop. A dock experiment that split the lens interior from the edges
changed pixel colors and was discarded.

### Android display comparison

Use the same 1280 × 720 Android TV 14 x86 emulator, two virtual cores,
no KVM, SwiftShader, the same six Continue Watching programs and
the first dock tile focused. The initial launch after boot lacked the
program row. Relaunch and wait until it appears before collecting data.
Both R8 APKs use the same local debug certificate. Check the first
installed APK against its SHA-256 digest. Install subsequent builds in
place, run `cmd package compile -f -m verify app.lumen.launcher` on
the emulator and allow Home to settle. No data reset between builds.

```sh
python3 tools/measure_dock.py SERIAL --rapid-vertical --runs 3 --json vertical.json
python3 tools/measure_dock.py SERIAL --rapid --runs 3 --json horizontal.json
```

Each command warms up once and measures three bursts of 12 key presses.
Run vertical then horizontal on Round 4 and again on Round 5. Repeat in
reverse order, starting with horizontal then vertical on Round 5 and
ending with horizontal then vertical on Round 4. Every group returned
to the first dock tile. The resulting 24 measured bursts include 288
direction keys. FPS is the number of within-pass presentation intervals
divided by their total duration. Android frame counts come independently
from HWUI. The times below include any host scheduling delays.

| Measurement | Round 4 | Round 5 |
|---|---:|---:|
| Vertical FPS, first set | 2.81 | 5.35 |
| Vertical FPS, reversed order | 5.15 | 5.52 |
| Vertical FPS, pooled | 3.68 | 5.43 |
| Horizontal FPS, first set | 2.67 | 3.59 |
| Horizontal FPS, reversed order | 3.43 | 4.27 |
| Horizontal FPS, pooled | 2.99 | 3.89 |
| Combined presentation FPS | 3.30 | 4.56 |
| Vertical p95 display gap | 673.8 ms | 346.2 ms |
| Horizontal p95 display gap | 724.4 ms | 584.6 ms |
| Median time before input | 225.0 ms | 170.3 ms |
| Median UI interval | 84.1 ms | 61.3 ms |
| Median render handoff to completion | 64.3 ms | 55.4 ms |
| Late at input | 212/305 | 204/313 |
| Missed app deadlines | 305/305 | 313/313 |

The observed FPS increase was 47.8% vertically and 30.1% horizontally,
or 38.3% over all presentation intervals. Percentages use unrounded
rates. **These numbers are highly sensitive to test order.** Vertical
FPS rose 90.7% in the first set but only 7.3% in the second. Even
the unchanged horizontal blend path showed an improvement. The change
in time before input is large relative to the CPU cost of one blend.
There is no direct cache-hit telemetry in these release runs. The
software emulator missed every app deadline, so neither the pooled
difference nor the renderer timings establish a 30–50% speedup on TV
hardware. For hardware validation, repeat the [physical Chromecast
tests](INSTALL.md#testing-on-a-physical-chromecast) with the same
display, app order and both build orders.

Native Android screenshots matched Round 4 exactly outside the clock
rectangle (x 1080–1279, y 0–109) for dock, Continue Watching, second
program, grid, restored program and Back. These checks cover settled
views. Intermediate **backdrop** pixels were compared in the native
graphics tests. The APK passed signature verification. Release lint
reported no errors and three existing warnings for the vector banner,
orientation and backup rules.

## Round 6 · Locating deadline misses and reducing animation work

The 313 app frames from the Round 5 candidate all missed their Android
deadlines. The finer timeline shows the first observed crossing for
**each frame**, using that frame's own deadline. This avoids assigning a
single cause to a whole run or assuming every frame had a 16.67 ms
budget. The median wall intervals include scheduling delays. In
particular, Android can adjust Vsync forward when a frame starts late.

| End marker | Median since previous marker | First late | Late by then |
|---|---:|---:|---:|
| Vsync, from intended vsync | 150.00 ms | 169 | 169 |
| HandleInputStart | 13.54 ms | 35 | 204 |
| AnimationStart | 0.01 ms | 0 | 204 |
| PerformTraversalsStart | 36.40 ms | 41 | 245 |
| DrawStart | 0.19 ms | 1 | 246 |
| SyncQueued | 15.24 ms | 14 | 260 |
| SyncStart | 0.84 ms | 6 | 266 |
| IssueDrawCommandsStart | 1.12 ms | 7 | 273 |
| SwapBuffers | 22.16 ms | 36 | 309 |
| FrameCompleted | 26.02 ms | 4 | 313 |

204 were already late before input processing, 56 more by the UI handoff,
and 53 more by completion. A slow earlier frame can delay the next one.
The animation interval includes other callbacks. Swap to completion
includes driver and scheduling waits. These markers cannot isolate
CPU execution, GPU execution or input-to-photon latency on their own.

Run `python3 tools/frame_deadlines.py capture*.txt` on raw Android
`dumpsys gfxinfo app.lumen.launcher framestats` output. The dock
measurement tool also prints this table and writes the full timeline
in each pass under `deadlines.timeline`. Missing or reversed markers
exclude a frame from the detailed table only. SurfaceFlinger FPS and
Android's aggregate jank counters remain independent.

### Changes in d0735ef

- Use the existing Compose frame clock and FloatTweenSpec to sample
  only the fraction consumed by travel and backdrop fades. Skip unused
  vector animation state and velocity updates.
- Expose the same fade value to the backdrop, clock glass, dock glass
  and interrupted-blend snapshot. Keep the existing timing, easing and
  image paths. Start the return scroll alongside travel, and run a
  descent directly in the existing collector.
- Read program focus inside the caption so the surrounding tile no
  longer has to recompose on every focus change. Continue Watching
  skips an empty effect. Top Shelf still updates when its item changes.

Round 5 and Round 6 produced identical float values and completion ticks
at 30, 50, 60 and 120 Hz, with Android animation duration scales 0,
0.5, 1 and 2. The tests include cancellation before the first tick,
restarts, short reversals and dropped ticks. The native graphics tests
from Round 5 also passed with the updated motion driver.

### Controlled transition timings

Run `./gradlew -I tools/navigation.gradle :feature:home:testDebugUnitTest --tests '*TransitionBench*' --rerun`
and read the TWEEN lines in the test XML. The benchmark runs the
two implementations alternately at a simulated 60 Hz with a Compose
frame clock. Each batch contains 100 complete transitions. Discard
16 warm-up batches and use the median of 20 batches, then the median
of three JVM runs. Time and current-thread allocation are per transition.

| Driver | Round 5 µs | Round 6 µs | Less time | Round 5 bytes | Round 6 bytes | Fewer bytes |
|---|---:|---:|---:|---:|---:|---:|
| 205 ms travel | 37.97 | 29.39 | 22.6% | 7,712 | 5,520 | 28.4% |
| 145 ms fade | 25.00 | 12.38 | 50.5% | 6,784 | 4,304 | 36.6% |

These are host-side elapsed times for scheduling and state updates on
Linux x86-64, JDK 17. The absolute savings here are under 0.013 ms per
complete transition. There is no drawing or presentation in this test.

### Emulator control and comparison method

The first boot suffered repeated Android System UI service timeouts.
Two attempts lost the focused window on Round 5, one during the first
timed burst and one after warm-up. Neither produced a complete capture.
The log also showed the stock launcher losing focus after a System UI
restart. No app crash or single cause for the focus loss was established.
After a reboot, System UI continued to time out. Android's standard
compiler prepared System UI on the disposable emulator. Its process
stabilized while compilation was in progress, so this does not establish
that compilation fixed the restarts. All comparison passes below started
after compilation finished. No device timeout, refresh rate, animation
speed or artwork setting changed.

A separate full-screen Android View continuously moved a solid rectangle.
The first control missed 143/146 deadlines while system services were
unstable. Once stable, the same control missed 191/244. Both figures use
the process-level HWUI counters. In the later control's available detailed
traces, the median wait between SyncQueued and SyncStart was 28.9 ms and
the median SwapBuffers to FrameCompleted interval was 27.4 ms. The two
intervals individually exceed one 60 Hz refresh. This is a separate
workload. Its duration cannot be subtracted from Atrium's frame time.

The new comparison starts with Round 5 (`9d959bb`) and uses the same
1280 × 720, two-core Android TV 14 x86 emulator with SwiftShader and no
KVM throughout. Both R8 APKs use the same local debug certificate, the
same six Continue Watching programs and Android's `verify` compiler
filter. The ART profile change is packaged, but this test does not
measure profile-guided compilation. As in Round 5, run three 12-key
passes after a warm-up per group. Run vertical then horizontal on the
old build and then the new one. Reverse both orders, keeping the new
build installed between sets. Check focus and compare the settled
dock screenshot after every group. The ADB command timeout for this
run was 75 seconds. This does not change the remote timing or
Android's frame deadlines. No Gradle builds or CPU benchmarks run
during these captures. Pool SurfaceFlinger presentation intervals
within passes, excluding idle time between bursts.

### Paired results on the same emulator

| Measurement | Round 5 | Round 6 |
|---|---:|---:|
| Vertical FPS, first set | 3.74 | 4.98 |
| Vertical FPS, reversed order | 4.50 | 7.58 |
| Vertical FPS, pooled | 4.08 | 6.07 |
| Horizontal FPS, first set | 4.13 | 3.48 |
| Horizontal FPS, reversed order | 2.71 | 4.49 |
| Horizontal FPS, pooled | 3.28 | 3.94 |
| Presentation intervals | 309 | 339 |
| Combined presentation FPS | 3.64 | 4.74 |
| Median FPS of 12 passes | 4.00 | 4.59 |
| Median presentation gap | 210.1 ms | 170.9 ms |
| 95th percentile presentation gap | 654.5 ms | 509.4 ms |
| Median UI interval | 74.1 ms | 59.4 ms |
| Median render handoff to completion | 64.4 ms | 59.6 ms |
| Late at input | 217/303 | 193/337 |
| Janky frames, Android aggregate | 303/303 | 336/337 |
| FrameCompleted past FrameDeadline | 303/303 | 337/337 |

FPS rose 48.9% vertically and 20.2% horizontally. The pooled difference
was +30.3%. The median pass rose 14.8%. The 95th percentile display gap
fell 22.2%. Changes use unrounded values. Every gap is included, even a
3,196 ms gap near the end of one Round 5 vertical pass. Background work
or a late redraw can affect the final gap. The precise cause is unknown.

The combined result rose from 3.92 to 4.07 FPS in the first set and from
3.39 to 5.60 in the reversed set. Horizontal results changed direction.
Even the same Round 5 APK measured 4.56 FPS in its previous experiment
and 3.64 in this one. This substantial variation and the large change
before input handling make it impossible to attribute the full gain
to the code. No physical Chromecast was attached.

All 313 historical Round 5 frames had both GPU and swap completion
after the deadline. The new comparison also has 303 such frames on
Round 5 and 336 on Round 6. On one further Round 6 frame, GPU work
completed 3.1 ms before the deadline and buffer swap completed 47.2 ms
after it. Android's jank total agrees with the GPU count. In these dumps
FrameCompleted equals the later completion marker. The two waits overlap.

The new build first crossed its deadline by input handling on 193 frames,
by traversal start on 41 more, during traversal or drawing on 29 more,
during render handoff/setup on 10 more, by SwapBuffers on 51 more and
by FrameCompleted on the final 13. Even with zero time in the current
frame's animation code, earlier work and emulation delays would remain.

Six native screenshots from the same route matched Round 5 pixel for
pixel outside the clock and its shadow (x 1080–1279, y 0–109). The views
cover the first dock tile, Continue Watching, the next program, the app
grid, restored program focus and Back. The screen comparison covers
settled views. Motion was checked separately against the original clock.

### Full compilation, separate from the code comparison

After the paired runs, reinstall the unchanged Round 6 APK and use
the existing [installation procedure](INSTALL.md) to compile the app
with `cmd package compile -f -m speed app.lumen.launcher`. Android
reported `status=speed` and the installed APK had the same SHA-256.
Repeat three measured bursts and one warm-up per direction. The speed
set ran last with no reversal of compiler order.

| Round 6 only | Verify | Speed |
|---|---:|---:|
| Vertical FPS | 6.07 | 6.21 |
| Horizontal FPS | 3.94 | 4.04 |
| Combined FPS | 4.74 | 4.95 |
| Median UI interval | 59.4 ms | 48.4 ms |
| Median render handoff to completion | 59.6 ms | 80.3 ms |
| Android jank | 336/337 | 168/168 |

The 4.3% pooled FPS difference was smaller than the variation across
sets. The two compiler modes produced different numbers of presentation
intervals per route, so the combined percentage can exceed either
individual change. This single extra run does not establish a compiler
benefit. Test on a physical TV before extrapolating these figures.

## Round 7 · Horizontal dock navigation

### Changes in c0e978b and f9e6d61

- On Android 13 and later, keep up to three recordings of the opaque
  dock at rest. A return to a nearby app can use its original full-size
  lens and rim. Reuse requires the same image, shape, shadow, window and
  origin. The moving lens still follows the original path. Docks larger
  than 524,288 pixels skip the extra recordings. The two additional
  RGBA surfaces can cost up to 4 MiB of pixels combined, excluding
  driver overhead. Detaching the node releases all three layers.
- Share the 24 existing 160 × 90 backdrop buffers across horizontal
  and vertical motion. They can now be allocated on the first horizontal
  fade. A hit requires both images in order and the exact Android paint
  alpha. Weak keys allow old artwork to leave memory. Each horizontal
  pair gets up to six weights. A vertical pair can use all 24. The ring
  still handles overflow and overlapping three-image fades. The compact
  mesh path for sustained missed frames is unchanged.
- Calculate the standard lift and release durations once per focus clock.
  Interruptions still use the instantaneous position and velocity. A
  fresh preview known to be empty skips speculative frame waits. The
  repository checks freshness again before starting any actual read.
- Keep unvisited preview rows when crossing apps with no recommendations.
  Use the existing limit of one or two neighbors. At the end of the
  original 90 ms departure, hide the rows, reset opacity and disable
  focus. Drop a visited row on departure to preserve its scroll reset.
- Tile sizes, spring constants, animation durations, opacity curves,
  resolution, shadows and D-pad routing are unchanged.

### Repeated fades in isolation

Run this command three times. Each timed test alternates the order of
the two renderers at random and takes a median over 15 warm trials.
The table reports the median of the three results for each renderer.

```sh
./gradlew -I tools/navigation.gradle :feature:home:testDebugUnitTest \
  --tests '*StageBlendTest*' --rerun
```

| Simulated clock | Hits including cold trip | Redraw | Reuse enabled | Less time |
|---|---:|---:|---:|---:|
| 30 Hz | 32/48 | 19,114 ns | 304 ns | 98.4% |
| 50 Hz | 48/84 | 8,139 ns | 922 ns | 88.7% |
| 60 Hz | 48/96 | 9,219 ns | 2,486 ns | 73.0% |
| 120 Hz | 48/204 | 9,581 ns | 6,272 ns | 34.5% |

Each trip crosses three apps and returns to the first, using four
ordered transitions. The test replays the 145 ms dock tween and checks
every intermediate bitmap against an uncached render. Another 900 draws
cover source changes, overlap, overflow and the last two submitted images.
These native bitmap operations run on the host under Robolectric. At
60 Hz they save about 0.007 ms per warm frame. They exclude upload,
composition and presentation. Irregular cadence, new art or a switch
to the mesh can greatly reduce the benefit.

### Measuring actual presentation

Compare release APKs from `dd41a47` and `f9e6d61` on the same Android TV
14 x86 emulator at 1280 × 720 with CPU emulation, SwiftShader and no KVM.
Install in order 6, 7, 7, 6. Use Android's `verify` compiler filter
after each install. Start on the first app with Continue Watching visible.
Run the following commands in order for the first two blocks and in
reverse order for the last two. Each direction has its own unmeasured
warm-up. Each measured pass sends twelve taps in one shell command.

```sh
python3 tools/measure_dock.py emulator-5554 --rapid --runs 4
python3 tools/measure_dock.py emulator-5554 --rapid-vertical --runs 2
```

Pooled FPS divides the number of within-pass presentation gaps by their
total duration in seconds. Long stalls stay in the data. Android's jank
counter and first late timestamps come from the app's separate HWUI
timelines. A presentation gap and a rendered frame can have different
counts.

| Horizontal, eight passes each | Round 6 | Round 7 |
|---|---:|---:|
| Pooled displayed FPS | 3.44 | 4.79 |
| Median pass FPS | 3.66 | 4.75 |
| Presentation gaps | 199 | 209 |
| Median gap | 232.5 ms | 192.9 ms |
| 95th percentile gap | 633.6 ms | 398.7 ms |
| Median interval before input | 214.0 ms | 142.3 ms |
| Median UI interval | 85.8 ms | 48.7 ms |
| Median render handoff to completion | 52.6 ms | 58.0 ms |
| Late at input | 146/197 | 150/212 |
| Android jank | 197/197 | 212/212 |

Horizontal FPS improved 39.3% overall and 29.6% by median pass.
The first comparison went from 3.13 to 4.39 FPS (+40.2%). In the
reverse order Round 7 delivered 5.25 FPS and Round 6 delivered 3.82
(+37.4% for Round 7). The 95th percentile gap fell 37.1%. Changes use
unrounded values. This result compares fresh measurements of both
builds. Round 6 measured 3.94 horizontal FPS in its earlier session.

The median UI interval fell 43.2%, while median render handoff through
completion rose 10.1%. All 212 horizontal frames still missed their
deadlines. On Round 7 the first late timestamp occurred by input on
150 frames, by traversal start on 34 more, by the render queue on two
more, during render setup on five, by buffer swap on 18 and by frame
completion on three. The large variation before input and the software
emulation prevent attributing the full change to the code. A physical
Chromecast was unavailable.

Vertical FPS stayed at 5.03 over four passes per release. The vertical
95th percentile gap rose from 392.0 to 401.7 ms. Android flagged
108/109 vertical frames on Round 6 and 106/106 on Round 7. Across the
two routes pooled FPS went from 3.86 to 4.87. This combined result
weights horizontal navigation more heavily than the previous round.

Nine settled 1280 × 720 screenshots matched pixel for pixel outside
the clock and its shadow (x 1080–1279, y 0–109). The route covered the
first three apps, a return to the first, Continue Watching, the next
program, the app grid, restored program focus and Back. Screenshots
cover settled states only. The spring tests cover rapid reversals,
dropped frames and animation speed changes separately.

An additional D-pad check on the new build moved from an app with
recommendations to one without. Up focused the clock. Down restored
the third dock tile. Returning left restored the second app and its
original shelf. After visiting the second program, leaving and coming
back, Up again selected the first program. The screenshots matched
the expected states outside the clock.

## 22 December 2026 · Physical Chromecast navigation

Compared release builds of `main` (`a8813a2`) and the local changes on top of
`a803be7` on a Chromecast running Android 14 at 1920 × 1080 and 59.94 Hz.
Both used speed compilation, the same six apps, artwork and Home Button service.
The optimized APK had SHA-256
`e1eecc444435017152f82c42cb7cce672657463af6db37c3dec55ce29acd1961`.

### Where the time went

In a diagnostic trace of the unmodified rendering branch, Compose checked
accessibility changes 68 times, averaging 10.45 ms per check and reaching
31.91 ms. One refresh takes 16.68 ms. Atrium Home Button was the only bound
service and subscribes only to window changes. On Android 13 and above,
the optimized launcher groups the home rows into one empty semantics node
only for this configuration. It observes service and touch exploration changes
and keeps the normal tree for other configurations. Settings, overlays and
the clock are outside the group.

The shelf keeps cached children in place while tracking recency separately.
Its fades update opacity from the frame clock. During vertical travel, the
renderer interpolates the existing grid of blurred colors on Android 13+
for opaque stages. The endpoints retain the original textures.

A separate nine-second Perfetto trace per build used eight horizontal
taps (Right Right Left Left twice) followed by eight vertical taps
(Down Down Up Up twice), with 260 ms after each input command.

| Trace observation | Main | Optimized |
|---|---:|---:|
| Average semantics check | 8.41 ms | 1.25 ms |
| Total time in Recomposer:recompose | 143.8 ms | 40.5 ms |
| Total time in postAndWait | 569.6 ms | 865.9 ms |
| Median horizontal input to presentation | 70.7 ms | 55.1 ms |
| Median vertical input to presentation | 73.3 ms | 68.9 ms |

Input timing ends at the first displayed app frame that started after
delivery. It excludes Bluetooth and panel latency. These small trace samples
are diagnostic. Time waiting for the render thread increased, and 25 of the
30 late frames in the ordinary dock test first crossed their deadlines at
buffer swap or completion. Those timestamps alone cannot isolate GPU cost.

### Presentation measurements

| Workload | Main | Optimized |
|---|---:|---:|
| Continuous dock FPS | 55.25 | 58.73 |
| Median continuous pass FPS | 56.34 | 58.94 |
| Continuous gaps longer than 1.5 refreshes | 43/542 | 12/583 |
| Continuous 95th percentile gap | 33.37 ms | 16.68 ms |
| Continuous Android jank | 54/552 (9.78%) | 24/593 (4.05%) |
| Dock FPS including pauses | 55.06 | 54.73 |
| Vertical FPS | 56.47 | 56.77 |

Use the [physical Chromecast procedure](INSTALL.md#testing-on-a-physical-chromecast).
The first block interleaved five regular dock passes with five vertical
passes after a warm-up. Five continuous passes followed their own warm-up.
The second block repeated five vertical and five continuous passes with
the comparison order reversed. The default dock route used 260 ms waits
after each key command, while `--continuous` used 100 ms. Pooled FPS uses
the sum of the measured intervals divided by their duration. Vertical
timing isolates each move. The dock retains every gap within each pass.

Continuous movement improved in both blocks. The other routes were close
and still dropped frames. In an earlier trial before changing the vertical
blur, one continuous pass included a 500.5 ms gap near the end. That trial
averaged 53.5 FPS across five passes, with a median of 58.9 FPS. All final
build measurements above use the APK identified at the top of this section.

Settled dock screenshots matched outside the clock. Leaving a scrolled
shelf and returning restored its first item pixel for pixel. Android UI
automation could read app labels, and Home returned to Atrium from Android
Settings. A live screen reader was not tested.

## 22 December 2026 · Repeat navigation tests on the Chromecast

The recommendation row now uses the same per-poster cache as Continue
Watching. Previously, a single offscreen layer covered the entire width,
including gaps and space reserved for captions. Its compositing mode also
changed on focus. The new path reuses each poster with its progress bar
and resting rim, leaving focus highlights, shadows and text independent.
Poster dimensions, animation curves, timings and glass settings stayed
the same as in the previous optimized APK.

While Home is resumed on API 31+, the launcher also reports UI work to
Android's performance hint session when available. It measures input,
animation, layout and drawing on completed frames. The target reserves
one quarter of a refresh for this work. It requests no extra frames.
Hints alone measured 58.13 FPS horizontally and 56.51 vertically over
five passes. Two other trials, retaining moving glass crops and delaying
the moving lens until the first displacement, did not show a reliable
improvement and were discarded.

### Presentation intervals

Release SHA-256
`2ffdd36a9150e63bdbd10b146a00fa4e19736a8a7eda7da87ca60a57d26b9e51`.
Same Android 14 Chromecast, six apps, 1080p, 59.94 Hz and speed compilation.
Each block had one excluded warm-up and five measured passes. Each pass
ran the continuous dock route (Right Right Left Left, 100 ms sleeps)
and four vertical moves (Down Down Up Up, 950 ms sleeps). The input
commands also take time. SurfaceFlinger times include all within-pass
horizontal gaps and isolate each vertical move. FPS pools intervals by
duration. A late gap exceeds 1.5 refresh periods. This measures motion
after the first displayed frame for each sequence.

| Build | Passes | Horizontal FPS | Late | Vertical FPS | Late |
|---|---:|---:|---:|---:|---:|
| Main a8813a2 | 10 | 54.13 | 55/540 | 56.29 | 31/478 |
| Previous optimized | 10 | 58.14 | 18/582 | 55.75 | 31/426 |
| Poster cache | 15 | 59.19 | 11/868 | 59.23 | 8/665 |

The first two five-pass blocks on the poster APK used the same installation.
A third followed another install after retesting both reference APKs. Main
varied from 54.64 to 58.01 FPS vertically between blocks. The data support
a reduction in missed refreshes, with uncertainty about the contribution of
each individual change. Warm-up gaps are separate in the CSV.

The poster build's 95th percentile was 16.68 ms and its worst interval was
33.37 ms in both directions. All 270 intervals between Continue Watching
and the grid met the display cadence. Six misses were on the way down
from the dock and two were on the way back. Each occurred within the first
two intervals of the move. Horizontal movement still had occasional misses
around repeated input.

### Diagnostic checks

Of 883 horizontal frames Android marked 26 late, including 23 whose first
observed deadline crossing was at swap or frame completion. Of 727 vertical
frames Android marked 71 late, including 34 first observed during traversal
or by the time drawing was queued. Android deadlines include initial frames
and do not correspond one-to-one to presentation gaps. A separate 16-tap
Perfetto trace measured median input to first display at 59.3 ms horizontally
and 66.6 ms vertically, excluding Bluetooth and panel latency.

On a settled 1080p dock capture, poster pixels differed by up to 5 levels per
8-bit channel from the previous APK. The rest matched outside the clock.
A separate recording showed the artwork transitions, glass and focus effects.
Moving to another recommendation and returning to the first restored its
screenshot exactly. UI automation could read app labels and Home returned to
Atrium from Android Settings. These are spot checks of the visuals.

A later rebuild of the same source produced different DEX and baseline
profile bytes (APK SHA-256
`d5ee697bf092d26994c91798df2a3920a8d648e1886db4401607fea44880205e`).
It measured 58.10 FPS horizontally (9/284 late) and 58.60 vertically
(5/218 late) over five passes. Its excluded horizontal warm-up measured
33.59 FPS. The cause of the variation is unclear. The distributed APK is
the one from the 15-pass test. Neither build sustained every refresh.

## 22 December 2026 · Dock boundary checks

The reference was the exact poster-cache APK above, with checksum starting
`2ffdd36a`. Each comparison had one warm-up and five full passes, then
a separate warm-up and twelve isolated Down/Up pairs between the first
dock tile and Continue Watching. The TV stayed at 59.94 Hz. Each test
used the same artwork, speed compilation and input pauses as above.

The first two measurements cover the isolated pair. The last two cover
the full route. Each cell gives pooled FPS (late intervals/total).

| APK in test order | Leave dock | Return to dock | Horizontal | Vertical |
|---|---:|---:|---:|---:|
| Reference | 59.23 (2/168) | 59.94 (0/166) | 58.93 (5/293) | 59.67 (1/225) |
| Prepare caption | 55.06 (14/158) | 58.52 (4/165) | 58.13 (9/289) | 54.70 (16/219) |
| Prepare caption, no hints | 57.20 (8/167) | 59.94 (0/167) | 58.12 (9/287) | 59.15 (3/226) |
| Record blur commands | 54.65 (15/155) | 58.10 (5/158) | 57.54 (12/288) | 56.24 (14/213) |
| Reference reinstalled | 55.36 (13/157) | 58.84 (3/161) | 58.13 (9/289) | 56.01 (15/214) |
| Prepare caption, no hints reinstalled | 55.44 (13/160) | 58.86 (3/164) | 57.30 (13/282) | 55.11 (19/217) |

The caption trial prepared the first title early and kept the caption
in place when the Home shortcut was the only accessibility service.
With the extra performance hints removed, median first-frame UI work
fell from 9.90 to 4.08 ms on Down and from 13.33 to 7.35 ms on Up.
These intervals run from HandleInputStart to SyncQueued across both
installations of each APK.
This was insufficient to improve presentation. In the first reference
block the median interval from buffer swap to GPU completion on the
first Down frame was 19.13 ms. This includes queueing and can overlap
other frames. It does not isolate GPU execution.

The same APK varied across installations. None of the three variants
established a consistent win. The reference renderer remains in place.
To reproduce the isolated test use the [physical Chromecast instructions](INSTALL.md#testing-on-a-physical-chromecast).

A final independent installation check using the documented command
measured 55.4 FPS leaving the dock (13/157 late) and 58.1 returning (5/155
late). The 12 cycles averaged 56.7 FPS, with a worst interval of 33.37 ms.
The installed checksum matched the reference after opening Android Settings
and pressing Home. The Home service was bound, and UI automation read the
app labels. No build sustained every refresh across all runs.
