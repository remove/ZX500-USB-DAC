#ifndef ZX500_RESAMPLER_H
#define ZX500_RESAMPLER_H

#include <math.h>
#include <stdint.h>
#include <string.h>
#include "drift.h"
#if defined(__aarch64__) && defined(__ARM_NEON)
#include <arm_neon.h>
#endif

/* Stereo only. Build both Blackman-windowed sinc tables once, before PCM
 * startup. The wider transition band above 48 kHz needs fewer taps. */
#define FIR_PHASES 128
#define FIR_MAX_TAPS 64
#define FIR_SHORT_TAPS 16

struct kernels {
    double full[FIR_PHASES+1][FIR_MAX_TAPS];
    double short_band[FIR_PHASES+1][FIR_SHORT_TAPS];
};

static void fir_init(int taps, double table[][taps]){
    const double pi = 3.14159265358979323846;
    for(int p=0; p<=FIR_PHASES; ++p){
        double sum = 0;
        for(int i=0; i<taps; ++i){
            double x = i - (taps/2-1) - (double)p/FIR_PHASES;
            double w = 2*pi*x/taps;
            double window = 0.42 + 0.5*cos(w) + 0.08*cos(2*w);
            table[p][i] = window * (x == 0 ? 1 : sin(pi*x)/(pi*x));
            sum += table[p][i];
        }
        for(int i=0; i<taps; ++i) table[p][i] /= sum;
    }
}

static void kernels_init(struct kernels *k){
    fir_init(FIR_MAX_TAPS, k->full);
    fir_init(FIR_SHORT_TAPS, k->short_band);
}

/* Band-limited reconstruction can introduce intersample peaks. Limit them
 * to the input block's per-channel extrema, preserving 24-bit headroom. */
static inline int32_t bounded_sample(double x, int32_t lo, int32_t hi){
    if(x <= lo) return lo;
    if(x >= hi) return hi;
    return (int32_t)(x < 0 ? x-0.5 : x+0.5);
}

/* Cache both directions before opening PCM. The nominal period count
 * bounds the short bank. The 64-tap bank is only used for a single period.
 * One PCM thread owns the plan and its padded stereo workspace. */
#define FIR_MAX_FRAMES (8u * PERIOD)
struct fir_plan {
    unsigned frames, taps;
    double weights[2][FIR_MAX_FRAMES * FIR_SHORT_TAPS];
    double samples[2 * (FIR_MAX_FRAMES + 1 + FIR_MAX_TAPS)];
};

static int fir_prepare(struct fir_plan *plan, const struct kernels *kernels,
                       unsigned rate){
    unsigned frames = correction_span_frames(rate);
    unsigned taps = rate <= 48000 ? FIR_MAX_TAPS : FIR_SHORT_TAPS;
    if(frames > FIR_MAX_FRAMES || frames*taps > FIR_MAX_FRAMES*FIR_SHORT_TAPS)
        return -1;
    plan->frames = frames;
    plan->taps = taps;
    double step = 1.0/(frames-1);
    for(int delta=-1; delta<=1; delta+=2){
        for(unsigned k=1; k<frames-1; ++k){
            double x = k*step;
            double src = k + delta*x*x*(3-2*x);
            /* For interior samples floor(src) = k for compression and
             * k-1 for expansion. No phase or bounds work in the MAC loop. */
            double phase = (src - (k - (delta < 0)))*FIR_PHASES;
            unsigned p = (unsigned)phase;
            if(p >= FIR_PHASES) return -1;
            double f = phase-p;
            const double *a = taps == FIR_MAX_TAPS ? kernels->full[p] : kernels->short_band[p];
            const double *b = taps == FIR_MAX_TAPS ? kernels->full[p+1] : kernels->short_band[p+1];
            double *w = plan->weights[delta>0] + k*taps;
            for(unsigned i=0; i<taps; ++i)
                w[i] = a[i] + f*(b[i]-a[i]);
        }
    }
    return 0;
}

/* Process stereo pairs in double precision. Four independent chains hide
 * multiply-add latency. Both supported lengths are multiples of four. */
static inline void fir_stereo(const double *x, const double *w, unsigned taps,
                              double result[2]){
#if defined(__aarch64__) && defined(__ARM_NEON)
    float64x2_t a = vdupq_n_f64(0), b = a, c = a, d = a;
    for(unsigned i=0; i<taps; i+=4){
        float64x2_t ab = vld1q_f64(w+i), cd = vld1q_f64(w+i+2);
        a = vfmaq_laneq_f64(a, vld1q_f64(x+2*i),   ab, 0);
        b = vfmaq_laneq_f64(b, vld1q_f64(x+2*i+2), ab, 1);
        c = vfmaq_laneq_f64(c, vld1q_f64(x+2*i+4), cd, 0);
        d = vfmaq_laneq_f64(d, vld1q_f64(x+2*i+6), cd, 1);
    }
    vst1q_f64(result, vaddq_f64(vaddq_f64(a,b),vaddq_f64(c,d)));
#else
    double l=0, r=0;
    for(unsigned i=0; i<taps; ++i){
        l += w[i]*x[2*i];
        r += w[i]*x[2*i+1];
    }
    result[0] = l;
    result[1] = r;
#endif
}

/* The caller supplies plan->frames + delta input pairs, delta in {-1,0,1}.
 * Convert each input once and replicate endpoints outside the block. */
static void resample_correction(struct fir_plan *plan, const int32_t *in,
                                int delta, int32_t *out){
    unsigned n = plan->frames, taps = plan->taps;
    if(!delta){
        memcpy(out, in, n*2*sizeof(*out));
        return;
    }
    unsigned count = (unsigned)((int)n + delta);
    int32_t lo[2] = {in[0], in[1]}, hi[2] = {in[0], in[1]};
    double *body = plan->samples + taps;
    for(unsigned i=0; i<count; ++i){
        for(int c=0; c<2; ++c){
            int32_t v = in[2*i+c];
            if(v < lo[c]) lo[c] = v;
            if(v > hi[c]) hi[c] = v;
            body[2*i+c] = v;
        }
    }
    for(unsigned i=0; i<taps; ++i){
        plan->samples[i] = in[i%2];
        body[2*count+i] = in[2*(count-1)+i%2];
    }
    const double *w = plan->weights[delta>0];
    const double *base = plan->samples + (delta>0 ? 2 : 0);
    for(unsigned k=1; k<n-1; ++k){
        double lr[2];
        fir_stereo(base+2*k, w+k*taps, taps, lr);
        out[2*k] = bounded_sample(lr[0], lo[0], hi[0]);
        out[2*k+1] = bounded_sample(lr[1], lo[1], hi[1]);
    }
    memcpy(out, in, 2*sizeof(*out));
    memcpy(out+2*(n-1), in+2*(count-1), 2*sizeof(*out));
}

#endif
