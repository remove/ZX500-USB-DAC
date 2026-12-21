# Audio regression tests

Run `tests/run.sh` from the project root with a C compiler and ASan/UBSan,
or use `docker/zxbuild test` after `docker/zxbuild images`. Both commands
compile the production headers directly. Neither needs a PCM device or a
tinyalsa checkout. Run `docker/zxbuild bridge` separately to build and check
the Linux I/O integration against the pinned tinyalsa version.

## Drift control

`drift-test.c` drives the controller in simulated DAC time. USB packets
arrive every 125 µs of host time. A blocked capture read wakes at a 512-frame
period boundary. Playback starts on a full ring and blocks writes until
space is available. The nominal cases add deterministic 0–1 ms wakeup
jitter to blocked reads and writes. Some cases quantize the playback pointer
to full periods. Positive ppm means the host runs faster than the DAC.

- Each of the eight rates runs for one simulated hour at −60, −30, 0,
  +30 and +60 ppm, plus a matched-clock run without jitter. The latter
  must finish without a single correction.
- The 48 kHz regressions include missing startup reserve at −30/−60 ppm
  and four hours in each direction at 79 ppm.
- The tests require at least a quarter of the playback buffer remaining
  before each write, no emergency reset or XRUN, and a correction rate
  within 1.2 ppm of the input offset over the last ten minutes.
- Separate checks cover signed feedback, startup grace, emergency capture
  level, invalid samples, saturation, fractional credit, stalls and resets.

The model excludes device-specific DMA, processing cost and scheduler tails.
Check `XRUN`, `highwater_recoveries`, `play_min`, `cap` and `fir_ms.max`
on the player using the diagnostic bridge without a forced direction.

## Rendering

`resampler-test.c` checks 24-bit stereo expansion, passthrough and compression
at all eight rates. It exercises ramps, alternating full-scale samples,
impulses and deterministic random transients. Checks include exact endpoints,
bit-exact passthrough, bounds, monotonic ramps and allocation canaries.

For each rate, 1, 10, 15, 18 and 20 kHz tones are compared against the analytic
sine at the requested smoothstep phase. The test averages over 32 starting
phases and both correction directions. It checks per-channel peak bounds,
DC preservation and stereo isolation. The absolute RMS gain error must stay
below 0.10 dB for the block and 0.15 dB for its middle two samples. The RMS
error relative to the reference must be below −30 dB. These figures apply
only to the tested correction blocks.

## Headphone route selection

`tests/run.sh` includes the route tests. To run them on their own, use

```sh
sh tests/headphone-route-test.sh
```

The test mocks `tinymix` and `mixer`, so it never touches a sound device.
Nine cases cover Sony enum output (including `>none btl` with `>3pin` selected),
all three single-ended jack values, balanced priority, no-jack and antenna
fallbacks, and single-value output.

Each suite prints `PASS` on success.
