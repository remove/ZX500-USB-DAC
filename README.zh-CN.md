<p align="center"><img src="docs/images/zx-dac.svg" width="88" height="88" alt="ZX DAC"></p>
<h1 align="center">ZX DAC</h1>

<p align="center"><a href="README.md">English</a> · <strong>简体中文</strong></p>

把耳机接到 **Sony Walkman NW-ZX505**，用 USB 听电脑或手机里的音乐，最高支持 **24 位 / 384 kHz**。也可以用蓝牙连接两台音源，或切回普通模式听本地音乐。

**[首次安装](#首次安装) · [升级到 2.7.2](https://github.com/remove/ZX-DAC/releases/tag/v2.7.2) · [选读](#选读)**

| USB DAC · 384 kHz PCM | 蓝牙 DAC · 双设备连接 | 普通模式 · 本地播放 |
|:---:|:---:|:---:|
| [![接收 24 位 USB 音频](docs/images/usb.png)](docs/images/usb.png) | [![两台音源已连接，当前播放 LDAC 96 kHz](docs/images/bluetooth.png)](docs/images/bluetooth.png) | [![本地播放、文件传输与全局设置](docs/images/normal.png)](docs/images/normal.png) |

**实测机型** · NW-ZX505 国行 4.04.00。已验证[充电保护、低电量补电和仅用电池供电](#全局设置)。其他机型和固件尚未验证。

## 首次安装

**六步装好 USB DAC、蓝牙 DAC 和普通模式。** 第 6 步选一个音源，听到音乐就可以关掉终端了。

> [!WARNING]
> 从原厂系统安装时，第 2 步和第 3 步会**各清空一次播放器**。请先备份个人数据，保留原厂 `boot.img` 以便[恢复](#安全与恢复)。已安装 ZX DAC 请按[升级说明](https://github.com/remove/ZX-DAC/releases/tag/v2.7.2)操作。
>
> 本项目与 Sony 无关联。改装有无法启动、数据丢失和失去保修的风险，详见[许可证](LICENSE)。

<a id="准备工作"></a>

### 1. 在电脑上构建完整版本

准备一条 USB 数据线，并在电脑上装好以下工具。

- **基础工具** — Bash、Git、Python 3、`curl`、`shasum` 和 Docker。首次构建会下载数 GB 文件。
- **Android 工具** — `adb`、`fastboot`、JDK 17 或更高版本、Android SDK Platform 34 和 Build Tools 37.0.0。将 `JAVA_HOME` 和 `ANDROID_SDK` 分别指向 JDK 和 SDK 根目录。
- **音频工具** — 带 AAC、aptX 和 SBC 编码器的 FFmpeg。蓝牙接收器会按[第三方依赖说明](#许可证)在本地构建。

启动 Docker，打开终端，按顺序执行命令。任一步报错请先停下。

```bash
git clone https://github.com/remove/ZX-DAC.git &&
cd ZX-DAC &&
shasum -a 256 -c SHA256SUMS
```

从[社区文档][walkman]链接的 4.04 国行解包版 fastboot 固件中提取原厂 `boot.img`，复制到刚进入的 `ZX-DAC` 目录。后续命令都在这个目录执行。下面会校验镜像，构建内核、USB 桥接程序、蓝牙接收器和应用，运行测试，最后打包启动镜像。

```bash
echo 'e2e398948de76977549d922f8c0891969a3277813e83c75462bbf184c24a193a  boot.img' | shasum -a 256 -c - &&
docker/zxbuild all &&
kernel/pack-boot.py boot.img kernel/out/arch/arm64/boot/Image boot-zx-dac.img
```

**看到 `wrote boot-zx-dac.img` 再继续。** 保留整个 `ZX-DAC` 目录，第 5 步会用到刚构建好的蓝牙接收器。

### 2. 解锁引导程序（第一次清空数据）

请只连接这一台播放器。如果已经解锁，确认 USB 调试已授权后直接进入第 3 步。

<a id="enable-adb"></a>打开播放器的**设置 → 关于本机**，连续点按**版本号**七次。在**开发者选项**里开启 **OEM 解锁**和 **USB 调试**，接上数据线，在播放器上授权这台电脑进行 USB 调试。

```bash
adb reboot bootloader &&
fastboot oem unlock &&
fastboot reboot
```

解锁过程中可能一直没有命令行输出。实测约需 80 秒，[社区文档][walkman]记录的其他设备最长约需 500 秒。**请等命令执行完毕，期间不要拔线。**

清空数据后，完成 Android 初始化，重新开启 USB 调试并授权电脑。

### 3. 关闭验证启动（第二次清空数据）

```bash
adb reboot bootloader &&
fastboot --disable-verity --disable-verification flash vbmeta blank_vbmeta.img &&
fastboot reboot
```

两个选项都要保留。fastboot 会自动选择当前槽位的 `vbmeta`。播放器重启后可能提示无法加载 Android。进入恢复模式后，用音量键选择**恢复出厂设置**，按电源键确认。

如果 Walkman 标志停留一两分钟仍无变化，长按电源键强制重启，进入恢复模式。重置完成后，再次完成初始化并[开启 USB 调试](#enable-adb)。

### 4. 刷入内核并授权 shell

运行下面的命令。看到 [flash.sh](flash.sh) 的确认提示时，**只有确认当前槽位是 `a` 才输入 `flash`**。脚本只写入 `boot_a`，完成后自动重启。

```bash
adb reboot bootloader &&
./flash.sh boot-zx-dac.img
```

等 Android 启动完成，再下载、校验并安装与内核匹配的 KernelSU 管理器 **v0.6.7**。

```bash
curl -fLO https://github.com/tiann/KernelSU/releases/download/v0.6.7/KernelSU_v0.6.7_11210-release.apk &&
echo '25b117052e972210d9b3dcf826d6a9cbf96bd2ae5e098d622104304d21282dc4  KernelSU_v0.6.7_11210-release.apk' | shasum -a 256 -c - &&
adb install KernelSU_v0.6.7_11210-release.apk
```

在播放器上打开 **KernelSU**，授予 **shell** root 权限。

### 5. 安装应用、USB 桥接程序和蓝牙接收器

在电脑上运行以下命令。先校验蓝牙接收器，再一起安装接收器、USB 桥接程序、签名版应用、控制脚本和开机服务。

```bash
(cd receiver/.build && shasum -a 256 -c receiver.sha256) &&
./deploy.sh && adb reboot
```

如果没有看到 `zx-sink: OK` 和 `receiver.jar: OK`，请回到第 1 步检查构建结果。

### 6. 播放第一首歌

重启后打开 **ZX DAC**，在 KernelSU 中授予它 root 权限。把耳机接到 Walkman 上，先调低音量，再选择一种听法。

| 在 ZX DAC 中选择 | 接下来怎么做 |
|---|---|
| **USB DAC** | 在 Mac 或 Windows 11 的声音设置中选择 **ZX500 USB-DAC**，或用 USB-C 数据线直连支持 USB 音频的手机，然后播放音乐。 |
| **蓝牙 DAC** | 点 **配对新设备**，两分钟内在手机或电脑的蓝牙设置中连接 **ZX505 BT DAC**，然后播放音乐。 |
| **普通模式** | 打开 Walkman 上的音乐应用，播放本地歌曲。 |

> [!TIP]
> **听到音乐就装好了。** 三种模式都已就绪，点顶部按钮即可切换。现在可以关掉终端，享受音乐。

---

## 选读

点开感兴趣的主题即可。日常听歌无需运行测试或调整参数。

<a id="日常使用"></a>

<details>
<summary><strong>日常使用 · 切换模式、连接手机、Mac 找不到 DAC</strong></summary>

- **macOS** — 在“声音”设置中选择输出设备，在“音频 MIDI 设置”中选择采样率。
- **Windows 11** — 在“声音”设置中选择输出设备和音频格式。
- **Walkman** — 打开 **ZX DAC**，点击顶部模式按钮即可切换，无需重启。先暂停当前音源并调低音量。

| 模式 | 操作与状态 |
|---|---|
| USB DAC | 手机通过 USB 直连，电脑选择 **ZX500 USB-DAC**。显示 USB 主机连接状态、PCM、采样率和实测码率。启用 USB DAC 开机自启。 |
| 蓝牙 DAC | 两台手机依次连接 **ZX505 BT DAC**。应用在上方标出播放设备、编码、采样率及实测码率，另一台显示“已连接”。默认只允许已配对设备回连。点“配对新设备”可开放配对两分钟，同时最多连接两台。连满后立即关闭配对，断开一台也不会自动开放。 |
| 普通模式 | 停止两种接收器，恢复本机播放，保留全局设置。文件传输可在系统 USB 设置中开启。 |

电脑可以直接调节音量和静音。USB 支持 44.1、48、88.2、96、176.4、192、352.8 和 384 kHz，自动跟随主机切换并补偿时钟漂移。

采样率切换或音频流中断时，桥接程序会自动重新打开采集和播放设备，无需重新插拔。Android 提示音不会改变 USB 播放的音频时钟。正式版桥接程序不会定期向闪存写日志。

### Mac 找不到 DAC 时

直连 Mac 时，播放器切换 USB 模式后，电脑有时仍显示之前的设备。等播放器开机完成，再拔插一次数据线。实测通过 USB 集线器或雷电扩展坞连接也可以避开这一问题。

### 手机通过 USB 连接

先在播放器上进入 **USB DAC**，再用支持数据传输的 USB-C 线直连支持 USB 主机和 USB 音频的手机。手机作为主机，ZX505 作为音频外设。部分手机需要先打开 OTG。若未识别，检查手机上的 **USB 控制方** 是否为 **此设备**。

这项功能需要同时更新[内核](kernel/zx500-typec.patch)和[控制脚本](usb-dac.sh)。USB DAC 启动后，ZX505 的 Type-C 端口固定为受电端，反复插拔也不会主动给手机供电。若启动时播放器已经是主机，驱动会短暂断开并重新协商。开机自启生效前仍由系统分配角色。切回普通或蓝牙模式会恢复进入 USB DAC 前的端口设置。旧内核沿用系统的双角色协商。

手机作为主机时仍可能给播放器供电。如需减少手机耗电，可使用下方的 **仅用电池供电**。已在 ZX505 上验证手机直连时的角色选择。

排查连接时，可在播放器的 root 终端运行 `sh /data/local/tmp/usb-dac.sh status`。USB DAC 模式应显示 `dac_sink_only=1 port_role=sink`。其中 `connect_to=source` 指**对端**是供电方。若显示 `unsupported`，请核对是否已刷入包含 Type-C 补丁的内核。

</details>

<a id="bluetooth"></a>

<details>
<summary><strong>蓝牙 DAC · 配对第二台设备与切换音源</strong></summary>

蓝牙支持 LDAC、AAC、标准 aptX 和 SBC，由发送端协商。要连接第二台音源，保持第一台连接，再点一次 **配对新设备**，在另一台手机或电脑上选择 **ZX505 BT DAC**。

**双设备切换**需要同时更新应用、控制脚本和接收器。先暂停当前手机，再播放另一台，无需断开蓝牙。两台同时播放时，先开始的一台保持输出。当前手机发出暂停信号、断开、连续 750 毫秒没有解码出音频，或持续静音约三分之一秒后，另一台有声音就会接手。要换第三台，先断开其中一台。

蓝牙 DAC 独占蓝牙控制器，应用会在关闭已开启的系统蓝牙前提示，正常切出时恢复。蓝牙 DAC 和普通模式均取消 USB 自启，下次开机进入普通模式。蓝牙配对记录保留。

</details>

<a id="全局设置"></a>

<details>
<summary><strong>全局设置 · 音量上限、充电保护与仅用电池供电</strong></summary>

**已在 NW-ZX505 国行 4.04.00 上实测**，包括目标电量区间内的充电保护、电量低于区间后的自动补电，以及仅用播放器电池供电。三种模式共用这些设置。

### 音量上限

在 **ZX DAC** 中点按 **音量上限** 一行，输入 1–120 的整数，核对对应的分贝值后点 **确定**。若新上限尚未生效，应用会同时显示当前生效的上限。

默认上限是 Sony 音量刻度 0–120 中的 **100**（−10 dB）。每格 0.5 dB，120 为满刻度。[Sony 音频驱动](kernel/zx500-global-volume.patch) 对 USB DAC、蓝牙 DAC 和普通模式的有线耳机输出统一限幅。调低上限会立即限制当前音量，调高上限不会自动增大音量。USB 主机的滑块范围在连接时确定，调高后若要使用新增范围，请重新进入 USB DAC。

### 充电保护

在 **全局设置 → 充电保护** 选择上限并确认。默认 **100%** 沿用系统策略。其余档位为 50%、60%、70%、80% 和 90%，默认恢复点比上限低 5 个百分点。开启 **自定义恢复电量** 可选 40% 到上限减 1 个百分点。主界面显示上限，点开可查看恢复点。

以 **80% 停充、75% 恢复** 为例，接通 USB 电源后，电量在两条阈值之间时会保持之前的充电状态。

| 电量 | 充电保护的行为 |
|---|---|
| 80% 及以上 | 暂停充电，保留 USB 供电，不强制放电 |
| 75% 到 80% 之间 | 保持原状态。刚从 80% 降到 78% 时仍暂停，从 75% 补到 78% 时继续充电 |
| 75% 及以下 | 恢复充电，直到达到上限 |

设置立即生效，切换模式后保留。

### 仅用电池供电

连接 USB 电源后，三个模式都可在 **全局设置** 中打开 **仅用电池供电**。使用 USB DAC 时，播放器用自己的电池运行，USB 音频保持连接。关闭开关即可恢复 USB 供电，之前的充电上限仍然生效。

点按 **仅用电池供电** 左侧的图标、文字或百分比可设置恢复电量，点右侧开关直接切换。默认 **10%**，可选 5%–99%，每次调整 1 个百分点。电量达到或低于设定值时，内核自动切回 USB 供电，不需要保持 App 打开。此时是否充电仍由充电保护和系统决定。修改恢复电量不会自动打开开关。

开关仅对本次连接生效。切换模式保留开关状态，拔线或重启会关闭开关，保留设置的百分比。电量计读取失败、温度保护触发或充电器故障时，驱动也会交回系统控制。这时仍连接的手机可能重新供电。手机的 USB 主机和连接检测仍会耗电，系统状态栏也可能继续显示插电。

</details>

<details>
<summary><strong>实测记录 · 充电与电池供电的工作方式</strong></summary>

全局设置由 [ZX DAC](ZX-DAC.apk)、[控制脚本](usb-dac.sh)、[开机服务](usb-dac-service.sh) 和内核共同管理。无论是否开启 USB DAC 自启，开机服务都会恢复音量上限、充电保护和恢复 USB 供电的电量。

### 充电保护

上限和恢复点保存在 `/data/adb/usbdac.charge`。

启用时，充电驱动在系统运行且有输入电源时每隔约 15 秒或收到事件时检查电量。到达上限后设置 BQ25898 的 `ICHG=0`，保留 USB 输入和原有温控策略。已经高于上限时不会强制放电。USB 供电不足时电池仍可能补充供电。电量读取失败时恢复系统策略。

在 NW-ZX505（4.04.00 国行）电量 100% 时实测，播放 384 kHz 静音流期间关闭再开启保护，`ICHG` 从 0 恢复到 960 mA 再回到 0。USB 输入上限保持 1.5 A，采集和播放流均未重启。

`appstatus` 的 `CHARGE` 和 `CHARGEACTIVE` 分别为保存和生效的“上限:恢复点”。`0:0` 表示关闭。点击刷新查看电量及状态。`ICHG` 是设定的充电电流（µA），不能用来测量实际电池电流。

### 电池供电

USB 供电恢复点保存在 `/data/adb/usbdac.battery_resume`。

[供电补丁](kernel/zx500-battery-only.patch) 通过 BQ25898 的 `EN_HIZ` 断开 USB 主供电路径，保留协商的输入电流上限。Sony 的 `diag_vbus_sink_current` 是限时诊断接口，驱动在 180 秒后退出诊断。仅用电池供电不写该接口，无需 App 常驻或定时续期。`appstatus` 中 `BATTERYONLY=1` 表示驱动已开启电池模式并读回高阻位，`0` 表示未启用。

在 NW-ZX505（4.04.00 国行）上用 Mac 持续发送 384 kHz 静音流。开启后约 200 秒，REG00 仍为 `0xdc`，关闭后恢复 `0x5c`。诊断值一直为 `-1`，采集和播放的启动时间均未变化。

上述实测确认了功能行为。寄存器值和状态读数不能量化 USB 线上的剩余电流或长时间播放时的实际电池电流。

</details>

<a id="播放实测"></a>

<details>
<summary><strong>播放实测 · 384 kHz 性能与时钟漂移补偿</strong></summary>

电脑和 DAC 各自计时。以 384 kHz 为例，两端时钟相差 21 ppm，每秒就会相差约 8 帧。时间一长，播放端可能耗尽缓冲，采集端也可能积压过多音频。

新版桥接程序**同时监测采集和播放缓冲区**，根据两端剩余的音频量连续调整补偿速率。平时每次传送 512 帧，原始样本值保持不变。需要校正时，程序在 8–12 ms 内平滑地多读或少读一帧。

我们在同一台 NW-ZX505 上用 **384 kHz、24 位双声道** 对比了两版程序。两版都使用新的双端漂移控制器。优化前采用标量 FIR 插值和普通线程调度，优化后预计算滤波系数，使用 ARM64 NEON 并提高音频线程优先级。

| 指标 | 优化前 | 优化后 |
|---|---:|---:|
| 离线基准中每个 FIR 补偿块的平均 CPU 用时 | 750 µs | 325 µs |
| 播放期间单次 FIR 插值最长耗时 | 8.211 ms | 0.858 ms |
| 起播后相邻两次写入的最大间隔 | 12.9 ms | 8.1 ms |
| 另测 60 秒内 PCM 线程等待 CPU 的累计时间 | 414 ms | 30 ms |
| 播放欠载次数（XRUN） | 0 | 0 |

两次播放各持续 4 分钟，均使用自动补偿。优化版共执行 **1807 次补偿**，每次都在 8 ms 以内完成。写入间隔的对比排除了包含启动预缓冲的首个 10 秒窗口。测试期间系统负载和 CPU 频率会变化。这组数据仅反映该设备当时的运行表现，无法据此判断长期稳定性或听感差异。

另有[自动化回归测试](tests/README.md)覆盖全部八档采样率，累计 **60 小时仿真**，其中包括 48 kHz 下 +79 和 −79 ppm 各 4 小时的测试。

### 漂移补偿如何工作

`UAC2 自适应 OUT → ALSA 采集（card2）→ uac2bridge → Sony 播放（card1）`

- 首次起播前，程序最多额外等待约 16–17.4 ms，给采集端留出余量。自动补偿在 5 秒后开始。
- 每 150 ms 读取一次采集端可读帧数，减去播放端空闲帧数。对结果滤波后，比例积分（PI）控制器在 ±80 ppm 内调整补偿速率，未满一帧的补偿量留到后续使用。采集缓冲区达到 7/8 时会重新建立音频流。时钟偏差持续超出补偿范围时，仍可能断音。
- 补偿使用 Blackman 窗 sinc 插值。44.1/48 kHz 使用 64 个抽头，其余档位使用 16 个。左右声道均使用双精度运算，输出限制在该声道输入块的最小值和最大值之间。
- 程序尝试锁定约 1.2 MiB 音频工作内存。仅 PCM 线程在传输期间请求最低优先级的 `SCHED_RR`，若不可用则尝试将该线程的 nice 值调到 −10。

</details>

<a id="诊断"></a>

<details>
<summary><strong>诊断 · 状态读数、播放器命令与音频日志</strong></summary>

界面每秒左右刷新。蓝牙按最近约两秒收到的编码音频字节计速，排除 RTP 头，保留 AAC 的 LATM 封装。USB 按实际采集帧数和硬件时间戳计算，每帧 2 × 24 位。电脑持续输出数字静音时仍有数据，USB 音频接口不提供电脑名称。

### 播放器端命令

在播放器的 shell 中执行以下命令。也可先在电脑上运行 `adb shell`。

```sh
su -c 'sh /data/local/tmp/usb-dac.sh status'
su -c 'sh /data/local/tmp/usb-dac.sh appstatus'
su -c 'sh /data/local/tmp/usb-dac.sh select usb'
su -c 'sh /data/local/tmp/usb-dac.sh select bt'
su -c 'sh /data/local/tmp/usb-dac.sh select normal'
su -c 'sh /data/local/tmp/usb-dac.sh dac'         # 进入 DAC 模式，并设为开机自启
su -c 'sh /data/local/tmp/usb-dac.sh mtp'         # 下次开机起恢复普通 USB
su -c 'sh /data/local/tmp/usb-dac.sh off'         # 立即停止
su -c 'sh /data/local/tmp/usb-dac.sh maxvol 100'  # 音量上限，1–120
su -c 'sh /data/local/tmp/usb-dac.sh battery resume 10'  # 电量降至 10% 恢复 USB 供电
su -c 'sh /data/local/tmp/usb-dac.sh battery on'  # 本次连接仅用电池供电
su -c 'sh /data/local/tmp/usb-dac.sh battery off' # 恢复 USB 供电
su -c 'sh /data/local/tmp/usb-dac.sh chargelimit 70 65'  # 70% 停，65% 恢复
su -c 'sh /data/local/tmp/usb-dac.sh chargelimit off'    # 关闭充电保护
```

查看 `appstatus` 时，请以 `HOSTRATE` 为当前采集采样率。`RATE` 可能仍显示初始值 48000 Hz。`MAXVOLACTIVE` 是当前生效的音量上限。启动失败时，`LASTERROR` 会保留原因，重启后仍可查看。

### 音频诊断日志

`bridge/uac2bridge-diag` 每 10 秒向标准错误输出一次统计。手动测试时，请保持 DAC 模式开启，先停止正式版进程，再以 root 身份从独立路径运行诊断版。启动脚本会丢弃标准错误输出，因此请直接运行诊断程序，把数据保存在电脑或临时内存中。结束后停止诊断版并重新启动正式版。

观察实际漂移时请省略参数。`-1` 或 `+1` 会覆盖自动补偿，分别强制每秒约一次扩展或压缩。

| 日志字段 | 含义 |
|---|---|
| `cap`、`play_min`、`wl_filt` | 采集端可读帧数范围、播放端最低剩余帧数、滤波后的双端水位，均为采样观测值 |
| `ppm`、`integral` | 窗口末尾的补偿指令和积分项。正值表示多读输入帧。 |
| `drop`、`ins` | 本窗口内单帧压缩和扩展的次数 |
| `XRUN`、`highwater_recoveries` | 本窗口播放欠载次数、采集高水位累计恢复次数 |
| `fir_n`、`fir_over` | 补偿总次数、耗时达到或超过补偿块音频时长的次数 |
| `fir_sum_ms`、`fir_ms.max` | 插值累计耗时和单次峰值（毫秒） |
| `cpu_sum_ms`、`cpu_max_ms` | 插值期间的线程 CPU 总用时和单次峰值（毫秒） |
| `offcpu_max_ms` | 单次插值耗时与 CPU 用时之差的最大值，可粗估等待或被抢占的时长（毫秒） |

</details>

<a id="构建与测试"></a>

<details>
<summary><strong>构建与测试 · 蓝牙依赖、APK 签名与源码索引</strong></summary>

`docker/zxbuild all` 从仓库根目录启动，编译内核、两份 USB 桥接程序、蓝牙接收器和 Android 应用。它会运行[回归测试](tests/README.md)，不会连接或刷写播放器。内核和音频代码在 Linux ARM64 容器中编译，Java、APK 打包和测试音频生成在宿主机执行。

建议使用 Docker 23 或更新版本。旧版本需设置 `DOCKER_BUILDKIT=1`。构建环境为 Linux ARM64，Intel/AMD 电脑上的 Docker Desktop 支持模拟运行。使用独立 Docker Engine 时，可按需运行 `docker run --privileged --rm tonistiigi/binfmt --install arm64` 安装 ARM64 模拟支持。

构建依赖见[首次安装](#准备工作)。如果 SDK 目录结构不同，可用 `ANDROID_PLATFORM_JAR` 指定 `android.jar`，用 `ANDROID_BUILD_TOOLS` 指定工具目录。

| 命令 | 内容 |
|---|---|
| `docker/zxbuild all` | 完整构建，包含下方 USB、蓝牙、应用和测试步骤 |
| `docker/zxbuild usb` | 仅用于单独调试内核和 USB 桥接，含 C 和 Shell 测试。首次安装请用 `all`。 |
| `docker/zxbuild images` · `docker/zxbuild fetch` | 分别准备工具链镜像和固定版本内核源码 |
| `docker/zxbuild kernel` | 依次应用 USB 音频、充电保护、电池供电、全局音量和 Type-C 补丁，生成 `kernel/out/arch/arm64/boot/Image` |
| `docker/zxbuild bridge` | 生成 `bridge/uac2bridge` 和 `bridge/uac2bridge-diag` |
| `docker/zxbuild receiver` | 在 `receiver/.build/` 生成 `zx-sink` 和 `receiver.jar`，验证双音源切换和 18 组音频样本 |
| `docker/zxbuild app` | 在本地签名并校验 `app/out/ZX-DAC.apk`，保留仓库根目录的发布版 |
| `docker/zxbuild test` · `docker/zxbuild java-test` | 分别测试设备策略、漂移补偿和 FIR，以及充电档位、USB 和蓝牙状态 |

单独构建内核、桥接、接收器或运行容器测试前需先执行 `docker/zxbuild images`，内核另需 `docker/zxbuild fetch`。已有匹配缓存时可用 `ZX_USE_CACHE=1 docker/zxbuild all` 跳过镜像构建和内核仓库更新。宿主机有 C 编译器、ASan 和 UBSan 时可直接运行 `tests/run.sh`。

若使用自己签名的应用，首次部署时运行 `APK_PATH="$PWD/app/out/ZX-DAC.apk" ./deploy.sh`。请备份 `app/local.keystore`，或设置 `APK_KEYSTORE`、`APK_KEY_ALIAS` 和 `APK_KEY_PASS`。不同签名无法直接覆盖安装。仓库的 `SHA256SUMS` 校验发布文件，本地签名的 APK 哈希会不同。

| 组件 | 固定版本 |
|---|---|
| Sony/社区内核 | [`97lily/2019_android_walkman`][walkman] commit `1b316da17a6f4c50511f46498de0a16dd53231d9`，目录 `kernel_imx/` |
| tinyalsa | commit `e43025bbf702eb7dd8edd48c1eb50530c60f1de8` |
| 构建镜像 | Ubuntu 16.04，arm64——内核用 GCC 4.9.3，bridge 用 GCC 5.4 |
| Sony boot 镜像 | 4.04.00 CHN 固件，SHA-256 `e2e398948de76977549d922f8c0891969a3277813e83c75462bbf184c24a193a` |

[Dockerfile](docker/Dockerfile) 使用 Ubuntu 16.04，因为 Sony 启动镜像只为内核预留了 28,940,800 字节，GCC 4.9 编译的内核可以装入该空间。内核源码和 tinyalsa 保存在 Docker 数据卷 `zx500-src` 中。刷机和部署在宿主机执行。

首次安装使用仓库根目录的签名版 `ZX-DAC.apk` 和本地构建的蓝牙接收器。若以后只需重建接收器，切到普通模式后运行 `docker/zxbuild receiver && ./receiver/run.sh install`。连接多台设备或使用无线 ADB 时，可用 `ADB_SERIAL=192.168.1.20:5555 ./deploy.sh` 指定播放器的地址或序列号。

打包脚本只替换原厂镜像中的内核区域，保留 Sony 原有的 ramdisk 偏移。

### 源码索引

[音频桥接](bridge/uac2bridge.c) · [漂移控制](bridge/drift.h) · [FIR 插值](bridge/resampler.h) · [内核补丁](kernel/zx500-usb-dac.patch) · [USB 控制](usb-dac.sh) · [开机服务](usb-dac-service.sh) · [Android 应用](app/) · [蓝牙接收器](receiver/) · [Type-C 角色](kernel/zx500-typec.patch)

</details>

<a id="安全与恢复"></a>

<details>
<summary><strong>安全与恢复 · 无法启动时怎么办</strong></summary>

- 如果无法确认音量或静音状态，DAC 模式会拒绝启动。启动失败时，控制脚本会尝试恢复 Android 原有的 USB 配置，并把原因写入 `/data/adb/usbdac.lasterror`。
- `flash.sh` 只写入 `boot_a`，不改动 `vbmeta` 或用户数据。若设备明确报告当前槽位不是 `a`，脚本会拒绝刷写。若设备未报告槽位，脚本会显示警告，仍会要求手动确认。
- 这款引导程序执行 `fastboot boot` 时会报告成功，但实际启动的仍是已安装的内核。如果播放器无法启动，重启时按住**音量减键和快进键**进入 fastboot，把已知可用的 Sony 原厂启动镜像刷回 `boot_a`。
- 参考设备的 SELinux 运行在 permissive 模式，enforcing 模式尚未验证。

</details>

<a id="许可证"></a>

<details>
<summary><strong>许可证与第三方依赖</strong></summary>

GPL-2.0，见 [LICENSE](LICENSE)。

`kernel/zx500-usb-dac.patch` 是 Linux 内核的派生作品，必然为 GPL-2.0。仓库其余部分
同样以该许可证发布。bridge 静态链接
[tinyalsa](https://github.com/tinyalsa/tinyalsa)（BSD-3-Clause），在构建时获取，
未内置于本仓库。Sony 的固件与原厂 boot 镜像属于专有内容，不在此分发。

蓝牙接收器在本地下载并校验第三方依赖。仓库与 Release 不含 BTstack、LDAC 解码库或链接后的蓝牙接收器二进制。请在构建前查看[接收器依赖和使用限制](receiver/README.zh-CN.md#实现和依赖)。

</details>

[walkman]: https://github.com/97lily/2019_android_walkman
