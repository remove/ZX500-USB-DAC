#!/bin/sh
# Compile the actual charger worker against a simulated gauge and cable.
set -eu
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -f "$tmp"/worker.c "$tmp"/worker "$tmp"/power "$tmp"/online "$tmp"/level "$tmp"/saved; rmdir "$tmp"' EXIT
{
    cat <<'C'
#include <assert.h>
#include <stdbool.h>
typedef unsigned char u8;
#define READ_ONCE(x) (x)
#define WRITE_ONCE(x,y) ((x)=(y))
enum { F_EN_HIZ_HIGH_Z=1, POWER_SUPPLY_PROP_CAPACITY, REG0B_VBUS_STAT_OTG,
       CHARGE_CONFIG_CHRG_FAULT, CHARGE_CONFIG_DIAG_VBUS };
struct charge_config { u8 en_hiz; };
struct bq25898_device {
    bool dac_battery_only, dac_battery_requested, cc_force_config;
    u8 dac_battery_resume;
    bool dead_battery, temp_trip, fault;
    int low_battery_capacity, cc_new;
    struct { int pg_current, vbus_current, boost_fault_current; } state;
    struct { bool state_dev, state_host; } typec;
};
union power_supply_propval { int intval; };
static int soc = 88;
static int max1704x_get_property_proxy(int prop, union power_supply_propval *val)
{
    assert(prop == POWER_SUPPLY_PROP_CAPACITY);
    val->intval = soc;
    return soc < 0 ? -1 : 0;
}
static bool bq25898_state_fault_current(struct bq25898_device *bq)
{
    return bq->fault;
}
C
    sed -n '/^+static u8 dac_input_hiz(/,/^+}/p; /^+static void dac_battery_work(/,/^+}/p' \
        kernel/zx500-battery-only.patch | sed 's/^+//'
    cat <<'C'
int main(void)
{
    struct charge_config normal = {0}, isolated = {1};
    struct bq25898_device ready = {
        .state.pg_current = 1, .typec.state_dev = true,
        .low_battery_capacity = 5, .dac_battery_resume = 10, .dac_battery_requested = true
    };
    struct bq25898_device bq = ready;
    assert(dac_input_hiz(&bq, &normal) == 0);
    assert(dac_input_hiz(&bq, &isolated) == 1);
    soc = 11;
    dac_battery_work(&bq);
    assert(bq.cc_force_config && dac_input_hiz(&bq, &normal) == 1);
    bq.cc_force_config = false;
    for (int i = 0; i < 1000; ++i)
        dac_battery_work(&bq);
    assert(bq.dac_battery_only && !bq.cc_force_config);
    for (int threshold = 5; threshold <= 99; ++threshold) {
        struct bq25898_device test = ready;
        test.dac_battery_resume = threshold;
        soc = threshold + 1;
        dac_battery_work(&test);
        assert(test.dac_battery_only);
        soc = threshold;
        dac_battery_work(&test);
        assert(!test.dac_battery_only && !test.dac_battery_requested);
        soc = threshold + 1;
        dac_battery_work(&test);
        assert(!test.dac_battery_only);
    }
    struct bq25898_device active = bq;
    soc = 84;
    active.dac_battery_resume = 85;
    dac_battery_work(&active);
    assert(!active.dac_battery_only && active.cc_force_config);
    for (int i = 0; i < 13; ++i) {
        struct bq25898_device test = bq;
        switch (i) {
        case 0: soc = 5; break;
        case 1: soc = -1; break;
        case 2: soc = 101; break;
        case 3: test.typec.state_dev = false; break;
        case 4: test.typec.state_host = true; break;
        case 5: test.state.vbus_current = REG0B_VBUS_STAT_OTG; break;
        case 6: test.state.pg_current = 0; break;
        case 7: test.dead_battery = true; break;
        case 8: test.temp_trip = true; break;
        case 9: test.fault = true; break;
        case 10: test.cc_new = CHARGE_CONFIG_DIAG_VBUS; break;
        case 11: test.state.boost_fault_current = 1; break;
        case 12: test.dac_battery_requested = false; break;
        }
        dac_battery_work(&test);
        assert(!test.dac_battery_requested && !test.dac_battery_only);
        assert(test.cc_force_config && dac_input_hiz(&test, &normal) == 0);
        assert(dac_input_hiz(&test, &isolated) == 1);
        soc = 88;
        ready.dac_battery_requested = test.dac_battery_requested;
        dac_battery_work(&ready);
        assert(!ready.dac_battery_only);
    }
}
C
} > "$tmp/worker.c"
"${CC:-cc}" -Wall -Wextra -Werror "$tmp/worker.c" -o "$tmp/worker"
"$tmp/worker"

eval "$(sed -n '/^write_attr_checked(){/,/^}/p; /^valid_battery_resume(){/,/^set_charge(){/p' usb-dac.sh | sed '/^set_charge(){/d')"
BATTERY_NODE=$tmp/power
CHARGER=$tmp
RESUME_NODE=$tmp/level
RESUME_FILE=$tmp/saved
dac_running(){ [ "$mode" = DAC ]; }
reject(){ if set_battery "$@"; then echo "unexpected success $*" >&2; exit 1; fi; }
mode=DAC
echo 1 > "$CHARGER/online"
reject on
reject resume 20
set_battery off
[ ! -e "$BATTERY_NODE" ]
echo 0 > "$BATTERY_NODE"
echo 27 > "$RESUME_NODE"
restore_battery_resume
[ "$(cat "$RESUME_NODE")" = 10 ]
reject resume
reject resume 4
reject resume 100
reject resume 05
reject resume '30;exit'
reject resume 11 extra
set_battery resume 5
[ "$(cat "$RESUME_NODE")" = 5 ]
set_battery resume 99
[ "$(cat "$RESUME_FILE")" = 99 ]
[ "$(cat "$BATTERY_NODE")" = 0 ]
( mv(){ return 1; }; reject resume 50 )
[ "$(cat "$RESUME_NODE")" = 99 ]
[ "$(cat "$RESUME_FILE")" = 99 ]
echo 10 > "$RESUME_NODE"
restore_battery_resume
[ "$(cat "$RESUME_NODE")" = 99 ]
echo bad > "$RESUME_FILE"
restore_battery_resume
[ "$(cat "$RESUME_NODE")" = 10 ]
reject
reject on extra
reject 1
for mode in BT MTP DAC; do
    echo 0 > "$CHARGER/online"
    reject on
    echo 1 > "$CHARGER/online"
    set_battery on
    [ "$(cat "$BATTERY_NODE")" = 1 ]
    set_battery resume 30
    [ "$(cat "$BATTERY_NODE")" = 1 ]
    echo 0 > "$CHARGER/online"
    set_battery off
    [ "$(cat "$BATTERY_NODE")" = 0 ]
    [ "$(cat "$RESUME_FILE")" = 30 ]
done
echo "Battery-only charger policy and controller PASS"
