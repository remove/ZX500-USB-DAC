#!/system/bin/sh
# Run through receiver/run.sh or from a local root terminal.
set -eu
dir=/data/adb/zx505-bt
cd "$dir"
umask 077
mode=${1:-auto}
running() { pidof zx-receiver >/dev/null || pidof zx-sink >/dev/null; }
fail() { echo "$*" >&2; exit 1; }

# Serialize commands while starting/stopping. The receiver does not inherit
# this lock, so status and stop remain available after ADB disconnects.
exec 0<>control.lock
flock -n 0 || fail "正在切换接收模式，请稍后重试"
case "$mode" in
    status)
        if running; then
            echo "独立蓝牙接收器运行中"
            cat /dev/.zx-bt-status 2>/dev/null || :
            grep -E "^PLAY " receiver.log | tail -1 || :
            tail -6 receiver.log
        else
            echo "独立蓝牙接收器已停止"
        fi
        exit 0 ;;
    pair)
        running || fail "接收器未运行"
        if grep -q '^BTOTHER=.' /dev/.zx-bt-status; then fail "请先断开一台手机"; fi
        if grep -q '^BTPAIR=1$' /dev/.zx-bt-status; then exit 0; fi
        touch pair
        for i in $(seq 1 15); do
            if grep -q '^BTPAIR=1$' /dev/.zx-bt-status; then exit 0; fi
            sleep 0.2
        done
        fail "配对窗口未打开，请检查是否已连接两台手机" ;;
    stop)
        if running; then
            touch stop
            for i in $(seq 1 30); do running || break; sleep 0.3; done
            if running; then fail "未能确认接收器退出，请检查 receiver.log"; fi
        fi
        echo "独立蓝牙接收器已停止"
        exit 0 ;;
    auto|ldac|aac|aptx|sbc) ;;
    *) fail "未知模式" ;;
esac
[ "$(id -u)" = 0 ] || fail "需要 KernelSU 授予 shell root"
[ "$(getprop ro.product.device)" = icx1295 ] &&
[ "$(getprop ro.product.model)" = NW-ZX500Series ] &&
[ "$(getprop ro.build.display.id)" = 4.04.00 ] || fail "仅验证了 ZX500 4.04.00"
if running; then fail "请先 stop 再切换模式"; fi
if pidof uac2bridge >/dev/null; then
    fail "请在 ZX DAC 应用中切换至蓝牙 DAC，先释放 USB 音频"
fi
[ "$(settings get global bluetooth_on)" = 0 ] &&
[ -z "$(pidof com.android.bluetooth)" ] &&
[ "$(cat /sys/class/rfkill/rfkill0/name)" = mxc-bt ] &&
[ "$(cat /sys/class/rfkill/rfkill0/state)" = 0 ] || fail "请先关闭系统蓝牙并等待几秒"
if grep -q "^state: RUNNING" /proc/asound/card1/pcm0p/sub0/status; then
    fail "耳机输出正被占用，请先暂停 USB DAC 或本地高解析度播放"
fi
[ ! -e stop ] || unlink stop
[ ! -e pair ] || unlink pair
nohup env CLASSPATH="$dir/receiver.jar" app_process /system/bin --nice-name=zx-receiver \
    zx.Receiver "$dir" "$mode" </dev/null >receiver.log 2>&1 &
worker=$!
for i in $(seq 1 80); do
    kill -0 "$worker" 2>/dev/null || break
    if grep -q "^READY " receiver.log; then
        echo "ZX505 BT DAC 已启动，仅限已配对设备，最多同时连接两台。请保持系统蓝牙关闭。"
        exit 0
    fi
    sleep 0.3
done
touch stop
tail -15 receiver.log >&2
fail "接收器未就绪"
