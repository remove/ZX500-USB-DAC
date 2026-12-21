#ifndef ZX500_DRIFT_H
#define ZX500_DRIFT_H

#include <stdint.h>

#define PERIOD            512u
#define BUFFER_TARGET_US  40000u
#define CORR_SPAN_US      8000u
#define CONTROL_TICK_MS   150.0
#define EMERG_POLL_MS     50.0
#define WL_GRACE_MS       5000.0
#define MAX_CORR_PPM      80.0

static inline unsigned production_pcount(unsigned rate){
    uint64_t denom = (uint64_t)PERIOD * 1000000u;
    uint64_t numer = (uint64_t)rate * BUFFER_TARGET_US;
    unsigned need = (unsigned)((numer + denom - 1) / denom);
    unsigned pcount = 4;
    while(pcount < need && pcount < 32) pcount <<= 1;
    return pcount;
}

static inline unsigned correction_span_frames(unsigned rate){
    uint64_t wanted = (uint64_t)rate * CORR_SPAN_US;
    unsigned frames = (unsigned)((wanted + 999999u) / 1000000u);
    unsigned periods = (frames + PERIOD - 1) / PERIOD;
    if(periods < 1) periods = 1;
    if(periods > 8) periods = 8; /* 384k needs six; bound allocations defensively */
    return periods * PERIOD;
}

struct drift {
    unsigned rate, buffer, target, emergency, span;
    double filter, integral_ppm, ppm, credit;
    double control_ms, emergency_ms, last_ms, ready_ms;
    unsigned missed;
};

static inline struct drift drift_init(unsigned rate, double now){
    unsigned buffer = PERIOD * production_pcount(rate);
    struct drift d = {
        .rate = rate, .buffer = buffer, .target = buffer * 3 / 8,
        .emergency = buffer * 7 / 8, .span = correction_span_frames(rate),
        .filter = buffer * 3 / 8, .control_ms = now, .emergency_ms = now,
        .last_ms = now, .ready_ms = now + WL_GRACE_MS
    };
    return d;
}

/* Before the write that starts the DAC, let capture build its reserve.
 * Do not sleep if the snapshot failed or the reserve is already present. */
static inline unsigned drift_prime_us(const struct drift *d, int capture){
    if(capture < 0 || capture >= (int)d->target) return 0;
    return (unsigned)((d->target - (unsigned)capture)*1000000ULL/d->rate);
}

static inline int drift_control_due(const struct drift *d, double now){
    return now - d->control_ms >= CONTROL_TICK_MS;
}

static inline int drift_sample_due(const struct drift *d, double now){
    return drift_control_due(d, now) || now - d->emergency_ms >= EMERG_POLL_MS;
}

static inline double limit_ppm(double ppm){
    if(ppm > MAX_CORR_PPM) return MAX_CORR_PPM;
    if(ppm < -MAX_CORR_PPM) return -MAX_CORR_PPM;
    return ppm;
}

/* Called immediately after a write, before the next read. ALSA returns
 * readable frames for capture, FREE frames for playback. Their signed
 * difference is total queued audio minus one full playback buffer. Moving
 * frames between the rings cannot hide a draining DAC from this controller.
 * A negative argument denotes a missing sample. */
enum drift_status { DRIFT_OK, DRIFT_HIGH, DRIFT_LOST };
static inline enum drift_status drift_sample(struct drift *d, double now,
                                              int capture, int play_free){
    if(now - d->emergency_ms >= EMERG_POLL_MS) d->emergency_ms = now;
    if(capture >= (int)d->emergency) return DRIFT_HIGH;
    if(!drift_control_due(d, now)) return DRIFT_OK;

    double dt = (now - d->control_ms) * 0.001;
    d->control_ms = now;
    if(capture < 0 || play_free < 0 || play_free > (int)d->buffer){
        d->ppm = d->credit = 0;
        return ++d->missed >= 3 ? DRIFT_LOST : DRIFT_OK;
    }
    d->missed = 0;
    d->filter += (capture - play_free - d->filter) / 8.0;
    if(now < d->ready_ms) return DRIFT_OK;

    /* Error in microseconds: one ppm changes the backlog by one us/s.
     * PI gains for a nominal double pole at -0.024/s, much slower than
     * the ~1 s level filter. Ignore small packet/IRQ fluctuations. */
    double error = (d->filter - d->target) * 1e6 / d->rate;
    if(error > 150) error -= 150;
    else if(error < -150) error += 150;
    else error = 0;
    double proportional = 0.048 * error;
    double candidate = d->integral_ppm + 0.000576 * error * dt;
    /* Do not wind up while filling the capture reserve at startup. */
    double demand = proportional + candidate;
    if((demand <= MAX_CORR_PPM || error < 0) &&
       (demand >= -MAX_CORR_PPM || error > 0))
        d->integral_ppm = limit_ppm(candidate);
    double next = limit_ppm(proportional + d->integral_ppm);
    if(next * d->ppm <= 0){
        d->credit = 0;
        d->last_ms = now;
    }
    d->ppm = next;
    return DRIFT_OK;
}

/* Positive means consume one extra frame. Carry the fractional part across
 * normal blocks. Discard overdue whole events after a stall, never queue a
 * burst. No control tick is required to spend credit. */
static inline int drift_step(struct drift *d, double now){
    double dt = now - d->last_ms;
    d->last_ms = now;
    if(d->ppm == 0 || dt <= 0 || now < d->ready_ms) return 0;
    double magnitude = d->ppm < 0 ? -d->ppm : d->ppm;
    d->credit += magnitude * d->rate * dt * 1e-9;
    if(d->credit < 1) return 0;
    d->credit = d->credit >= 2 ? 0 : d->credit - 1;
    return d->ppm > 0 ? 1 : -1;
}

#endif
