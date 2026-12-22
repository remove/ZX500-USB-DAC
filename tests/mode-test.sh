#!/bin/sh
# Exercise the controller's transitions with fake workers and a private flag.
set -eu
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -f "$tmp"/device.sh "$tmp"/receiver.jar "$tmp"/zx-sink "$tmp"/flag "$tmp"/bt "$tmp"/snapshot "$tmp"/paired; rmdir "$tmp"' EXIT
BT_DIR=$tmp
FLAG=$tmp/flag
touch "$FLAG"
eval "$(sed -n '/^select_mode(){/,/^}/p' usb-dac.sh | sed 's|/dev/.zx-bt-status|"$tmp/snapshot"|g')"
usb=1
fail_start=0
restores=0
dac_running(){ test "$usb" = 1; }
bt_running(){ test -f "$tmp/bt"; }
on(){ ! bt_running || exit 8; usb=1; }
off(){ usb=0; }
restore_radio(){ restores=$((restores+1)); }
begin_bt(){
    ! dac_running || exit 9
    [ "$fail_start" = 0 ] || return 1
    touch "$tmp/bt"
}
reject(){ if select_mode "$1" 2>/dev/null; then exit 10; fi; }
reject bt
dac_running && test -f "$FLAG" || exit 11
cat > "$tmp/device.sh" <<'MOCK'
case "$1" in
    stop) rm -f "${0%/*}/bt" ;;
    pair) touch "${0%/*}/paired" ;;
    *) exit 1 ;;
esac
MOCK
touch "$tmp/receiver.jar" "$tmp/zx-sink"
fail_start=1
reject bt
dac_running && test -f "$FLAG" && test "$restores" = 1 || exit 12
fail_start=0
select_mode bt
bt_running && test ! -e "$FLAG" && test "$usb" = 0 || exit 13
select_mode pair
bt_running && test ! -e "$FLAG" || exit 14
echo BTMULTI=1 > "$tmp/snapshot"
fail_start=1
select_mode pair
bt_running && test -e "$tmp/paired" && test "$usb" = 0 || exit 18
fail_start=0
select_mode normal
test ! -e "$tmp/bt" && test "$usb" = 0 && test "$restores" = 2 || exit 15
select_mode usb
select_mode bt
select_mode usb
dac_running && test ! -e "$tmp/bt" && test -f "$FLAG" || exit 16
select_mode normal
test ! -e "$FLAG" && test "$usb" = 0 || exit 17
echo 'DAC mode switching PASS'
