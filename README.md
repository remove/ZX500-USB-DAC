# ZX500 USB-DAC

**English** | [简体中文](README.zh-CN.md)

Use a **Sony NW-ZX505** as a USB DAC for macOS or Windows 11. Select **ZX500 USB-DAC** as the audio output, plug your headphones into the Walkman, and control playback from the computer.

| Feature | What to expect |
|---|---|
| Optional Bluetooth receiver | ZX DAC 2.7.1 supports LDAC, AAC, classic aptX and SBC negotiated by the phone. |
| USB audio | One USB Audio Class 2 (UAC2) output, stereo 24-bit PCM |
| Sample rates | 44.1, 48, 88.2, 96, 176.4, 192, 352.8 and 384 kHz |
| Volume | Host volume and mute control the Sony hardware. Set a ceiling in the ZX DAC app. |
| Playback | The bridge follows sample-rate changes and compensates for clock drift automatically. |
| Tested player | NW-ZX505 running **4.04.00 CHN**. Other firmware and models are unverified. |

[First installation](#first-installation) · [Upgrade instructions](https://github.com/remove/ZX500-USB-DAC/releases/latest) · [Daily use](#daily-use) · [Playback measurements](#playback-measurements) · [Diagnostics](#diagnostics)

> [!WARNING]
> A first installation from stock firmware unlocks the bootloader, disables verified boot, replaces the kernel and **erases the player twice**. Back up your data and read [Safety and recovery](#safety-and-recovery) before starting.
>
> This unofficial modification can leave the player unusable and may void your warranty. Sony has no affiliation with this project. You assume the risk of damage or data loss. See the [license](LICENSE).

## First installation

Get the source and the prebuilt player files on your computer.

```bash
git clone https://github.com/remove/ZX500-USB-DAC.git
cd ZX500-USB-DAC
shasum -a 256 -c SHA256SUMS
```

### What you need

- **Player** — NW-ZX505 with 4.04.00 CHN firmware, a USB data cable and a backup of your files.
- **Computer** — Bash, Git, Python 3, Android platform tools (`adb` and `fastboot`), Docker and about 5 GB of free space. Run the commands from the repository root.
- **Stock boot image** — Extract `boot.img` from the unpacked 4.04 CHN fastboot firmware linked in the [community guide][walkman]. Sony's proprietary image is not included. Keep a copy for recovery.

Use Docker 23 or later, or set `DOCKER_BUILDKIT=1` on older versions. The build uses Linux ARM64. Docker Desktop supports emulation on Intel/AMD hosts. With a standalone Docker Engine, install ARM64 emulation if needed using `docker run --privileged --rm tonistiigi/binfmt --install arm64`.

Verify the stock image **before erasing the player**. Stop if the hash differs.

```bash
shasum -a 256 boot.img
# e2e398948de76977549d922f8c0891969a3277813e83c75462bbf184c24a193a
```

### 1. Unlock the bootloader · data wipe

Skip this step if the bootloader is already unlocked.

<a id="enable-adb"></a>On the player, open **Settings → About** and tap **Build number** seven times. In **Developer options**, enable **OEM unlocking** and **USB debugging**. Connect the player and accept the USB debugging prompt.

```bash
adb reboot bootloader
fastboot oem unlock          # not `flashing unlock`
fastboot reboot
```

The unlock command can stay silent for about 80 seconds on the tested firmware. The [community guide][walkman] reports up to 500 seconds on other devices. **Wait for it to finish before disconnecting.**

After the wipe, complete Android setup, enable USB debugging again and authorize the computer.

### 2. Disable verified boot · data wipe

```bash
adb reboot bootloader
fastboot --disable-verity --disable-verification flash vbmeta blank_vbmeta.img
fastboot reboot
```

Both flags are required. Fastboot resolves `vbmeta` to the active slot. Android may report that it cannot load the system. In recovery, choose **Factory data reset** with the volume keys and confirm with the power button.

If the Walkman logo stays on screen for a minute or two, hold the power button to restart into recovery. After the reset, complete setup and [enable USB debugging](#enable-adb) again.

### 3. Build and pack the kernel

```bash
docker/zxbuild all &&
kernel/pack-boot.py /path/to/boot.img \
  kernel/out/arch/arm64/boot/Image boot-zx500-usb-dac.img
```

The first build downloads several GB, compiles the kernel and both bridge binaries, and runs the [audio tests](tests/README.md). Replace `/path/to/boot.img` with the verified stock image path. The packer replaces the kernel while preserving Sony's original ramdisk offset.

### 4. Flash the kernel and install KernelSU

```bash
adb reboot bootloader
./flash.sh boot-zx500-usb-dac.img
```

[flash.sh](flash.sh) checks the boot image header and targets `boot_a`. Confirm that the active slot is `a` before typing `flash`. The script reboots the player after flashing.

The kernel includes KernelSU. Install the matching **v0.6.7** manager after Android boots. Check the downloaded APK against the hash below before installing it.

```bash
curl -fLO https://github.com/tiann/KernelSU/releases/download/v0.6.7/KernelSU_v0.6.7_11210-release.apk
echo '25b117052e972210d9b3dcf826d6a9cbf96bd2ae5e098d622104304d21282dc4  KernelSU_v0.6.7_11210-release.apk' | shasum -a 256 -c - &&
adb install KernelSU_v0.6.7_11210-release.apk
```

Open **KernelSU** on the player and grant root access to **shell**.

### 5. Deploy the app and startup service

**Upgrading from 1.1** requires a one-time reinstall if the signing certificate differs. ZX DAC 2.7.1 uses a new signing key. Uninstall the older ZX DAC (`com.zx.dac`) before deploying, then grant root again. Uninstalling clears private app data and preserves the volume ceiling and charge settings in `/data/adb/`.

```bash
./deploy.sh
```

For Wi-Fi ADB or multiple devices, use `ADB_SERIAL=192.168.1.20:5555 ./deploy.sh` with your player's address or serial. This installs the bridge, control script, boot service and app, and enables DAC mode at boot. Restart the player.

### 6. Grant the app root and check playback

Open **ZX DAC** and grant it root access in KernelSU. Select **ZX500 USB-DAC** on the computer, start at low volume and play a track. Check that the app shows the selected sample rate.

## Daily use

- **macOS** — Select the output in Sound settings. Choose the sample rate in Audio MIDI Setup.
- **Windows 11** — Select the output and format in Sound settings.
- **On the Walkman** — Pause playback and lower the volume, then tap a mode in **ZX DAC**. Switching takes effect without a reboot.

### ZX DAC 2.7.1 modes

| Mode | Operation |
|---|---|
| USB DAC | Select **ZX500 USB-DAC** on the computer. The app shows host connection, PCM, sample rate and measured bitrate. USB DAC starts automatically on boot. |
| BT DAC | Connect up to two phones to **ZX505 BT DAC**. The top row identifies the playing source and the card shows its codec, sample rate and measured bitrate. Only paired devices may reconnect by default. Tap **Pair new device** to allow pairing for up to two minutes. The window closes when both slots fill and stays closed after either phone disconnects. |
| Normal | Stop both receivers and return to local playback with global settings intact. Choose file transfer in Android USB settings if needed. |

**Dual connections** require the updated app, controller and receiver. Pause the playing phone and play the other one. When both stream, the first keeps the output until it suspends, disconnects, produces no decoded audio for 750 ms or stays near silent for about a third of a second. This allows handoff when a paused phone keeps sending silent packets. Disconnect one phone before adding a third.

BT DAC takes control of the radio. The app asks before turning off system Bluetooth and restores it on exit. Both BT DAC and Normal select Normal for the next boot. Pairings are retained.

**Bluetooth setup** requires a [local receiver build](receiver/README.zh-CN.md). Run `./receiver/build.sh` before `./deploy.sh`. With the updated app and controller installed, run `./receiver/run.sh install` in Normal mode after building. The APK excludes the receiver. Deployment preserves any installed receiver when no local build exists.

The app refreshes about once per second. Bluetooth bitrate uses roughly two seconds of received encoded payload, excluding RTP headers and including AAC LATM framing. USB uses captured frames and their ALSA timestamps at 48 bits per stereo frame. Silent PCM still counts. The USB audio interface does not supply the computer name.

The player automatically reopens both audio devices after a rate change or stream failure. You can switch formats without reconnecting the cable. Android notification sounds cannot retune the DAC clock during USB playback. The production bridge writes no periodic logs to flash.

### If the DAC is missing on a Mac

A directly connected Mac may keep showing the previous USB device when the Walkman switches modes. Wait for the player to finish booting, then reconnect the cable once. A USB hub or Thunderbolt dock also worked in testing.

### Volume ceiling

Tap the **Volume ceiling** row, enter a whole number from 1 to 120, check the dB preview and tap **OK**. The app also shows the active ceiling when it differs from the saved value.

The default ceiling is **100** on Sony's 0–120 scale (−10 dB). Each step is 0.5 dB and 120 is full scale. The [Sony codec driver](kernel/zx500-global-volume.patch) enforces the limit on wired output in USB DAC, Bluetooth DAC and Normal mode. Lowering the ceiling caps playback immediately. Raising it leaves the current volume unchanged. Restart USB DAC to extend the range advertised to the host after raising the ceiling.

### Connecting a phone over USB

Select **USB DAC** on the player, then connect a phone that supports USB host mode and USB audio with a data-capable USB-C cable. The phone acts as the host and the ZX505 as the audio device. Some phones require OTG to be enabled. If the phone shows **USB controlled by**, select **This device** on the phone.

This requires both the [kernel patch](kernel/zx500-typec.patch) and the [controller](usb-dac.sh). While USB DAC is active, the ZX505 stays in sink mode across reconnects so it cannot supply power to the phone. If the player is already hosting when USB DAC starts, the driver briefly disconnects to renegotiate. Android controls the role until autostart runs. Normal and Bluetooth modes restore the previous port configuration. Older kernels retain their existing dual-role behavior.

The phone may still supply power to the player. To reduce that load, see **Use battery only** below. The role changes have been tested in simulation. Repeated connections and playback with a phone still need hardware testing.

### Using the player’s battery with a phone

With USB power connected, enable **Use battery only** under **Global settings** in any mode. USB audio stays connected in USB DAC mode. Turn the switch off to restore USB power with the saved charge limits.

Tap the icon, text or percentage on the left of **Use battery only** to set the USB return level. The switch on the right toggles power directly. The default is **10%**. Pick 5%–99% in one-point increments. The controller saves it in `/data/adb/usbdac.battery_resume`. At or below that level the kernel restores USB input even with the app closed. Charging still follows your charge limits and system policy. Editing the level never enables battery-only mode.

Switching modes preserves the switch. Unplugging or rebooting clears it. The percentage persists. Gauge errors, thermal trips and charger faults also return control to the system. A connected phone may then start supplying power again. The phone still consumes power for USB host operation and connection detection. Android may still show a plugged-in icon.

Update the [app](ZX-DAC.apk), [controller](usb-dac.sh) and kernel together. The [power patch](kernel/zx500-battery-only.patch) uses BQ25898 `EN_HIZ` to isolate the USB power input while preserving the negotiated input current limit. Sony’s `diag_vbus_sink_current` diagnostic override expires after 180 seconds. The new switch leaves it untouched and requires no keepalive or running app. In `appstatus`, `BATTERYONLY=1` means the driver enabled battery mode and read back the high-impedance bit. A value of `0` means the mode is off.

On an NW-ZX505 (4.04.00 CHN) streaming silence from a Mac at 384 kHz, REG00 still read `0xdc` after about 200 seconds on battery. It returned to `0x5c` when switched off. The diagnostic setting stayed at `-1` and both PCM start times held steady. Phone compatibility and residual USB current remain unmeasured.

### Charge protection (experimental)

Under **Global settings**, tap **Charging**, drag the slider or tap **50%, 60%, 70%, 80%, 90% or 100%**, then tap **OK**. The default 100% setting uses normal system charging. Other steps resume five percentage points below the ceiling by default, for example 70% to pause and 65% to resume. Select **Custom resume level** to choose from 40% to one percentage point below the ceiling. For example, a 70% ceiling allows 40%–69%. The settings row shows the ceiling only. Tap it to check the resume level. The controller saves both in `/data/adb/usbdac.charge`. They take effect immediately in all three modes and stay active across mode changes.

While awake with input power and protection enabled, the charger thread checks the gauge on events and about every 15 seconds. At the ceiling it sets BQ25898 `ICHG=0`, preserving USB input and Sony thermal controls. It does not force discharge above the limit. The battery can still supplement a weak USB supply. A gauge read failure returns control to Sony.

On the NW-ZX505 (4.04.00 CHN) at 100% battery, disabling and re-enabling protection during a 384 kHz silent stream changed `ICHG` from 0 to 960 mA and back to 0. The USB input limit stayed at 1.5 A. Capture and playback continued without restarting. Natural crossings of both thresholds and long-term battery current remain unverified.

Update [ZX DAC 2.7.1](ZX-DAC.apk), the [controller](usb-dac.sh), the [boot service](usb-dac-service.sh) and the kernel together. The boot service restores volume and charge limits and the USB return level even when USB DAC autostart is disabled.

In `appstatus`, `CHARGE` is the saved stop:resume pair and `CHARGEACTIVE` is the kernel setting. `0:0` means disabled. Refresh to see the latest battery status. `ICHG` is the programmed charge current in µA, not a measurement of battery current.

### Player commands

Run these in a shell on the player, for example after `adb shell`.

```sh
su -c 'sh /data/local/tmp/usb-dac.sh status'
su -c 'sh /data/local/tmp/usb-dac.sh appstatus'
su -c 'sh /data/local/tmp/usb-dac.sh select usb'
su -c 'sh /data/local/tmp/usb-dac.sh select bt'
su -c 'sh /data/local/tmp/usb-dac.sh select normal'
su -c 'sh /data/local/tmp/usb-dac.sh dac'         # enter DAC mode, and at every boot
su -c 'sh /data/local/tmp/usb-dac.sh mtp'         # ordinary USB from the next boot
su -c 'sh /data/local/tmp/usb-dac.sh off'         # stop now
su -c 'sh /data/local/tmp/usb-dac.sh maxvol 100'  # volume ceiling, 1–120
su -c 'sh /data/local/tmp/usb-dac.sh battery resume 10'  # return to USB at 10%
su -c 'sh /data/local/tmp/usb-dac.sh battery on'  # battery only for this connection
su -c 'sh /data/local/tmp/usb-dac.sh battery off' # restore USB power
su -c 'sh /data/local/tmp/usb-dac.sh chargelimit 70 65'  # pause at 70%, resume at 65%
su -c 'sh /data/local/tmp/usb-dac.sh chargelimit off'    # disable protection
```

In `appstatus`, check `HOSTRATE` for the active capture rate. `RATE` can still show the initial 48000 Hz. `MAXVOLACTIVE` shows the ceiling currently in effect. `LASTERROR` records the most recent startup failure across reboots.

## Playback measurements

The USB host and the DAC have independent clocks. At 384 kHz, a 21 ppm difference amounts to about eight frames per second. Over time, even that small mismatch can empty one audio buffer or fill the other.

The bridge now monitors **both capture and playback**. It adjusts the correction rate continuously and preserves the original samples in ordinary 512-frame blocks. When a correction is needed, it spreads one extra or one fewer input frame over 8–12 ms.

We compared two builds of the new drift controller on the same NW-ZX505 at **384 kHz, 24-bit stereo**. The baseline used scalar FIR interpolation and normal scheduling. The optimized build precomputes coefficients, uses ARM64 NEON and raises the PCM thread's priority.

| Measurement | Before optimization | After optimization |
|---|---:|---:|
| Mean FIR CPU time per block, offline benchmark | 750 µs | 325 µs |
| Peak FIR elapsed time during playback | 8.211 ms | 0.858 ms |
| Longest gap between writes after startup | 12.9 ms | 8.1 ms |
| PCM thread time waiting for CPU in a separate 60 s run | 414 ms | 30 ms |
| Playback underruns (XRUNs) | 0 | 0 |

Both playback runs lasted four minutes with automatic correction. The optimized run completed all **1,807 corrections** in under 8 ms each. The first 10-second window includes startup buffering and is excluded from the write-gap comparison. CPU load and frequency varied between runs. These results describe timing on one device. Long-term stability and audible differences require separate tests.

The [regression suite](tests/README.md) separately covers **60 simulated hours** across all eight rates, including four hours each at +79 and −79 ppm at 48 kHz.

<details>
<summary>How the bridge keeps the clocks in sync</summary>

`UAC2 adaptive OUT → ALSA capture (card2) → uac2bridge → Sony playback (card1)`

- Before playback, the bridge allows up to about 16–17.4 ms to build a capture reserve. Automatic correction begins after five seconds.
- Every 150 ms the controller subtracts free playback frames from readable capture frames. A proportional–integral controller filters this level and adjusts the rate within ±80 ppm. It carries fractional frame credit between blocks. At 7/8 capture capacity the bridge restarts the stream. Sustained offsets beyond the limit can still interrupt playback.
- Correction blocks use a Blackman-windowed sinc filter with 64 taps at 44.1/48 kHz and 16 at higher rates. Stereo processing uses double precision. Each channel stays within its input block's sample range.
- The bridge tries to lock about 1.2 MiB of audio memory. Only the PCM thread requests the lowest `SCHED_RR` priority during streaming. If unavailable, it tries nice −10.

</details>

## Diagnostics

`bridge/uac2bridge-diag` prints statistics to stderr every 10 seconds. For a manual test, keep DAC mode active and stop the production process before starting the diagnostic binary as root. Run it from a separate path. The launcher discards stderr, so run the binary directly and capture output on the computer or in temporary memory. Stop it and restart the production bridge when finished.

Leave the argument empty to measure real drift. `-1` forces expansion and `+1` forces compression about once per second.

| Log fields | Interpretation |
|---|---|
| `cap`, `play_min`, `wl_filt` | Sampled capture range, minimum sampled playback queue, filtered combined level (frames) |
| `ppm`, `integral` | Correction command and integral term at the end of the window. Positive correction consumes more input. |
| `drop`, `ins` | Single-frame compressions and expansions within the window |
| `XRUN`, `highwater_recoveries` | Playback underruns in this window and cumulative capture high-water recoveries |
| `fir_n`, `fir_over` | Number of corrections and calls taking at least the block's audio duration |
| `fir_sum_ms`, `fir_ms.max` | Total and peak elapsed time spent interpolating (ms) |
| `cpu_sum_ms`, `cpu_max_ms` | Total and peak thread CPU time spent interpolating (ms) |
| `offcpu_max_ms` | Largest per-call gap between elapsed and CPU time, an estimate of time spent waiting or preempted (ms) |

## Build and test

```bash
docker/zxbuild images    # build the toolchain image
docker/zxbuild fetch     # clone the Sony kernel tree at its pinned commit
docker/zxbuild kernel    # -> kernel/out/arch/arm64/boot/Image
docker/zxbuild bridge    # -> bridge/uac2bridge, bridge/uac2bridge-diag
docker/zxbuild test      # drift and resampler tests
docker/zxbuild all       # everything above
docker/zxbuild shell     # a shell inside the image
```

Run `tests/run.sh` for a local check with a C compiler, ASan and UBSan. The tests build against the same headers as the bridge. See [tests/README.md](tests/README.md) for coverage and thresholds.

| Component | Pinned to |
|---|---|
| Sony/community kernel | [`97lily/2019_android_walkman`][walkman] commit `1b316da17a6f4c50511f46498de0a16dd53231d9`, directory `kernel_imx/` |
| tinyalsa | commit `e43025bbf702eb7dd8edd48c1eb50530c60f1de8` |
| Build image | Ubuntu 16.04, arm64 — GCC 4.9.3 for the kernel, GCC 5.4 for the bridge |
| Sony boot image | firmware 4.04.00 CHN, SHA-256 `e2e398948de76977549d922f8c0891969a3277813e83c75462bbf184c24a193a` |

The [Dockerfile](docker/Dockerfile) uses Ubuntu 16.04 because the Sony boot image reserves only 28,940,800 bytes for the kernel. GCC 4.9 produces an image that fits. The kernel tree and tinyalsa live in the `zx500-src` Docker volume. Flash and deploy from the host computer.

After rebuilding, run `shasum -a 256 -c SHA256SUMS` to verify the release files. To rebuild the app separately, run `app/build.sh` with Android SDK build-tools 37, platform 34 and a JDK. Keep `app/local.keystore` for later updates or configure `APK_KEYSTORE`, `APK_KEY_ALIAS` and `APK_KEY_PASS`.

### Source files

[USB audio bridge](bridge/uac2bridge.c) · [Drift controller](bridge/drift.h) · [FIR interpolator](bridge/resampler.h) · [Kernel patch](kernel/zx500-usb-dac.patch) · [USB controls](usb-dac.sh) · [Boot service](usb-dac-service.sh) · [Android app](app/)

## Safety and recovery

- If volume or mute cannot be verified, DAC mode refuses to start. On failure, the launcher attempts to restore Android USB and saves the reason in `/data/adb/usbdac.lasterror`.
- `flash.sh` writes only `boot_a` and leaves `vbmeta` and user data untouched. It refuses a reported slot other than `a`. If the bootloader does not report a slot, it warns and still prompts for confirmation.
- On this bootloader, `fastboot boot` reports success but starts the installed kernel. If the player fails to boot, hold **Vol− + FF** through a restart to enter fastboot and flash a known-good Sony boot image back to `boot_a`.
- Testing used SELinux permissive mode. Enforcing mode remains unverified.

## License

GPL-2.0 — see [LICENSE](LICENSE).

`kernel/zx500-usb-dac.patch` is a derivative work of the Linux kernel and is
necessarily GPL-2.0; the rest of the repository is released under the same
licence. The bridge statically links [tinyalsa](https://github.com/tinyalsa/tinyalsa)
(BSD-3-Clause), fetched at build time rather than vendored here. Sony's firmware
and stock boot image are proprietary and are not redistributed.

[walkman]: https://github.com/97lily/2019_android_walkman
