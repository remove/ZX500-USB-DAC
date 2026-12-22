#!/system/bin/sh
# KernelSU late_start service for ZX500 USB-DAC.
# Restore hardware policy independently of USB audio autostart.
# Runtime output is discarded; no log file or periodic flash write is created.

i=0
until sh /data/local/tmp/usb-dac.sh restore >/dev/null 2>&1; do
  i=$((i+1))
  [ "$i" -lt 10 ] || break
  sleep 2
done
[ -f /data/adb/usbdac.autostart ] || exit 0

i=0
while [ "$(getprop sys.boot_completed)" != 1 ] && [ "$i" -lt 120 ]; do
  sleep 2
  i=$((i+1))
done
sleep 5

if [ -f /data/adb/usbdac.autostart ]; then
  sh /data/local/tmp/usb-dac.sh on >/dev/null 2>&1
fi
