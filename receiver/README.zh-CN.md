# ZX505 蓝牙接收器

适用机型为这台运行国行 4.04.00 的 NW-ZX505，Android 9。需要已有的 KernelSU、shell root 权限，以及能访问系统蓝牙 HAL 的运行环境。程序不更改 SELinux 设置。使用前将耳机接在播放器上，调低音量并暂停当前音源。

## ZX DAC 应用

安装新版控制脚本、ZX DAC 2.7.2 和接收器后，点“蓝牙 DAC”即可在播放器上开启接收并查看状态。点“普通模式”停止接收，或点“USB DAC”回到电脑音频。应用管理系统蓝牙的开关和 USB 自启标记。下面的独立命令用于调试，执行前请先在应用里切到普通模式。

## 已部署设备

在仓库根目录运行以下命令。无线 ADB 需要先连上播放器，多台设备时请设置 `ADB_SERIAL`。

```sh
./receiver/run.sh auto
./receiver/run.sh status
./receiver/run.sh stop
```

1. **关闭播放器的系统蓝牙**，等待几秒后执行 `auto`。这是独立接收器，运行期间请保持系统蓝牙关闭。不要同时启动旧的 `bluetooth-dac.sh`。
2. 默认关闭新配对，已配对设备可直接回连 **ZX505 BT DAC**。如需添加设备，在 ZX DAC 点“配对新设备”或运行 `./receiver/run.sh pair`，两分钟内用手机搜索配对，原有连接保持。最多同时连接两台，连满后立即关闭配对。断开设备后仅允许已配对设备回连，添加新设备需再次手动开放。
3. 播放时运行 `status`。看 `PLAY` 行的当前音源编号、实际编码和采样率，确认 `PCM` 帧数增长。Android 混音器可能再做重采样，声卡采样率不能用来推断蓝牙传输质量。
4. 执行 `stop` 后可以打开系统蓝牙。重启播放器也会结束独立接收模式，没有安装开机服务。

程序在播放器上运行，启动后可断开 ADB。也可以在播放器的 root 终端执行 `sh /data/adb/zx505-bt/device.sh auto`，将参数换成 `status` 或 `stop` 可查询或停止。

| 模式参数 | 向发送端提供的编码 |
|---|---|
| `auto` | LDAC、AAC、aptX、SBC，由手机选择 |
| `ldac` | LDAC、SBC |
| `aac` | AAC-LC、SBC |
| `aptx` | 标准 aptX、SBC |
| `sbc` | SBC |

切换模式前先停止接收器。单独指定一种可选编码时仍保留 SBC，发送端可以选择回退。LDAC 支持 44.1、48、88.2、96 kHz 双声道，其他三种支持 44.1、48 kHz 双声道。没有实现 aptX HD、Adaptive、通话或多点混音。可同时保持两台 A2DP 音源连接。先暂停当前音源，再播放另一台。两台同时发送时只输出先播放的一台。当前音源暂停、断开或连续 750 毫秒没有解码出音频，另一台有声音即可接手。部分手机暂停后仍发送音频包。双声道解码样本峰值持续约三分之一秒低于 −84 dBFS，也允许另一台有声音的设备接手。若两台同时播放，乐曲中的长静音也可能触发切换。连接第三台前先断开其中一台。

每条信令连接独占一组音频端点和解码器。构建时 `isolate-seps.py` 生成本地 AVDTP 应答代码，限制每台手机仅发现及配置自己的端点。播放器中的 `BTNAME` 为当前或最近的音源，`BTOTHER` 为另一台。判断播放需同时检查 `BTLAST` 是否为近期的非零时间戳。关闭或重新配置备用连接不会清空播放队列。

独立接收器和系统蓝牙共用蓝牙地址，分别保存配对记录。切换后若手机仍缓存旧设备名称、编码或配对信息，请在手机端忽略旧设备后再配对。首次配对按无屏耳机方式确认，建议在可信环境中打开配对窗口。接收器的配对数据库位于设备的 `/data/adb/zx505-bt/bonds/`。重装接收器会保留它。不要将该目录上传或分享。

## 本机试听记录

在上述 ZX505 上使用自动模式，按接收端的协商事件、解码帧计数、耳机声卡运行状态和实际试听交叉确认。

| 发送端 | 协商结果 | 累计解码时长（取整） | 解码错误计数 |
|---|---|---:|---:|
| 一加 ACE 5 | LDAC 96 kHz 双声道 | 95 秒 | 0 |
| 一加 ACE 5 | aptX 48 kHz 双声道 | 20 秒 | 0 |
| iPhone 17 | AAC 44.1 kHz 双声道 | 20 秒 | 0 |

一加测试包含暂停、恢复和切换编码。AAC 测试修正了 44.1 kHz 输出缓冲区的帧对齐。上表来自单设备短时试听，未测长时间播放或拥挤无线环境。解码错误计数不包括无线重传或 Android 输出欠载。

### 2.7 双设备实测

一加 Ace 5 和 iPhone 17 保持同时连接。先暂停当前播放，再在另一台播放。接收日志依次记录 LDAC 96 kHz → AAC 44.1 kHz → LDAC 96 kHz → AAC 44.1 kHz，期间没有断连。耳机试听确认两个方向均能出声。界面和接收端分别观察到约 495 kbps（LDAC）及 239 kbps（AAC）。两项为瞬时读数，码率会随发送端和传输状况变化。

## 本地构建

需要仓库的 `zx500-usb-dac:build` ARM64 Docker 镜像、Python 3、带 AAC/aptX/SBC 编码器的 FFmpeg、JDK 17 或更新版本、Android SDK（默认 build-tools 37.0.0 和 platform 34）。可设置 `JAVA_HOME`、`ANDROID_PLATFORM_JAR`、`ANDROID_BUILD_TOOLS`。

```sh
docker/zxbuild images
docker/zxbuild receiver
./receiver/run.sh install
```

构建脚本校验下载的源码并在独立的 `.build/` 下生成接收程序。测试对 AAC 分片、aptX 和 SBC 媒体包、LDAC 四个采样率和三种质量档位做共 18 组回放，检查左右声道的不同测试音、幅度、时长和频谱。可在不启动蓝牙的情况下复测。安装脚本校验二进制并仅部署到 `/data/adb/zx505-bt/`，不替换系统蓝牙库。

## 实现和依赖

`Receiver.java` 通过 Android 9 的 [Bluetooth HCI HAL 1.0](https://android.googlesource.com/platform/hardware/interfaces/+/android-8.1.0_r60/bluetooth/1.0/IBluetoothHci.hal) 管理控制器，用独立线程写入 AudioTrack。编译用的 `android.os` 声明不打入 JAR。BTstack 和解码器在降权后的原生进程中运行。收到的音频采用浮点 PCM 传给 Android，音量由手机及播放器本地控制。

仅供个人本地构建和使用。接收器依赖 [BTstack](https://github.com/bluekitchen/btstack/tree/51e11ce3692abfe31b4ee3d66cffdeb1ae1626f2)（上游许可限制为个人非商业用途）、[FFmpeg](https://ffmpeg.org/) 和 [libldac-dec](https://github.com/O2C14/libldac-dec/tree/8c15f53b97c8322c18cff3fddf6d7129dbd3d349)。测试向量由 [Android LDAC 编码器镜像](https://github.com/wdv4758h/libldac/tree/8bd45f45c0384e9ee3c06e8d9fac4be0bc355558) 及本机 FFmpeg 生成。LDAC 解码库的许可未明确，未将第三方源码或合并后的二进制纳入 Git，不能假定可以按本仓库的许可证分发。
