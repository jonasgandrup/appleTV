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

Use a checkout with the baseline commit in its history and the normal Android
build prerequisites. Run separately from the other builds.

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
