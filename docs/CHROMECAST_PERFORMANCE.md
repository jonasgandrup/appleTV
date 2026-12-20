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
