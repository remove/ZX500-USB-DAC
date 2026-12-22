#!/bin/sh
# Compile the production transition helpers against a mock FUSB303D.
set -eu
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -f "$tmp"/*; rmdir "$tmp"' EXIT
{
    cat <<'C'
#include <assert.h>
#include <stdbool.h>
#include <errno.h>
typedef unsigned char u8;
enum {
    FUSB303D_REG_PORTROLE = 3, FUSB303D_REG_TYPE = 0x13,
    FUSB303D_TRYDRPSNKSRC_MASK = 0x37, FUSB303D_ORIENTDEB = 0x40,
    FUSB303D_AUDIOACC = 8, FUSB303D_SNK = 2,
    FUSB303D_SOURCE = 8, FUSB303D_DEBUGSRC = 0x40
};
struct fusb303d_context {
    bool dac_switching, dac_sink_only, dac_cc_paused;
    u8 dac_saved_role;
    int mutex_chip;
};
static struct fusb303d_context chip;
static u8 role, partner;
static int writes, pulses, fail_read, drop_write, fail_resume;
static bool disabled;
static int dac_set_sink(struct fusb303d_context *, bool);
static void mutex_lock(int *m) { assert(!*m); *m = 1; }
static void mutex_unlock(int *m) { assert(*m); *m = 0; }
static void msleep(int ms)
{
    assert(ms == 690 && disabled && !chip.mutex_chip);
    mutex_lock(&chip.mutex_chip);
    assert(dac_set_sink(&chip, false) == -EBUSY);
    mutex_unlock(&chip.mutex_chip);
    pulses++;
}
static int fusb303d_reg_read_unlocked(struct fusb303d_context *ctx, u8 addr, u8 *v)
{
    assert(ctx->mutex_chip && (addr == 3 || addr == 0x13));
    if (fail_read) return -EIO;
    *v = addr == 3 ? role : partner;
    return 0;
}
static int fusb303d_reg_write_unlocked(struct fusb303d_context *ctx, u8 addr, u8 v)
{
    assert(ctx->mutex_chip && addr == 3);
    if (!drop_write) role = v;
    writes++;
    return 0;
}
static int fusb303d_disabled_state_read_unlocked(struct fusb303d_context *ctx, bool *v)
{
    assert(ctx->mutex_chip);
    *v = disabled;
    return 0;
}
static int fusb303d_disabled_state_write_unlocked(struct fusb303d_context *ctx, bool v)
{
    assert(ctx->mutex_chip);
    if (!v && fail_resume) { fail_resume--; return -EIO; }
    disabled = v;
    return 0;
}
C
    sed -n '/^+static int dac_write_role(/,/^+static ssize_t dac_sink_only_show(/{ /^+static ssize_t/!p; }' kernel/zx500-typec.patch | sed 's/^+//'
    cat <<'C'
int main(void)
{
    int i;
    u8 saved[] = { 0x5c, 0x04, 0x24, 0x02, 0x01 };
    mutex_lock(&chip.mutex_chip);
    for (i = 0; i < (int)sizeof(saved); i++) {
        role = saved[i];
        partner = 0x10; /* already attached as device */
        assert(!dac_set_sink(&chip, true) && role == 2 && chip.dac_sink_only);
        writes = 0;
        partner = 0;
        assert(!dac_set_sink(&chip, true) && role == 2 && writes == 0);
        partner = 0x10;
        assert(!dac_set_sink(&chip, true) && writes == 0 && pulses == 0);
        assert(!dac_set_sink(&chip, false) && role == saved[i] && !chip.dac_sink_only);
        assert(!dac_set_sink(&chip, false) && writes == 1);
    }
    role = 0x5c;
    partner = FUSB303D_SOURCE; /* already hosting */
    assert(!dac_set_sink(&chip, true) && role == 2 && pulses == 1 && !disabled);
    drop_write = 1;
    assert(dac_set_sink(&chip, false) == -EIO && chip.dac_sink_only);
    drop_write = 0;
    assert(!dac_set_sink(&chip, false) && role == 0x5c);
    fail_read = 1;
    assert(dac_set_sink(&chip, true) == -EIO && pulses == 1);
    fail_read = 0;
    disabled = true;
    assert(dac_set_sink(&chip, true) == -EBUSY && disabled && role == 0x5c);
    disabled = false;
    drop_write = 1;
    assert(dac_set_sink(&chip, true) == -EIO && !disabled && role == 0x5c);
    drop_write = 0;
    fail_resume = 1;
    assert(dac_set_sink(&chip, true) == -EIO && !disabled && role == 0x5c);
    assert(!chip.dac_sink_only && !chip.dac_cc_paused && pulses == 3);
    return 0;
}
C
} > "$tmp/test.c"
"${CC:-cc}" -Wall -Wextra -Werror "$tmp/test.c" -o "$tmp/test"
"$tmp/test"

# Exercise the launcher's rollback and clean exit without any real USB I/O.
eval "$(sed '/^case "${1:-status}" in/,$d' usb-dac.sh)"
TYPEC_DIR=$tmp
G=$tmp
echo drp-try.snk > "$tmp/port_role"
set_dac_sink 1 # old kernel
[ "$(cat "$tmp/port_role")" = drp-try.snk ]
echo 0 > "$tmp/dac_sink_only"
if set_dac_sink 1; then exit 1; fi # mismatched hardware readback
echo sink > "$tmp/port_role"
set_dac_sink 1
bridge_pid(){ return 1; }
kill_bridges(){ :; }
clear_links(){ :; }
record_failure(){ :; }
unbind_udc(){ return 0; }
mkdir -p "$G/functions/uac2.0"
abort_start "simulated bind failure" 2>/dev/null
rmdir "$G/functions"
[ "$(cat "$tmp/dac_sink_only")" = 0 ]
set_dac_sink 1
off
[ "$(cat "$tmp/dac_sink_only")" = 0 ]

# A transient failure recovers. A persistent one must not re-enable USB
# autostart on the next boot after the user has selected Normal.
FLAG=$tmp/flag
busy=0
live=0
sleep(){ :; }
svc(){ :; }
getprop(){ echo serial; }
bt_running(){ return 1; }
bridge_pid(){ [ "$live" = 1 ]; }
dac_running(){ bridge_pid; }
kill_bridges(){ live=0; }
restore_radio(){ :; }
unbind_udc(){ [ "$busy" = 0 ]; }
set_dac_sink(){
    [ "$1" = 0 ] || exit 31
    attempts=$((attempts+1))
    [ "$attempts" -gt "$failures" ]
}
mkdir -p "$G/strings/0x409"
echo android > "$G/UDC"
for failures in 1 3; do
    attempts=0
    live=1
    touch "$FLAG"
    mkdir -p "$G/functions/uac2.0"
    busy=1
    if select_mode normal 2>/dev/null; then exit 32; fi
    [ -f "$FLAG" ] && [ "$live" = 1 ] && [ "$attempts" = 0 ] || exit 33
    busy=0
    if select_mode normal 2>/dev/null; then
        [ "$failures" = 1 ] && [ "$attempts" = 2 ] || exit 34
    else
        [ "$failures" = 3 ] && [ "$attempts" = 3 ] || exit 35
    fi
    [ ! -f "$FLAG" ] && [ "$live" = 0 ] || exit 36
done
rm -f "$G/strings/0x409/product" "$G/strings/0x409/serialnumber"
rmdir "$G/functions" "$G/strings/0x409" "$G/strings"
echo 'Type-C sink policy, CC renegotiation, retries and autostart rollback PASS'
