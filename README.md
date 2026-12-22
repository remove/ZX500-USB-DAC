<p align="center"><img src="docs/images/zx-dac.svg" width="88" height="88" alt="ZX DAC"></p>
<h1 align="center">ZX DAC</h1>

<p align="center"><strong>English</strong> · <a href="README.zh-CN.md">简体中文</a></p>

Plug your headphones into a **Sony Walkman NW-ZX505** and listen to your computer or phone over USB at up to **24-bit / 384 kHz**. You can also connect two Bluetooth sources or switch back to local playback.

**[First installation](#first-installation) · [Upgrade to 2.7.2](https://github.com/remove/ZX-DAC/releases/tag/v2.7.2) · [Optional guides](#optional-guides)**

| USB DAC · 384 kHz PCM | BT DAC · Two sources | Normal · Local playback |
|:---:|:---:|:---:|
| [![Receiving 24-bit USB audio](docs/images/usb.png)](docs/images/usb.png) | [![Two sources connected with LDAC playing at 96 kHz](docs/images/bluetooth.png)](docs/images/bluetooth.png) | [![Local playback, file transfer and global settings](docs/images/normal.png)](docs/images/normal.png) |

**Tested on the NW-ZX505 running 4.04.00 CHN** · [Charge limits, automatic top-ups and battery-only power](#global-settings) have been verified on this player. Other models and firmware remain untested.

## First installation

**One installation gives you USB DAC, BT DAC and Normal mode.** In step 6, pick a source and play your first track.

> [!WARNING]
> Starting from stock firmware, **steps 2 and 3 each erase the player**. Back up your files and stock `boot.img`, and read the [recovery instructions](#safety-and-recovery). Already using ZX DAC? Follow the [upgrade guide](https://github.com/remove/ZX-DAC/releases/tag/v2.7.2).
>
> This is an unofficial project with no affiliation to Sony. Modifying the player risks boot failure, data loss and loss of warranty. See the [license](LICENSE).

<a id="what-you-need"></a>

### 1. Build the complete package on your computer

Have a USB data cable ready and install the following tools.

- **Build tools** — Bash, Git, Python 3, `curl`, `shasum` and Docker. The first build downloads several GB.
- **Android tools** — `adb`, `fastboot`, JDK 17 or later, Android SDK Platform 34 and Build Tools 37.0.0. Set `JAVA_HOME` and `ANDROID_SDK` to the JDK and SDK root directories respectively.
- **Audio tools** — FFmpeg with AAC, aptX and SBC encoders. The Bluetooth receiver builds locally using [third-party dependencies](#license).

Start Docker and run the commands in order. Stop if any command fails.

```bash
git clone https://github.com/remove/ZX-DAC.git &&
cd ZX-DAC &&
shasum -a 256 -c SHA256SUMS
```

Extract the stock `boot.img` from the unpacked 4.04 CHN fastboot firmware linked in the [community guide][walkman]. Copy it into the `ZX-DAC` directory and stay there for the remaining commands. The following commands verify the stock image, build the kernel, USB bridge, Bluetooth receiver and app, run tests and pack the boot image.

```bash
echo 'e2e398948de76977549d922f8c0891969a3277813e83c75462bbf184c24a193a  boot.img' | shasum -a 256 -c - &&
docker/zxbuild all &&
kernel/pack-boot.py boot.img kernel/out/arch/arm64/boot/Image boot-zx-dac.img
```

**Wait for `wrote boot-zx-dac.img` before continuing.** Keep the entire `ZX-DAC` directory. Step 5 installs the Bluetooth receiver you just built.

### 2. Unlock the bootloader · first wipe

Connect only this player. If the bootloader is already unlocked, confirm USB debugging is authorized and go to step 3.

<a id="enable-adb"></a>On the player, open **Settings → About** and tap **Build number** seven times. In **Developer options**, enable **OEM unlocking** and **USB debugging**. Connect the player and accept the USB debugging prompt.

```bash
adb reboot bootloader &&
fastboot oem unlock &&
fastboot reboot
```

The unlock command can stay silent for about 80 seconds on the tested firmware. The [community guide][walkman] reports up to 500 seconds on other devices. **Wait for it to finish before disconnecting.**

After the wipe, complete Android setup, enable USB debugging again and authorize the computer.

### 3. Disable verified boot · second wipe

```bash
adb reboot bootloader &&
fastboot --disable-verity --disable-verification flash vbmeta blank_vbmeta.img &&
fastboot reboot
```

Both flags are required. Fastboot resolves `vbmeta` to the active slot. Android may report that it cannot load the system. In recovery, choose **Factory data reset** with the volume keys and confirm with the power button.

If the Walkman logo stays on screen for a minute or two, hold the power button to restart into recovery. After the reset, complete setup and [enable USB debugging](#enable-adb) again.

### 4. Flash the kernel and authorize shell

Run the commands below. At the [flash.sh](flash.sh) prompt, **type `flash` only after confirming that slot `a` is active**. The script writes `boot_a` and reboots the player.

```bash
adb reboot bootloader &&
./flash.sh boot-zx-dac.img
```

Once Android has booted, download, verify and install the matching KernelSU **v0.6.7** manager.

```bash
curl -fLO https://github.com/tiann/KernelSU/releases/download/v0.6.7/KernelSU_v0.6.7_11210-release.apk &&
echo '25b117052e972210d9b3dcf826d6a9cbf96bd2ae5e098d622104304d21282dc4  KernelSU_v0.6.7_11210-release.apk' | shasum -a 256 -c - &&
adb install KernelSU_v0.6.7_11210-release.apk
```

Open **KernelSU** on the player and grant root access to **shell**.

### 5. Install the app, USB bridge and Bluetooth receiver

On the computer, verify the Bluetooth receiver and install it together with the USB bridge, signed app, controller and boot service.

```bash
(cd receiver/.build && shasum -a 256 -c receiver.sha256) &&
./deploy.sh && adb reboot
```

If you do not see both `zx-sink: OK` and `receiver.jar: OK`, check the build in step 1.

### 6. Play your first track

After the reboot, open **ZX DAC** and grant it root access in KernelSU. Plug your headphones into the Walkman, turn the volume down and choose how to listen.

| Select in ZX DAC | What to do next |
|---|---|
| **USB DAC** | Select **ZX500 USB-DAC** in Sound settings on macOS or Windows 11, or connect a phone that supports USB audio with a USB-C data cable. Start playback. |
| **BT DAC** | Tap **Pair new device**. Within two minutes, connect to **ZX505 BT DAC** in the Bluetooth settings on your phone or computer and start playback. |
| **Normal** | Open a music app on the Walkman and play a local track. |

> [!TIP]
> **Once you hear music, you’re done.** All three modes are ready. Tap the tabs at the top to switch between them. Close the terminal and enjoy the music.

---

## Optional guides

Open any topic you need. You can leave the default settings in place and skip all tests for everyday listening.

<a id="daily-use"></a>

<details>
<summary><strong>Daily use · Modes, phones and Mac detection</strong></summary>

- **macOS** — Select the output in Sound settings. Choose the sample rate in Audio MIDI Setup.
- **Windows 11** — Select the output and format in Sound settings.
- **On the Walkman** — Pause playback and lower the volume, then tap a mode in **ZX DAC**. Switching takes effect without a reboot.

| Mode | Operation |
|---|---|
| USB DAC | Connect a phone over USB or select **ZX500 USB-DAC** on the computer. The app shows host connection, PCM, sample rate and measured bitrate. USB DAC starts automatically on boot. |
| BT DAC | Connect up to two phones to **ZX505 BT DAC**. The top row identifies the playing source and the card shows its codec, sample rate and measured bitrate. Only paired devices may reconnect by default. Tap **Pair new device** to allow pairing for up to two minutes. The window closes when both slots fill and stays closed after either phone disconnects. |
| Normal | Stop both receivers and return to local playback with global settings intact. Choose file transfer in Android USB settings if needed. |

Control volume and mute on the computer. USB follows the host at 44.1, 48, 88.2, 96, 176.4, 192, 352.8 and 384 kHz and compensates for clock drift automatically.

The player automatically reopens both audio devices after a rate change or stream failure. You can switch formats without reconnecting the cable. Android notification sounds cannot retune the DAC clock during USB playback. The production bridge writes no periodic logs to flash.

### If the DAC is missing on a Mac

A directly connected Mac may keep showing the previous USB device when the Walkman switches modes. Wait for the player to finish booting, then reconnect the cable once. A USB hub or Thunderbolt dock also worked in testing.

### Connecting a phone over USB

Select **USB DAC** on the player, then connect a phone that supports USB host mode and USB audio with a data-capable USB-C cable. The phone acts as the host and the ZX505 as the audio device. Some phones require OTG to be enabled. If detection fails, check that **USB controlled by** on the phone shows **This device**.

This requires both the [kernel patch](kernel/zx500-typec.patch) and the [controller](usb-dac.sh). While USB DAC is active, the ZX505 stays in sink mode across reconnects so it cannot supply power to the phone. If the player is already hosting when USB DAC starts, the driver briefly disconnects to renegotiate. Android controls the role until autostart runs. Normal and Bluetooth modes restore the previous port configuration. Older kernels retain their existing dual-role behavior.

The phone may still supply power to the player. To reduce that load, see **Use battery only** below. USB role selection was verified with a phone connected to the ZX505.

To check the connection, run `sh /data/local/tmp/usb-dac.sh status` as root on the player. USB DAC mode should show `dac_sink_only=1 port_role=sink`. The value `connect_to=source` describes the **other device**. If you see `unsupported`, check that the installed kernel has the Type-C patch.

</details>

<a id="bluetooth"></a>

<details>
<summary><strong>BT DAC · Pairing a second device and switching sources</strong></summary>

Bluetooth supports LDAC, AAC, classic aptX and SBC, negotiated by the source. Keep the first device connected, tap **Pair new device** again and choose **ZX505 BT DAC** on the second phone or computer.

**Dual connections** require the updated app, controller and receiver. Pause the playing phone and play the other one. When both stream, the first keeps the output until it suspends, disconnects, produces no decoded audio for 750 ms or stays near silent for about a third of a second. This allows handoff when a paused phone keeps sending silent packets. Disconnect one phone before adding a third.

BT DAC takes control of the radio. The app asks before turning off system Bluetooth and restores it on exit. Both BT DAC and Normal select Normal for the next boot. Pairings are retained.

</details>

<a id="global-settings"></a>

<details>
<summary><strong>Global settings · Volume ceiling, charging and battery power</strong></summary>

**Tested on the NW-ZX505 running 4.04.00 CHN.** Checks covered charging behavior within the target range, automatic top-ups below the range and running on the player’s battery alone. These controls are available in all three modes.

### Volume ceiling

Tap the **Volume ceiling** row, enter a whole number from 1 to 120, check the dB preview and tap **OK**. The app also shows the active ceiling when it differs from the saved value.

The default ceiling is **100** on Sony's 0–120 scale (−10 dB). Each step is 0.5 dB and 120 is full scale. The [Sony codec driver](kernel/zx500-global-volume.patch) enforces the limit on wired output in USB DAC, Bluetooth DAC and Normal mode. Lowering the ceiling caps playback immediately. Raising it leaves the current volume unchanged. Restart USB DAC to extend the range advertised to the host after raising the ceiling.

### Charging limits

Open **Global settings → Charging**, select a ceiling and tap **OK**. The default **100%** uses system charging. Other ceilings are 50%, 60%, 70%, 80% and 90%. Charging resumes five percentage points below the ceiling by default. **Custom resume level** accepts 40% to one point below the ceiling. Tap the row to check both values.

For example, with USB power connected, set **80% to stop and 75% to resume**.

| Battery level | Behavior |
|---|---|
| At or above 80% | Pause charging, keep USB input available and avoid forced discharge |
| Between 75% and 80% | Keep the previous state. At 78% after dropping from 80%, charging stays paused. At 78% after rising from 75%, charging continues. |
| At or below 75% | Resume charging up to the ceiling |

Changes apply immediately and persist across modes.

### Use battery only

With USB power connected, enable **Use battery only** under **Global settings** in any mode. USB audio stays connected in USB DAC mode. Turn the switch off to restore USB power with the saved charge limits.

Tap the icon, text or percentage on the left of **Use battery only** to set the USB return level. The switch on the right toggles power directly. The default is **10%**. Pick 5%–99% in one-point increments. At or below that level the kernel restores USB input even with the app closed. Charging still follows your charge limits and system policy. Editing the level never enables battery-only mode.

Switching modes preserves the switch. Unplugging or rebooting clears it. The percentage persists. Gauge errors, thermal trips and charger faults also return control to the system. A connected phone may then start supplying power again. The phone still consumes power for USB host operation and connection detection. Android may still show a plugged-in icon.

</details>

<details>
<summary><strong>Power tests · Charger and battery behavior</strong></summary>

The [app](ZX-DAC.apk), [controller](usb-dac.sh), [boot service](usb-dac-service.sh) and kernel share responsibility for global settings. The boot service restores volume and charge limits and the USB return level even when USB DAC autostart is disabled.

### Charge protection

The controller saves the two thresholds in `/data/adb/usbdac.charge`.

While awake with input power and protection enabled, the charger thread checks the gauge on events and about every 15 seconds. At the ceiling it sets BQ25898 `ICHG=0`, preserving USB input and Sony thermal controls. It does not force discharge above the limit. The battery can still supplement a weak USB supply. A gauge read failure returns control to Sony.

On the NW-ZX505 (4.04.00 CHN) at 100% battery, disabling and re-enabling protection during a 384 kHz silent stream changed `ICHG` from 0 to 960 mA and back to 0. The USB input limit stayed at 1.5 A. Capture and playback continued without restarting.

In `appstatus`, `CHARGE` is the saved stop:resume pair and `CHARGEACTIVE` is the kernel setting. `0:0` means disabled. Refresh to see the latest battery status. `ICHG` is the programmed charge current in µA, not a measurement of battery current.

### Battery power

The USB return level is saved in `/data/adb/usbdac.battery_resume`.

The [power patch](kernel/zx500-battery-only.patch) uses BQ25898 `EN_HIZ` to isolate the USB power input while preserving the negotiated input current limit. Sony’s `diag_vbus_sink_current` diagnostic override expires after 180 seconds. Battery-only mode leaves it untouched and requires no keepalive or running app. In `appstatus`, `BATTERYONLY=1` means the driver enabled battery mode and read back the high-impedance bit. A value of `0` means the mode is off.

On an NW-ZX505 (4.04.00 CHN) streaming silence from a Mac at 384 kHz, REG00 still read `0xdc` after about 200 seconds on battery. It returned to `0x5c` when switched off. The diagnostic setting stayed at `-1` and both PCM start times held steady.

These checks verify function. Register values and status readings do not quantify residual USB current or actual battery current over long playback sessions.

</details>

<a id="playback-measurements"></a>

<details>
<summary><strong>Playback measurements · 384 kHz performance and clock drift</strong></summary>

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

### How the bridge keeps the clocks in sync

`UAC2 adaptive OUT → ALSA capture (card2) → uac2bridge → Sony playback (card1)`

- Before playback, the bridge allows up to about 16–17.4 ms to build a capture reserve. Automatic correction begins after five seconds.
- Every 150 ms the controller subtracts free playback frames from readable capture frames. A proportional–integral controller filters this level and adjusts the rate within ±80 ppm. It carries fractional frame credit between blocks. At 7/8 capture capacity the bridge restarts the stream. Sustained offsets beyond the limit can still interrupt playback.
- Correction blocks use a Blackman-windowed sinc filter with 64 taps at 44.1/48 kHz and 16 at higher rates. Stereo processing uses double precision. Each channel stays within its input block's sample range.
- The bridge tries to lock about 1.2 MiB of audio memory. Only the PCM thread requests the lowest `SCHED_RR` priority during streaming. If unavailable, it tries nice −10.

</details>

<a id="diagnostics"></a>

<details>
<summary><strong>Diagnostics · Status, player commands and audio logs</strong></summary>

The app refreshes about once per second. Bluetooth bitrate uses roughly two seconds of received encoded payload, excluding RTP headers and including AAC LATM framing. USB uses captured frames and their ALSA timestamps at 48 bits per stereo frame. Silent PCM still counts. The USB audio interface does not supply the computer name.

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

### Audio diagnostic logs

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

</details>

<a id="build-and-test"></a>

<details>
<summary><strong>Build and test · Dependencies, APK signing and source files</strong></summary>

Run `docker/zxbuild all` from the repository root to build the kernel, both USB bridges, Bluetooth receiver and Android app and run the [regression tests](tests/README.md). It does not connect to or flash the player. The kernel and native audio code build in a Linux ARM64 container. Java compilation, APK signing and audio vector generation run on the host.

Use Docker 23 or later, or set `DOCKER_BUILDKIT=1` on older versions. The build uses Linux ARM64. Docker Desktop supports emulation on Intel/AMD hosts. With a standalone Docker Engine, install ARM64 emulation if needed using `docker run --privileged --rm tonistiigi/binfmt --install arm64`.

See the [setup requirements](#what-you-need) for dependencies. For nonstandard SDK layouts, set `ANDROID_PLATFORM_JAR` to the path of `android.jar` and `ANDROID_BUILD_TOOLS` to the tools directory.

| Command | Result |
|---|---|
| `docker/zxbuild all` | Full build including USB, Bluetooth, app and tests |
| `docker/zxbuild usb` | Kernel and USB bridge development with C and shell tests. Use `all` for first installation. |
| `docker/zxbuild images` · `docker/zxbuild fetch` | Prepare the toolchain image and pinned kernel checkout respectively |
| `docker/zxbuild kernel` | Apply the USB audio, charging, battery power, volume and Type-C patches and build `kernel/out/arch/arm64/boot/Image` |
| `docker/zxbuild bridge` | Build `bridge/uac2bridge` and `bridge/uac2bridge-diag` |
| `docker/zxbuild receiver` | Build `zx-sink` and `receiver.jar` in `receiver/.build/`, test two-source handoff and verify 18 audio vectors |
| `docker/zxbuild app` | Sign and verify `app/out/ZX-DAC.apk` locally, keeping the root release APK intact |
| `docker/zxbuild test` · `docker/zxbuild java-test` | Test device policies, drift and FIR in Docker, then charging steps and USB/Bluetooth readings on the host |

Run `docker/zxbuild images` before individual native builds or container tests. The kernel also needs `docker/zxbuild fetch`. With matching caches, `ZX_USE_CACHE=1 docker/zxbuild all` skips the image build and kernel fetch. Run `tests/run.sh` directly on a host with a C compiler, ASan and UBSan.

To install your own APK on first deployment, run `APK_PATH="$PWD/app/out/ZX-DAC.apk" ./deploy.sh`. Back up `app/local.keystore` or configure `APK_KEYSTORE`, `APK_KEY_ALIAS` and `APK_KEY_PASS`. An app update requires the same signing key. The repository’s `SHA256SUMS` covers release files. A locally signed APK will have a different hash.

| Component | Pinned to |
|---|---|
| Sony/community kernel | [`97lily/2019_android_walkman`][walkman] commit `1b316da17a6f4c50511f46498de0a16dd53231d9`, directory `kernel_imx/` |
| tinyalsa | commit `e43025bbf702eb7dd8edd48c1eb50530c60f1de8` |
| Build image | Ubuntu 16.04, arm64 — GCC 4.9.3 for the kernel, GCC 5.4 for the bridge |
| Sony boot image | firmware 4.04.00 CHN, SHA-256 `e2e398948de76977549d922f8c0891969a3277813e83c75462bbf184c24a193a` |

The [Dockerfile](docker/Dockerfile) uses Ubuntu 16.04 because the Sony boot image reserves only 28,940,800 bytes for the kernel. GCC 4.9 produces an image that fits. The kernel tree and tinyalsa live in the `zx500-src` Docker volume. Flash and deploy from the host computer.

First installation uses the signed `ZX-DAC.apk` from the repository root and the locally built Bluetooth receiver. To rebuild just the receiver later, switch to Normal and run `docker/zxbuild receiver && ./receiver/run.sh install`. For Wi-Fi ADB or multiple devices, use `ADB_SERIAL=192.168.1.20:5555 ./deploy.sh` with the player’s address or serial.

The packer replaces only the kernel in the stock image and preserves the original ramdisk offset.

### Source files

[USB audio bridge](bridge/uac2bridge.c) · [Drift controller](bridge/drift.h) · [FIR interpolator](bridge/resampler.h) · [Kernel patch](kernel/zx500-usb-dac.patch) · [USB controls](usb-dac.sh) · [Boot service](usb-dac-service.sh) · [Android app](app/) · [Bluetooth receiver](receiver/) · [Type-C roles](kernel/zx500-typec.patch)

</details>

<a id="safety-and-recovery"></a>

<details>
<summary><strong>Safety and recovery · If the player fails to boot</strong></summary>

- If volume or mute cannot be verified, DAC mode refuses to start. On failure, the launcher attempts to restore Android USB and saves the reason in `/data/adb/usbdac.lasterror`.
- `flash.sh` writes only `boot_a` and leaves `vbmeta` and user data untouched. It refuses a reported slot other than `a`. If the bootloader does not report a slot, it warns and still prompts for confirmation.
- On this bootloader, `fastboot boot` reports success but starts the installed kernel. If the player fails to boot, hold **Vol− + FF** through a restart to enter fastboot and flash a known-good Sony boot image back to `boot_a`.
- Testing used SELinux permissive mode. Enforcing mode remains unverified.

</details>

<a id="license"></a>

<details>
<summary><strong>License and third-party dependencies</strong></summary>

GPL-2.0 — see [LICENSE](LICENSE).

`kernel/zx500-usb-dac.patch` is a derivative work of the Linux kernel and is
necessarily GPL-2.0. The rest of the repository is released under the same
licence. The bridge statically links [tinyalsa](https://github.com/tinyalsa/tinyalsa)
(BSD-3-Clause), fetched at build time rather than vendored here. Sony's firmware
and stock boot image are proprietary and are not redistributed.

The receiver build downloads and verifies third-party dependencies locally. The repository and releases exclude BTstack, the LDAC decoder and linked receiver binaries. See the [receiver build notes](receiver/README.zh-CN.md) and the upstream terms for [BTstack](https://github.com/bluekitchen/btstack/tree/51e11ce3692abfe31b4ee3d66cffdeb1ae1626f2), [FFmpeg](https://ffmpeg.org/) and [libldac-dec](https://github.com/O2C14/libldac-dec/tree/8c15f53b97c8322c18cff3fddf6d7129dbd3d349) before building.

</details>

[walkman]: https://github.com/97lily/2019_android_walkman
