#include <tinyalsa/pcm.h>
#include <tinyalsa/mixer.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <stdint.h>
#include <time.h>
#include <pthread.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <sched.h>
#include <sys/mman.h>
#include <sys/resource.h>
#include <sys/ioctl.h>
#include <sound/asound.h>
#include "drift.h"
#include "resampler.h"

/* ZX500 USB-DAC production bridge.
 *
 * Follows the host-selected sample rate through the kernel's "Capture Current
 * Rate" control and corrects host/DAC clock drift one frame at a time. The
 * release kernel and this bridge are one matched product.
 *
 * Auto-rate state machine:
 *   1. read "Capture Current Rate" from card2
 *   2. open card2 capture at that rate
 *   3. block on the FIRST pcm_read()                 (host is streaming)
 *   4. re-read the rate; unless valid AND unchanged, close capture and retry
 *   5. open card1 playback at that rate
 *   6. DROP + PREPARE capture (discard the pcm_open(card1) backlog)
 *   7. fine-drift bridge loop (below)
 *   on READ_FAIL / HOST_STALL / XRUN-storm / rate change -> close both, go to 1
 *
 * Host and DAC clocks are independent. A PI controller tracks the total
 * audio queued across both rings, with a separate capture overflow guard.
 * A correction reads one extra/fewer frame over an 8-12 ms block. Ordinary
 * periods bypass the FIR entirely. See drift.h and resampler.h.
 *
 * Build -DBRIDGE_DIAG for the diagnostic binary (10 s stats to stderr); production
 * is silent and the launcher sends output to /dev/null (no flash writes).
 *
 * The release layout is fixed: card2 capture -> card1 playback, device 0,
 * stereo 24-bit. In BRIDGE_DIAG only, an optional argument -1/+1 forces
 * expand/compress about once per second using the current correction span.
 */

#ifdef BRIDGE_DIAG
#define DLOG(...)  fprintf(stderr, __VA_ARGS__)
#define DFLUSH()   fflush(stderr)
#else
#define DLOG(...)  do {} while (0)
#define DFLUSH()   do {} while (0)
#endif

#define STALL_MS 100.0

#define RATE_CTL_NAME "Capture Current Rate"
/* The eight rates offered by the release kernel. */
#define RATE_OK(r) ((r)==44100 || (r)==48000 || (r)==88200 || (r)==96000 || \
                    (r)==176400 || (r)==192000 || (r)==352800 || (r)==384000)

static double now_ms(void){
    struct timespec ts; clock_gettime(CLOCK_MONOTONIC,&ts);
    return ts.tv_sec*1000.0 + ts.tv_nsec/1e6;
}

#ifdef BRIDGE_DIAG
struct hist { unsigned long n10,n20,n23,n30,n46; double max; };
static void hadd(struct hist *h, double ms){
    if(ms>h->max) h->max=ms;
    if(ms>10) h->n10++;
    if(ms>20) h->n20++;
    if(ms>23) h->n23++;
    if(ms>30) h->n30++;
    if(ms>46) h->n46++;
}
static void hreset(struct hist *h){ memset(h,0,sizeof *h); }
#endif

/* Host and hardware control names. */
#define VOL_CTL_NAME  "Capture Host Volume"
#define MUTE_CTL_NAME "Capture Host Mute"
#define HW_VOL_NAME   "master volume"    /* card1 int 0..120 (Sony UI/table index) */
#define HW_MUTE_NAME  "playback mute"    /* card1 bool */
/* The host volume range is fixed at the bottom and configurable at the top: the
 * user picks the ceiling, usb-dac.sh writes it to configfs, and the kernel then
 * advertises it both in the Feature Unit and as this control's range maximum. The
 * bridge reads it from the control instead of keeping a second copy that could
 * disagree. Q8.8 dB throughout; one 0.5 dB step is one Sony hardware index. */
#define VOL_Q8_MIN    (-15360)  /* -60 dB = hardware index 0 */
#define VOL_Q8_STEP   128       /* 0.5 dB = one index */
#define VOL_Q8_CEIL   0         /* 0 dB = index 120, Sony full scale */
#define VOL_Q8_SAFE   (-5120)   /* -20 dB; used when the range reads implausible */
#define CONTROL_RETRY_US 200000
#define CONTROL_RESYNC_MS 2000

/* All host controls stay off the PCM thread: a mixer ioctl can take longer than
 * one 384k period. One event-driven watcher owns the card2 control handle and
 * publishes the rate atomically; the audio loop only performs a non-blocking load.
 * Volume/mute hardware writes also run here, using short-lived card1 handles. */
static int g_current_rate = 0;
static unsigned g_mixer_card = 2;
static unsigned g_play_card = 1;         /* cxd3778gf DAC (hardware vol/mute) */

static int current_rate_load(void){
    return __atomic_load_n(&g_current_rate, __ATOMIC_ACQUIRE);
}

/* Apply one already-validated host volume/mute target. The ordering is fail-safe:
 * mute before a level change, and level before unmute. On failure last_* remains
 * stale, so the 2s resync retries the same target without a busy loop. */
static void apply_host_controls(int hw, int mute, int *last_hw, int *last_mute){
    int ok = 0;
    struct mixer *m1 = mixer_open(g_play_card);
    struct mixer_ctl *hv = m1 ? mixer_get_ctl_by_name(m1, HW_VOL_NAME) : NULL;
    struct mixer_ctl *hm = m1 ? mixer_get_ctl_by_name(m1, HW_MUTE_NAME) : NULL;

    if(m1 && hv && hm){
        ok = 1;
        if(mute == 1){
            if(mixer_ctl_set_value(hm, 0, 1) == 0) *last_mute = 1; else ok = 0;
            if(ok && hw != *last_hw){
                if(mixer_ctl_set_value(hv, 0, hw) == 0) *last_hw = hw; else ok = 0;
            }
        } else {
            if(hw != *last_hw){
                if(mixer_ctl_set_value(hv, 0, hw) == 0) *last_hw = hw; else ok = 0;
            }
            if(ok && *last_mute != 0){
                if(mixer_ctl_set_value(hm, 0, 0) == 0) *last_mute = 0; else ok = 0;
            }
        }
    }
    if(m1) mixer_close(m1);
}

/* Top of the host volume range, taken from the control the kernel publishes it on.
 * A value that is out of range or off the 0.5 dB grid cannot be trusted to convert
 * to a hardware index, so fall back to the conservative -20 dB rather than to
 * whatever the read returned. */
static int host_vol_ceiling(struct mixer_ctl *host_vol){
    int vmax = mixer_ctl_get_range_max(host_vol);
    if(vmax < VOL_Q8_MIN || vmax > VOL_Q8_CEIL ||
       ((vmax - VOL_Q8_MIN) % VOL_Q8_STEP) != 0)
        return VOL_Q8_SAFE;
    return vmax;
}

/* Read all three controls after an ALSA event (or the low-frequency liveness
 * timeout). Reading them together makes event coalescing harmless. */
static void sync_host_controls(struct mixer_ctl *rate_ctl,
                               struct mixer_ctl *host_vol,
                               struct mixer_ctl *host_mute,
                               int *last_hw, int *last_mute){
    int rate = mixer_ctl_get_value(rate_ctl, 0);
    int vq8 = mixer_ctl_get_value(host_vol, 0);
    int mute = mixer_ctl_get_value(host_mute, 0);

    __atomic_store_n(&g_current_rate, RATE_OK(rate) ? rate : 0,
                     __ATOMIC_RELEASE);

    /* tinyalsa returns -1 on a failed read. Only accept the kernel's 0.5dB
     * grid; an anomalous read must never become a loud target. */
    int vq8_max = host_vol_ceiling(host_vol);
    if(vq8 >= VOL_Q8_MIN && vq8 <= vq8_max &&
       ((vq8 - VOL_Q8_MIN) % VOL_Q8_STEP) == 0 && (mute == 0 || mute == 1)){
        int hw = (vq8 - VOL_Q8_MIN) / VOL_Q8_STEP;
        int hw_max = (vq8_max - VOL_Q8_MIN) / VOL_Q8_STEP;
        if(hw > hw_max) hw = hw_max;
        if(hw != *last_hw || mute != *last_mute)
            apply_host_controls(hw, mute, last_hw, last_mute);
    }
}

/* One event-driven watcher replaces the former 10ms rate poller and 100ms
 * volume/mute poller. Kernel snd_ctl_notify() wakes it immediately on a real
 * value change. A 2s timeout is only a recovery/resync guard, not control
 * polling. The launcher stops the bridge before a gadget rebind, so this
 * process-lifetime card2 handle cannot pin a recreated gadget card. */
static void *control_event_thread(void *arg){
    int last_hw = -1, last_mute = -1;
    (void)arg;

    for(;;){
        char ctl_path[48];
        int subscribe = 1;
        struct mixer *m2 = mixer_open(g_mixer_card);
        struct mixer_ctl *rate_ctl = m2 ? mixer_get_ctl_by_name(m2, RATE_CTL_NAME) : NULL;
        struct mixer_ctl *host_vol = m2 ? mixer_get_ctl_by_name(m2, VOL_CTL_NAME) : NULL;
        struct mixer_ctl *host_mute = m2 ? mixer_get_ctl_by_name(m2, MUTE_CTL_NAME) : NULL;
        snprintf(ctl_path, sizeof(ctl_path), "/dev/snd/controlC%u", g_mixer_card);
        int event_fd = open(ctl_path, O_RDONLY | O_NONBLOCK);

        if(!m2 || !rate_ctl || !host_vol || !host_mute || event_fd < 0 ||
           ioctl(event_fd, SNDRV_CTL_IOCTL_SUBSCRIBE_EVENTS, &subscribe) != 0){
            if(event_fd >= 0) close(event_fd);
            if(m2) mixer_close(m2);
            __atomic_store_n(&g_current_rate, 0, __ATOMIC_RELEASE);
            usleep(CONTROL_RETRY_US);
            continue;
        }

        /* Subscribe before the first snapshot so a concurrent SET_CUR cannot be
         * lost between initial state acquisition and event monitoring. */
        sync_host_controls(rate_ctl, host_vol, host_mute, &last_hw, &last_mute);

        for(;;){
            struct pollfd pfd;
            int wait_rc;
            pfd.fd = event_fd;
            pfd.events = POLLIN | POLLERR | POLLHUP | POLLNVAL;
            pfd.revents = 0;
            do {
                wait_rc = poll(&pfd, 1, CONTROL_RESYNC_MS);
            } while(wait_rc < 0 && errno == EINTR);
            if(wait_rc < 0 || (pfd.revents & (POLLERR | POLLHUP | POLLNVAL)))
                break;
            if(wait_rc > 0){
                struct snd_ctl_event event;
                ssize_t n;
                /* Drain the non-blocking ALSA event fd. State is read once below,
                 * so a burst of rate+volume+mute notifications coalesces safely. */
                do {
                    n = read(event_fd, &event, sizeof(event));
                } while(n == (ssize_t)sizeof(event));
                if(n < 0 && errno != EAGAIN && errno != EWOULDBLOCK)
                    break;
            }
            /* On an event this is the immediate update path; on timeout it is
             * the bounded lost-event/card-liveness safety sync. */
            sync_host_controls(rate_ctl, host_vol, host_mute,
                               &last_hw, &last_mute);
        }

        subscribe = 0;
        ioctl(event_fd, SNDRV_CTL_IOCTL_SUBSCRIBE_EVENTS, &subscribe);
        close(event_fd);
        mixer_close(m2);
        __atomic_store_n(&g_current_rate, 0, __ATOMIC_RELEASE);
        usleep(CONTROL_RETRY_US);
    }
    return NULL;
}

/* Read the host-selected rate. Returns >0 for a valid rate, or 0 on any failure
 * so the caller backs off and retries; the bridge never guesses a fixed rate. */
static int read_current_rate(void){
    return current_rate_load();
}

static void backoff(unsigned *fails){
    unsigned n = ++(*fails);
    unsigned ms = 200u << (n > 4 ? 4 : n - 1);
    if(ms > 2000u) ms = 2000u;
    usleep(ms * 1000u);
}

static unsigned g_ch;

/* ---- sample unpack/pack (native magnitude int32; ch-interleaved) ---- */
static inline int32_t unpack1(const uint8_t *p){
    int32_t v=p[0]|(p[1]<<8)|(p[2]<<16);
    if(v&0x800000)v|=0xFF000000;
    return v;
}
/* S24_LE uses the same bytes as a sign-extended native int32_t here. */
#if __BYTE_ORDER__ != __ORDER_LITTLE_ENDIAN__
#error "ZX500 requires little endian PCM"
#endif
static inline int cap_bpf(void){ return 3 * g_ch; }
static inline int play_bpf(void){ return 4 * g_ch; }

static struct kernels kernels;
static struct {
    struct fir_plan plan;
    uint8_t capture[6*(FIR_MAX_FRAMES+1)];
    int32_t input[2*(FIR_MAX_FRAMES+1)], output[2*FIR_MAX_FRAMES];
} audio;

/* The control thread is already running at its inherited priority. Only
 * promote the PCM thread while streaming. It blocks on ALSA read/write.
 * Use the lowest round-robin priority, falling back to a nice boost. */
static void stream_priority(int enable){
    static int policy, nice_value, elevated;
    static struct sched_param saved;
    if(enable){
        policy = sched_getscheduler(0);
        if(policy != SCHED_OTHER || sched_getparam(0, &saved) != 0) return;
        struct sched_param rt = { .sched_priority = sched_get_priority_min(SCHED_RR) };
        if(sched_setscheduler(0, SCHED_RR, &rt) == 0){
            elevated = 1;
        } else {
            errno = 0;
            nice_value = getpriority(PRIO_PROCESS, 0);
            if(!errno && nice_value > -10 && !setpriority(PRIO_PROCESS, 0, -10))
                elevated = 2;
        }
        DLOG("PCM scheduling: policy=%d nice=%d\n", sched_getscheduler(0),
             getpriority(PRIO_PROCESS, 0));
    } else {
        if(elevated == 1) sched_setscheduler(0, policy, &saved);
        if(elevated == 2) setpriority(PRIO_PROCESS, 0, nice_value);
        elevated = 0;
    }
}

#ifdef BRIDGE_DIAG
static double thread_ms(void){
    struct timespec ts;
    clock_gettime(CLOCK_THREAD_CPUTIME_ID, &ts);
    return ts.tv_sec*1000.0 + ts.tv_nsec/1e6;
}
#endif

static int available_frames(struct pcm *pcm){
    /* One snapshot per device. pcm_get_htimestamp may spin until two
     * consecutive hardware pointers agree, especially at 384 kHz. */
    struct snd_pcm_status status = {0};
    if(ioctl(pcm_get_poll_fd(pcm), SNDRV_PCM_IOCTL_STATUS, &status) < 0 ||
       status.state != SNDRV_PCM_STATE_RUNNING || status.avail > INT32_MAX)
        return -1;
    return (int)status.avail;
}

static int ready_at_period(struct pcm *pcm){
    if(!pcm || !pcm_is_ready(pcm)) return 0;
    /* tinyalsa requests a minimum period size. Verify the negotiated size
     * before using PERIOD to calculate thresholds and the first DAC start. */
    const struct pcm_config *cfg = pcm_get_config(pcm);
    if(!cfg || cfg->period_size != PERIOD){
        DLOG("unexpected PCM period: %u\n", cfg ? cfg->period_size : 0);
        return 0;
    }
    return 1;
}

int main(int argc, char **argv) {
    const unsigned cc=2, cd=0, pc=1, pd=0, ch=2;
#ifdef BRIDGE_DIAG
    int force_dir=0;
    if(argc >= 2){
        int force=atoi(argv[1]);
        if(force == -1) force_dir=-1;
        else if(force == 1) force_dir=1;
        else return 2;
    }
#else
    (void)argv;
    if(argc != 1) return 2;
#endif
    g_mixer_card = cc;     /* gadget card carries rate + host volume/mute controls */
    g_play_card = pc;      /* card1 (DAC) carries the hardware volume/mute controls */

    /* All host control I/O is isolated from the real-time PCM loop. */
    {
        pthread_t ct;
        if(pthread_create(&ct, NULL, control_event_thread, NULL) != 0)
            return 3;
        pthread_detach(ct);
    }

    const enum pcm_format cap_fmt=PCM_FORMAT_S24_3LE;
    const enum pcm_format play_fmt=PCM_FORMAT_S24_LE;

    kernels_init(&kernels);
    /* Prefault the fixed buffers, then try to keep just this workspace
     * resident. A failed lock must not prevent playback. */
    memset(&audio, 0, sizeof audio);
    if(mlock(&audio, sizeof audio) != 0){
        DLOG("audio mlock unavailable: %s\n", strerror(errno));
    }
    uint8_t *cb = audio.capture;
    unsigned prepared_rate = 0;
    g_ch=ch;
    unsigned fails=0;
#ifdef BRIDGE_DIAG
    unsigned long recovery_attempts=0, rate_switches=0, highwater_recoveries=0;
#endif

    for(;;){
        /* 1. what rate does the host want right now? Never guess a fixed rate. */
        int rate = read_current_rate();
        if(rate <= 0){
            DLOG("rate read failed; backing off\n"); DFLUSH();
            backoff(&fails); continue;
        }
        /* Keep one nominal buffer duration at every rate. Round period_count up to
         * a tested power of two; this reproduces 4/8/16/32 without rate bands. */
        unsigned pcount = production_pcount((unsigned)rate);
        if(prepared_rate != (unsigned)rate){
            if(fir_prepare(&audio.plan, &kernels, (unsigned)rate) != 0)
                return 4;
            prepared_rate = (unsigned)rate;
        }

        struct pcm_config cin, cout;
        memset(&cin,0,sizeof cin); memset(&cout,0,sizeof cout);
        cin.channels=ch; cin.rate=rate; cin.period_size=PERIOD; cin.period_count=pcount; cin.format=cap_fmt;
        /* tinyalsa otherwise gives capture a stop_threshold of ten complete
         * rings. u_audio can overwrite old samples long before that threshold,
         * so stop at the first full ring and surface EPIPE to the state machine.
         * This is the actual overwrite guard; user-space high-water sampling is
         * only an early warning and cannot run while the task is descheduled. */
        cin.stop_threshold = (unsigned long)cin.period_size * cin.period_count;
        cout=cin; cout.format=play_fmt;
        cout.start_threshold = (unsigned long)cout.period_size * cout.period_count;

        /* 2. open capture at that rate */
        struct pcm *pin=pcm_open(cc,cd,PCM_IN|PCM_NORESTART,&cin);
        if(!ready_at_period(pin)){
            DLOG("capture open fail @%d: %s\n",rate,pin?pcm_get_error(pin):"null"); DFLUSH();
            if(pin) pcm_close(pin);
            backoff(&fails); continue;
        }
        /* 3. block until the host actually streams one period */
        DLOG("capture open @%d; waiting for host to stream...\n",rate); DFLUSH();
        if(pcm_read(pin,cb,(unsigned)PERIOD*cap_bpf())!=0){
            DLOG("READ_FAIL(waiting for host): %s\n",pcm_get_error(pin)); DFLUSH();
            pcm_close(pin); backoff(&fails); continue;
        }

        /* 4. re-check the rate: only proceed on a valid, unchanged rate. */
        {
            int rate_now = read_current_rate();
            if(rate_now <= 0 || rate_now != rate){
                DLOG("rate recheck %d->%d; reopening\n", rate, rate_now); DFLUSH();
#ifdef BRIDGE_DIAG
                if(rate_now > 0) rate_switches++;
#endif
                pcm_close(pin);
                if(rate_now <= 0) backoff(&fails);
                continue;
            }
        }

        /* 5. host live, rate settled -> open playback at that rate */
        struct pcm *pout=pcm_open(pc,pd,PCM_OUT,&cout);
        if(!ready_at_period(pout)){
            DLOG("playback open fail @%d: %s\n",rate,pout?pcm_get_error(pout):"null"); DFLUSH();
            if(pout) pcm_close(pout);
            pcm_close(pin); backoff(&fails); continue;
        }
        /* 6. drop the backlog that piled up during pcm_open(card1) */
        if(pcm_stop(pin)!=0){ DLOG("DRAIN_FAIL(stop): %s\n",pcm_get_error(pin)); DFLUSH();
            pcm_close(pin); pcm_close(pout); backoff(&fails); continue; }
        if(pcm_prepare(pin)!=0){ DLOG("DRAIN_FAIL(prepare): %s\n",pcm_get_error(pin)); DFLUSH();
            pcm_close(pin); pcm_close(pout); backoff(&fails); continue; }
        fails = 0;

        struct drift drift = drift_init((unsigned)rate, now_ms());
        unsigned priming = pcount;
        int seen_xruns = pcm_get_xruns(pout);
        DLOG("uac2bridge %u.%u->%u.%u @%dHz 24bit ch%u pcount=%u buffer=%.2fms corr_span=%u(%.3fms) wl_target=%u wl_emerg=%u\n",
             cc,cd,pc,pd,rate,ch,pcount,
             1000.0 * drift.buffer / rate, drift.span, 1000.0 * drift.span / rate,
             drift.target,drift.emergency);
        DFLUSH();

#ifdef BRIDGE_DIAG
        unsigned long loops=0;
        struct hist hr, hw; hreset(&hr); hreset(&hw);
        unsigned long n_drop=0, n_ins=0;
        int cap_min=INT32_MAX, cap_max=0, play_min=INT32_MAX;
        double last_w=0, t_report=now_ms(), force_last=t_report, fir_max=0;
        double fir_sum=0, cpu_sum=0, cpu_max=0, offcpu_max=0;
        unsigned fir_count=0, fir_over=0;
        int xo_prev=0;
#endif
        #define WD_SLOTS 16
        double wd_time[WD_SLOTS]; int wd_tot[WD_SLOTS];
        int wd_count=0, wd_idx=0; double wd_last=0, wd_grace=now_ms()+1000.0;

        stream_priority(1);
        while(1){
            /* A host-selected rate change is a state transition, never audio at
             * the old PCM rate.  Close both sides and re-handshake immediately. */
            {
                int rate_now = current_rate_load();
                if(rate_now <= 0 || rate_now != rate){
#ifdef BRIDGE_DIAG
                    if(rate_now > 0) rate_switches++;
#endif
                    break;
                }
            }

            double tc = now_ms();
            if(drift_sample_due(&drift, tc)){
                int capture = available_frames(pin);
                int play_free = -1;
                if(drift_control_due(&drift, tc) && capture >= 0 &&
                   capture < (int)drift.emergency){
                    play_free = available_frames(pout);
                    /* Discard a pair separated by a scheduling pause. */
                    if(now_ms() - tc > 2.0) play_free = -1;
                }
                enum drift_status status = drift_sample(&drift, tc, capture, play_free);
                if(status != DRIFT_OK){
                    DLOG("drift recovery: %s capture=%d play_free=%d\n",
                         status == DRIFT_HIGH ? "CAPTURE_HIGH_WATER" : "MISSING_LEVEL",
                         capture, play_free);
#ifdef BRIDGE_DIAG
                    if(status == DRIFT_HIGH) highwater_recoveries++;
#endif
                    break;
                }
#ifdef BRIDGE_DIAG
                if(capture >= 0 && capture < cap_min) cap_min = capture;
                if(capture > cap_max) cap_max = capture;
                if(play_free >= 0 && play_free <= (int)drift.buffer){
                    int queued = (int)drift.buffer - play_free;
                    if(queued < play_min) play_min = queued;
                }
#endif
            }

            int delta = drift_step(&drift, tc);
#ifdef BRIDGE_DIAG
            if(force_dir){
                delta = tc - force_last >= 1000.0 ? force_dir : 0;
                if(delta) force_last = tc;
            }
            if(delta > 0) n_drop++;
            if(delta < 0) n_ins++;
#endif
            unsigned out_frames = delta ? drift.span : PERIOD;
            unsigned read_frames = (unsigned)((int)out_frames + delta);

            double t0=now_ms();
            if(pcm_read(pin,cb,read_frames*cap_bpf())!=0){ DLOG("READ_FAIL: %s\n",pcm_get_error(pin)); DFLUSH(); break; }
            double read_ms=now_ms()-t0;
#ifdef BRIDGE_DIAG
            hadd(&hr, read_ms);
#endif
            if(read_ms > STALL_MS){ DLOG("HOST_STALL: %.0fms; re-reading rate\n", read_ms); DFLUSH(); break; }

            /* One conversion on either path. The FIR writes native
             * 32-bit playback words directly, without a packing pass. */
            int32_t *samples = delta ? audio.input : audio.output;
            for(unsigned i=0; i<read_frames*ch; ++i)
                samples[i] = unpack1(cb + i*3);
            if(delta){
#ifdef BRIDGE_DIAG
                double cpu_start = thread_ms();
                double fir_start = now_ms();
#endif
                resample_correction(&audio.plan, audio.input, delta, audio.output);
#ifdef BRIDGE_DIAG
                double fir_ms = now_ms() - fir_start;
                double cpu_ms = thread_ms() - cpu_start;
                ++fir_count;
                fir_sum += fir_ms;
                cpu_sum += cpu_ms;
                if(fir_ms >= 1000.0*out_frames/rate) ++fir_over;
                if(fir_ms > fir_max) fir_max = fir_ms;
                if(cpu_ms > cpu_max) cpu_max = cpu_ms;
                if(fir_ms - cpu_ms > offcpu_max) offcpu_max = fir_ms - cpu_ms;
#endif
            }

            /* The final priming write starts the DAC. Build the capture
             * reserve once here, while playback is still stopped. Otherwise
             * even matched clocks need minutes of synthetic insertions. */
            if(priming && --priming == 0){
                unsigned wait = drift_prime_us(&drift, available_frames(pin));
                if(wait) usleep(wait);
                if(available_frames(pin) >= (int)drift.emergency){
#ifdef BRIDGE_DIAG
                    highwater_recoveries++;
                    DLOG("CAPTURE_HIGH_WATER during priming\n");
#endif
                    break;
                }
            }
            /* SET_CUR can arrive while a multi-period read is blocked. */
            if(current_rate_load() != rate){
#ifdef BRIDGE_DIAG
                rate_switches++;
#endif
                break;
            }
            if(pcm_write(pout,audio.output,out_frames*play_bpf())!=0){ DLOG("WRITE_FAIL: %s\n",pcm_get_error(pout)); DFLUSH(); break; }
            double t2=now_ms();
#ifdef BRIDGE_DIAG
            if(last_w>0) hadd(&hw, t2-last_w);
            last_w=t2;
            loops++;
#endif

            /* ---- XRUN-storm watchdog ---- */
            if(t2 - wd_last >= 150.0){
                int xo = pcm_get_xruns(pout);
                if(xo != seen_xruns){
                    /* tinyalsa prepared playback again, invalidating the old queue. */
                    drift = drift_init((unsigned)rate, t2);
                    seen_xruns = xo;
                }
                int base = xo, found=0, k;
                for(k=0;k<wd_count;k++){ int j=(wd_idx-1-k+2*WD_SLOTS)%WD_SLOTS;
                    if(t2 - wd_time[j] >= 2000.0){ base=wd_tot[j]; found=1; break; } }
                wd_time[wd_idx]=t2; wd_tot[wd_idx]=xo; wd_idx=(wd_idx+1)%WD_SLOTS;
                if(wd_count<WD_SLOTS) wd_count++;
                wd_last=t2;
                if(t2>=wd_grace && found && (xo-base)>=3){
#ifdef BRIDGE_DIAG
                    recovery_attempts++;
                    DLOG("XRUN_STORM: %d/2s rate=%d recovery_attempts=%lu; re-handshaking\n", xo-base, rate, recovery_attempts);
                    DFLUSH();
#endif
                    break;
                }
            }

#ifdef BRIDGE_DIAG
            if(t2-t_report >= 10000.0){
                int xo=pcm_get_xruns(pout);
                DLOG("[STAT %.0fs] rate=%d loops=%lu wl_filt=%.0f cap=[%d..%d] play_min=%d ppm=%+.2f integral=%+.2f drop=%lu ins=%lu highwater_recoveries=%lu XRUN=%d switches=%lu read_ms.max=%.1f wgap.max=%.1f fir_ms.max=%.3f "
                     "fir_n=%u fir_sum_ms=%.3f cpu_sum_ms=%.3f cpu_max_ms=%.3f offcpu_max_ms=%.3f fir_over=%u\n",
                     (t2-t_report)/1000.0, rate, loops, drift.filter, cap_min, cap_max,
                     play_min, drift.ppm, drift.integral_ppm,
                     n_drop, n_ins, highwater_recoveries, xo-xo_prev, rate_switches, hr.max, hw.max, fir_max,
                     fir_count, fir_sum, cpu_sum, cpu_max, offcpu_max, fir_over);
                DFLUSH();
                hreset(&hr); hreset(&hw);
                fir_count=fir_over=0;
                fir_sum=cpu_sum=cpu_max=offcpu_max=0;
                fir_max=0; n_drop=0; n_ins=0; cap_min=play_min=INT32_MAX; cap_max=0; xo_prev=xo; t_report=t2;
            }
#endif
        }
        stream_priority(0);
        pcm_close(pin); pcm_close(pout); usleep(100000);
    }
    return 0;
}
