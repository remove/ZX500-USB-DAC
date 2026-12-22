# Regression tests

Run `tests/run.sh` from the project root with a C compiler and ASan/UBSan,
or use `docker/zxbuild test` after `docker/zxbuild images`. Both commands
compile the production headers directly. Neither needs a PCM device or a
tinyalsa checkout. Run `docker/zxbuild bridge` separately to build and check
the Linux I/O integration against the pinned tinyalsa version.

## USB-C role selection

`sh tests/typec-test.sh` compiles the FUSB303D transition helpers from the
kernel patch with simulated registers. It checks role restoration, a player
already acting as host, repeated requests, failed I/O, readback mismatches
and a failed CC restart. Temporary controller fixtures cover the old kernel,
startup rollback and three attempts to restore the port. A failed unbind
must retain USB autostart. Selecting Normal after a successful unbind
must clear it even if Type-C restoration still fails.

For hardware testing, run `sh /data/local/tmp/usb-dac.sh status` as root.
Check `dac_sink_only=1 port_role=sink` in USB DAC mode. With a phone acting
as host, `connect_to=source` describes the **peer**. Check enumeration and
playback after repeated reconnects in both cable orientations, when entering
DAC from host mode, and after autostart. Repeat with a computer. Check the
original port role returns in Normal and Bluetooth modes. Use a bidirectional
USB power meter to verify current direction.

## Global settings

Run `sh tests/global-settings-test.sh` for volume validation, rollback and
boot restoration with simulated nodes. On hardware, compare `MAXVOLACTIVE`
to `MAXVOL` and `CHARGEACTIVE` to `CHARGE` in each mode. With playback
stopped, lower the ceiling below the current master volume, check
`tinymix -D 1 9`, then restore the ceiling and verify the volume stays low.
Switch between all three modes on one cable with battery mode active.
Check that the switch stays on and that disabling it restores USB input.

## Charge protection

`sh tests/charge-limit-test.sh` compiles the threshold and hysteresis helpers
from the kernel patch. The controller tests use temporary files for sysfs
and saved limits, including a missing node, invalid thresholds, all modes, and a
failed save. These tests never touch a charger.

For hardware validation, start below the upper threshold on USB power.
Check `appstatus` and confirm that `ICHG` becomes zero at the upper threshold,
`online` stays 1, and the UDC stays configured during playback. Verify that
normal charging returns at the lower threshold and on disable. Confirm
that protection is restored after a reboot into Normal mode. Check a cable reconnect, screen-off playback and an
autostart reboot. A zero current **setting** does not measure the battery
current. Check the USB input with an external meter for sustained playback.

## Battery power

`sh tests/battery-only-test.sh` compiles the input policy and charger worker
from the kernel patch with a simulated gauge and Type-C state. It exercises
all return levels from 5% to 99%, gauge errors, faults, role changes,
unplug and explicit disable. Controller fixtures cover the 10% default,
persistence, failed saves and an old kernel without the switch.

Tap the battery row to edit the return level and check that editing it
alone cannot enable battery mode. Tap the separate switch to turn it on.
Raise the level above the current charge and confirm that USB power
returns, `BATTERYONLY=0` and `CHARGEACTIVE` is unchanged. Lowering the
level again must leave battery mode off. Verify that `BATTERYRESUME`
retains the saved percentage on the next DAC start.

On the player, start a steady USB stream and toggle **Use battery only**.
Keep it on for over 180 seconds with the app closed. Check that
`BATTERYONLY=1`, REG00 bit 7 stays set, the negotiated input limit is
unchanged and `diag_vbus_sink_current` stays at -1. Compare the ALSA capture
and playback start times and frame counters before and after both toggles.
Repeat with a cable disconnect and confirm battery mode stays off on
reconnect. Use a USB power meter to measure residual host current.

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

## App charge slider

With a JDK, check the six stops, the 100% system-charging command, and custom resume limits.

```sh
classes=$(mktemp -d)
javac -d "$classes" app/src/com/zx/dac/ChargeSteps.java tests/ChargeStepsTest.java
java -ea -cp "$classes" com.zx.dac.ChargeStepsTest
```

## Mode switching and live audio readings

`sh tests/mode-test.sh` exercises the controller with simulated workers, including
missing files, startup rollback, pairing restart and boot flags. It runs as part
of `tests/run.sh`. With a JDK, run `sh tests/stream-test.sh` separately to check
charge steps, USB capture timing, Bluetooth payload rates, codec changes, pauses, disconnects
and handling of device names. Neither test connects to a player.

### Two Bluetooth sources

`./receiver/build.sh` also runs `tests/multipoint.c` in the build container.
It feeds the production callbacks interleaved LDAC/AAC, AAC/AAC and aptX/AAC
packets. It checks pause and resume, silent frames, short gaps, a stale stream,
and release of the standby connection. On hardware, connect both phones and
check that the two names stay visible while the playing badge, codec, rate
and measured bitrate follow the active phone in both directions.
