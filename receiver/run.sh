#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
dir=/data/adb/zx505-bt
adb_cmd=(adb)
if [[ -n ${ADB_SERIAL:-} ]]; then adb_cmd+=(-s "$ADB_SERIAL"); fi
root() { "${adb_cmd[@]}" shell "su -c '$1'"; }
case "${1:-auto}" in
  install)
    build=${ZX_BT_BUILD:-$PWD/.build}
    (cd "$build" && shasum -a 256 -c receiver.sha256)
    root 'test "$(getprop ro.product.device)" = icx1295 && test "$(getprop ro.build.display.id)" = 4.04.00 && test "$(id -u)" = 0 && ! pidof zx-receiver && ! pidof zx-sink' ||
        { echo "请检查固件和 root 权限，并先停止接收器" >&2; exit 1; }
    temp=$("${adb_cmd[@]}" shell 'mktemp -d /data/local/tmp/zxbt.XXXXXXXX' | tr -d '\r')
    [[ $temp =~ ^/data/local/tmp/zxbt\.[A-Za-z0-9]+$ ]] || exit 1
    "${adb_cmd[@]}" push "$build/zx-sink" "$build/receiver.jar" device.sh "$temp/"
    root "set -e; umask 077; mkdir -p $dir/bonds; chown 9999:9999 $dir/bonds; cd $dir"
    for file in zx-sink receiver.jar device.sh; do
        src="$build/$file"
        [[ $file != device.sh ]] || src=device.sh
        hash=$(shasum -a 256 "$src" | cut -d " " -f1)
        root "set -e; umask 077; cd $dir; cp $temp/$file $file.new
          echo \"$hash  $file.new\" | sha256sum -c -
          chmod 700 $file.new; mv -f $file.new $file; unlink $temp/$file"
    done
    "${adb_cmd[@]}" shell "rmdir $temp"
    echo "安装完成，未启用自启动" ;;
  auto|ldac|aac|aptx|sbc|pair|status|stop)
    root "sh $dir/device.sh ${1:-auto}" ;;
  *) echo "Usage: $0 [install|auto|ldac|aac|aptx|sbc|pair|status|stop]" >&2; exit 2 ;;
esac
