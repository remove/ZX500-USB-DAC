#include <assert.h>
#include <math.h>
#include <stdio.h>
#include "../bridge/drift.h"

static void policy(unsigned rate){
    struct drift d = drift_init(rate, 0);
    assert(!drift_prime_us(&d, -1) && !drift_prime_us(&d, d.target));
    assert(drift_prime_us(&d, 0) >= 16000 && drift_prime_us(&d, 0) < 17500);
    assert(d.span % PERIOD == 0 && d.span >= PERIOD && d.span <= 8*PERIOD);
    assert(d.buffer == production_pcount(rate)*PERIOD);
    assert(drift_sample(&d, 50, d.emergency, -1) == DRIFT_HIGH);
    assert(drift_sample(&d, 150, 0, 0) == DRIFT_OK);
    assert(!drift_step(&d, 300) && d.ppm == 0);
    /* Same capture reading, opposite commands when the DAC is draining. */
    for(int sign=-1; sign<=1; sign+=2){
        d = drift_init(rate, 0);
        for(int i=1; i<=100; ++i)
            assert(drift_sample(&d, i*150, d.buffer/2,
                                sign < 0 ? d.buffer/2 : 0) == DRIFT_OK);
        assert(d.ppm == sign*MAX_CORR_PPM);
        assert(d.integral_ppm == 0);
        /* Fractional events must survive period rounding in both directions. */
        d.last_ms = 15000;
        d.credit = 0;
        int total = 0;
        int n = 100000;
        for(int i=1; i<=n; ++i)
            total += drift_step(&d, 15000 + i*PERIOD*1000.0/rate);
        assert(fabs(total - sign*MAX_CORR_PPM*n*PERIOD*1e-6) < 1);
        assert(drift_step(&d, d.last_ms+2000) == sign);
        assert(!drift_step(&d, d.last_ms+1));
    }
    d.credit = 0.99;
    d.filter = 0;
    assert(drift_sample(&d, d.last_ms+150, 0, 0) == DRIFT_OK);
    assert(d.ppm < 0 && !d.credit);
    assert(drift_sample(&d, d.control_ms+150, 0, -1) == DRIFT_OK);
    assert(!d.ppm && !d.credit);
    assert(drift_sample(&d, d.control_ms+150, -1, 0) == DRIFT_OK);
    assert(drift_sample(&d, d.control_ms+150, 0, d.buffer+1) == DRIFT_LOST);
    d = drift_init(rate, 100000);
    assert(!d.ppm && !d.credit && !d.integral_ppm && !d.missed);
}

static double jitter_ms(uint32_t *seed){
    *seed = *seed*1664525u+1013904223u;
    return *seed / 4294967296.0;
}

/* Time is in DAC milliseconds. USB packets arrive every host microframe.
 * A blocked read wakes on the next capture period interrupt. A full-ring
 * playback start and blocking writes model the bridge's ALSA thresholds.
 * No audio is rendered in this test. The independent renderer test covers it. */
static void simulate(unsigned rate, int ppm, double seconds, int jitter, int prime, int quantized){
    struct drift d = drift_init(rate, 0);
    uint32_t seed = 42;
    int64_t in = 0, out = 0;
    unsigned corrections = 0;
    double now = 0, start = -1, min_play = d.buffer, max_cap = 0;
    double frames_per_packet = rate/8000.0, interval = 0.125/(1+ppm*1e-6);
    double tail_start = 0;
    int64_t tail_delta = 0;
    while(now < seconds*1000){
        int64_t hw = floor(floor(now/interval + 1e-7)*frames_per_packet + 1e-7);
        int capture = (int)(hw-in);
        double queued = start < 0 ? out : out-(now-start)*rate/1000;
        assert(capture >= 0 && capture < (int)d.buffer);
        if(capture > max_cap) max_cap = capture;
        if(drift_sample_due(&d, now)){
            int play_free = (int)round(d.buffer-queued);
            if(quantized) play_free -= play_free % (int)PERIOD;
            assert(drift_sample(&d, now, capture, play_free) == DRIFT_OK);
            assert(fabs(d.ppm) <= MAX_CORR_PPM);
        }
        int delta = drift_step(&d, now);
        if(delta) ++corrections;
        unsigned block = delta ? d.span : PERIOD;
        in += (int)block+delta;
        if(hw < in){
            int64_t irq = ((in+PERIOD-1)/PERIOD)*PERIOD;
            now = ceil(irq/frames_per_packet - 1e-7)*interval;
            if(jitter) now += jitter_ms(&seed);
        }
        if(start >= 0){
            double left = out-(now-start)*rate/1000;
            if(left < min_play) min_play = left;
            assert(left > 0);
            double space = start+(out+block-d.buffer)*1000.0/rate;
            if(now < space) now = space + (jitter ? jitter_ms(&seed) : 0);
        }
        out += block;
        if(start < 0 && out == d.buffer){
            if(prime){
                hw = floor(floor(now/interval + 1e-7)*frames_per_packet + 1e-7);
                now += drift_prime_us(&d, (int)(hw-in))/1000.0;
                if(jitter) now += jitter_ms(&seed);
            }
            start = now;
        }
        if(!tail_start && now > (seconds-600)*1000){
            tail_start = now;
            tail_delta = in-out;
        }
    }
    double measured = (in-out-tail_delta)*1e9/((now-tail_start)*rate);
    printf("%6u Hz %+3d ppm %5.0fs jitter=%d prime=%d quant=%d min_play=%5.0f max_cap=%5.0f last600s=%+.3f ppm\n",
           rate, ppm, seconds, jitter, prime, quantized, min_play, max_cap, measured);
    if(!jitter && prime && !ppm) assert(!corrections);
    assert(min_play > d.buffer/4);
    assert(fabs(measured-ppm) < 1.2);
}

int main(void){
    unsigned rates[] = {44100,48000,88200,96000,176400,192000,352800,384000};
    int offsets[] = {-60,-30,0,30,60};
    for(unsigned i=0; i<sizeof(rates)/sizeof(*rates); ++i){
        policy(rates[i]);
        for(unsigned j=0; j<sizeof(offsets)/sizeof(*offsets); ++j)
            simulate(rates[i], offsets[j], 3600, 1, 1, 0);
        simulate(rates[i], 0, 3600, 0, 1, 0);
    }
    /* Also exercise an absent startup reserve, e.g. after an XRUN. */
    simulate(48000, -30, 3600, 0, 0, 0);
    simulate(48000, -60, 3600, 1, 1, 1);
    simulate(44100, 60, 3600, 1, 1, 1);
    simulate(48000, -60, 3600, 0, 0, 0);
    simulate(48000, 79, 14400, 0, 1, 0);
    simulate(48000, -79, 14400, 0, 1, 0);
    puts("drift: limits, timing, recovery and closed loop PASS");
}
