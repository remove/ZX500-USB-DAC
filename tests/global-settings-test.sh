#!/bin/sh
# Exercise the controller with the boot service's inputs and simulated sysfs.
set -eu
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -f "$tmp"/*; rmdir "$tmp"' EXIT
eval "$(sed '/^case "${1:-status}" in/,$d' usb-dac.sh)"
MAXVOL_NODE=$tmp/limit
MAXVOL_FILE=$tmp/volume
CHARGE_FILE=$tmp/charge
CHARGE_NODE=$tmp/active
RESUME_NODE=$tmp/threshold
RESUME_FILE=$tmp/resume
BATTERY_NODE=$tmp/switch
reject(){ if set_maxvol "$@" 2>/dev/null; then exit 1; fi; }
reject 70
echo 100 > "$MAXVOL_NODE"
reject
reject 0
reject 121
reject 01
reject '5;exit'
reject 70 extra
for value in 1 9 10 99 100 119 120 70; do
  set_maxvol "$value"
  [ "$(read_maxvol)" = "$value" ]
  [ "$(cat "$MAXVOL_NODE")" = "$value" ]
done
( mv(){ return 1; }; reject 80 )
[ "$(cat "$MAXVOL_NODE")" = 70 ]
[ "$(read_maxvol)" = 70 ]
echo 80:79 > "$CHARGE_FILE"
echo 10 > "$RESUME_FILE"
for switch in 0 1; do
  echo "$switch" > "$BATTERY_NODE"
  echo 100 > "$MAXVOL_NODE"
  echo 0:0 > "$CHARGE_NODE"
  echo 5 > "$RESUME_NODE"
  restore_globals
  [ "$(cat "$MAXVOL_NODE")" = 70 ]
  [ "$(cat "$CHARGE_NODE")" = 80:79 ]
  [ "$(cat "$RESUME_NODE")" = 10 ]
  [ "$(cat "$BATTERY_NODE")" = "$switch" ]
done
echo "Global hardware settings and boot restore PASS"

# Compile the real sysfs setter with the codec suspended and active.
{
  cat <<'C'
#include <assert.h>
#include <errno.h>
#include <stdio.h>
#define MASTER_VOLUME_MAX 120
#define READ_ONCE(v) (v)
struct kernel_param;
static int initialized, core_active, locked, updates;
static int *global_mutex = &locked;
static struct { int master_volume; } back_up, present;
static void mutex_lock(int *m) { assert(!*m); *m = 1; }
static void mutex_unlock(int *m) { assert(*m); *m = 0; }
static int kstrtoint(const char *s, int base, int *n)
{
    assert(base == 10);
    return sscanf(s, "%d", n) != 1;
}
static void zx_apply_volume_locked(int n)
{
    assert(locked && core_active);
    present.master_volume = n;
    updates++;
}
C
  sed -n '/^+static int zx_volume_limit =/p; /^+static int zx_limit_set(/,/^+}/p' \
    kernel/zx500-global-volume.patch | sed 's/^+//'
  cat <<'C'
int main(void)
{
    assert(zx_limit_set("60", NULL) == -ENODEV);
    initialized = core_active = 1;
    assert(zx_limit_set("0", NULL) == -EINVAL);
    assert(zx_limit_set("121", NULL) == -EINVAL);
    assert(zx_limit_set("x", NULL) == -EINVAL);
    present.master_volume = 77;
    assert(!zx_limit_set("70", NULL));
    assert(present.master_volume == 70 && updates == 1);
    assert(!zx_limit_set("80", NULL));
    assert(present.master_volume == 70 && updates == 1);
    core_active = 0;
    back_up.master_volume = 70;
    assert(!zx_limit_set("50", NULL));
    assert(!zx_limit_set("120", NULL));
    assert(back_up.master_volume == 50 && updates == 1);
    assert(!locked && zx_volume_limit == 120);
}
C
} > "$tmp/limit.c"
"${CC:-cc}" -Wall -Werror "$tmp/limit.c" -o "$tmp/check"
"$tmp/check"
echo "Live and suspended Sony volume ceiling PASS"
