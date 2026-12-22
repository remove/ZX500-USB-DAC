#!/bin/sh
# Test the actual policy helpers and controller using temporary files only.
set -eu
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -f "$tmp/policy" "$tmp/policy.c" "$tmp/node" "$tmp/saved"; rmdir "$tmp"' EXIT

# Compile the pure functions from the patch without a Sony source checkout.
{
  echo '#include <assert.h>'
  echo '#include <stdbool.h>'
  sed -n '/^+static bool dac_should_pause(/,/^+}/p; /^+static bool dac_valid_limits(/,/^+}/p' \
    kernel/zx500-charge-limit.patch | sed 's/^+//'
  cat <<'C'
int main(void)
{
    assert(dac_valid_limits(0, 0));
    assert(dac_valid_limits(50, 40));
    assert(dac_valid_limits(95, 90));
    assert(!dac_valid_limits(0, 40));
    assert(!dac_valid_limits(49, 40));
    assert(!dac_valid_limits(70, 39));
    assert(dac_valid_limits(50, 49));
    assert(dac_valid_limits(70, 66));
    assert(dac_valid_limits(70, 69));
    assert(dac_valid_limits(95, 94));
    assert(!dac_valid_limits(70, 70));
    assert(!dac_valid_limits(70, 71));
    assert(dac_should_pause(70, 69, 70, false));
    assert(!dac_should_pause(70, 69, 69, true));
    assert(!dac_valid_limits(96, 80));
    assert(!dac_should_pause(70, 65, 69, false));
    assert(dac_should_pause(70, 65, 70, false));
    assert(dac_should_pause(70, 65, 100, false));
    assert(dac_should_pause(70, 65, 66, true));
    assert(!dac_should_pause(70, 65, 65, true));
    assert(!dac_should_pause(70, 65, -1, true));
    assert(!dac_should_pause(70, 65, 101, true));
    assert(!dac_should_pause(0, 0, 100, true));
    return 0;
}
C
} > "$tmp/policy.c"
"${CC:-cc}" -Wall -Wextra -Werror -o "$tmp/policy" "$tmp/policy.c"
"$tmp/policy"

eval "$(sed -n '/^write_attr_checked(){/,/^}/p; /^valid_charge(){/,/^# Unbind is/p' usb-dac.sh)"
CHARGE_FILE=$tmp/saved
CHARGE_NODE=$tmp/node
dac_running(){ [ "$mode" = DAC ]; }
reject(){
  if set_charge "$@" 2>/dev/null; then echo "unexpected success $*" >&2; exit 1; fi
}
mode=DAC
reject 70 65  # missing kernel attribute
[ ! -e "$CHARGE_FILE" ]
echo 0:0 > "$CHARGE_NODE"
reject
reject 70 70
reject 70 71
reject 49 42
reject 96 75
reject 70 '40;exit'
reject 70 39
reject 80 60 extra
[ "$(cat "$CHARGE_NODE")" = 0:0 ]
set_charge 70 69
[ "$(read_charge)" = 70:69 ]
[ "$(cat "$CHARGE_NODE")" = 70:69 ]
set_charge 70 65
[ "$(read_charge)" = 70:65 ]
[ "$(cat "$CHARGE_NODE")" = 70:65 ]
for mode in MTP BT DAC; do
  echo 0:0 > "$CHARGE_NODE"
  set_charge 80 70
  [ "$(read_charge)" = 80:70 ]
  [ "$(cat "$CHARGE_NODE")" = 80:70 ]
done
apply_charge "$(read_charge)"
[ "$(cat "$CHARGE_NODE")" = 80:70 ]
# Fail persistence and check that the runtime configuration is rolled back.
( mv(){ return 1; }; reject 75 60 )
[ "$(cat "$CHARGE_NODE")" = 80:70 ]
[ "$(read_charge)" = 80:70 ]
set_charge off
[ "$(cat "$CHARGE_NODE")" = 0:0 ]
echo corrupt > "$CHARGE_FILE"
[ "$(read_charge)" = 0:0 ]
echo "charge limits: kernel policy and mocked controller PASS"
