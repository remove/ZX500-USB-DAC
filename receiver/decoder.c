// One decoder per phone. PCM is interleaved stereo, at the negotiated rate.
#include "decoder.h"
#include <math.h>
#include <stdlib.h>
#include <string.h>
#include <ldacBT.h>
#include <libavcodec/avcodec.h>
#include <libavutil/intreadwrite.h>

const char *const codec_names[] = {"off", "LDAC", "AAC", "aptX", "SBC"};
struct decoder {
    enum codec kind;
    int rate;
    HANDLE_LDAC_BT ldac;
    AVCodecContext *av;
    AVFrame *frame;
    AVPacket *pkt;
    uint8_t mux[8192+3];
    unsigned used, stamp;
    uint16_t seq;
    int pending;
};

// The BTstack run loop serializes all decoder calls, including PCM callbacks.
static struct decoder streams[2];
static struct decoder *current = streams;
void decoder_select(unsigned slot) {
    if (slot >= 2) abort();
    current = &streams[slot];
}
#define d (*current)

void decoder_stop(void) {
    if (d.ldac) ldacBT_free_handle(d.ldac);
    avcodec_free_context(&d.av);
    av_frame_free(&d.frame);
    av_packet_free(&d.pkt);
    memset(&d, 0, sizeof d);
}

int decoder_start(enum codec kind, int rate) {
    decoder_stop();
    if (kind < LDAC || kind > SBC) return -1;
    if (rate != 44100 && rate != 48000 &&
        !(kind == LDAC && (rate == 88200 || rate == 96000))) return -1;
    d.kind = kind;
    d.rate = rate;
    if (kind == LDAC) {
        d.ldac = ldacBT_get_handle();
        if (d.ldac && !ldacBT_init_handle_decode(d.ldac, LDACBT_CHANNEL_MODE_STEREO,
                                                rate, 0, 0, 0)) return 0;
    } else {
        enum AVCodecID id = kind == AAC ? AV_CODEC_ID_AAC_LATM :
                            kind == APTX ? AV_CODEC_ID_APTX : AV_CODEC_ID_SBC;
        const AVCodec *c = avcodec_find_decoder(id);
        d.av = avcodec_alloc_context3(c);
        d.frame = av_frame_alloc();
        d.pkt = av_packet_alloc();
        if (c && d.av && d.frame && d.pkt) {
            d.av->sample_rate = rate;
            av_channel_layout_default(&d.av->ch_layout, 2);
            if (!avcodec_open2(d.av, c, NULL)) return 0;
        }
    }
    decoder_stop();
    return -1;
}

static int decode_av(const uint8_t *data, int n) {
    av_packet_unref(d.pkt);
    if (av_new_packet(d.pkt, n) < 0) return -1;
    memcpy(d.pkt->data, data, n);
    if (avcodec_send_packet(d.av, d.pkt) < 0) return -1;
    AVFrame *f = d.frame;
    int ret;
    while ((ret = avcodec_receive_frame(d.av, f)) == 0) {
        if (f->sample_rate != d.rate || f->ch_layout.nb_channels != 2 ||
            f->nb_samples > 4096) return -1;
        float out[4096 * 2];
        for (int i = 0; i < f->nb_samples; i++) {
            for (int ch = 0; ch < 2; ch++) {
                float v;
                switch (f->format) {
                    case AV_SAMPLE_FMT_FLTP: v = ((float *)f->data[ch])[i]; break;
                    case AV_SAMPLE_FMT_S32P: v = ((int32_t *)f->data[ch])[i] / 2147483648.f; break;
                    case AV_SAMPLE_FMT_S16P: v = ((int16_t *)f->data[ch])[i] / 32768.f; break;
                    default: return -1;
                }
                out[2*i + ch] = isfinite(v) ? fminf(fmaxf(v, -1), 1) : 0;
            }
        }
        pcm_output(out, f->nb_samples);
    }
    return ret == AVERROR(EAGAIN) ? 0 : -1;
}

static int ldac_frame(const uint8_t *p, int n) {
    static const int rates[] = {44100, 48000, 88200, 96000};
    if (n < 5 || p[0] != 0xaa || (p[1] >> 5) >= 4 ||
        rates[p[1] >> 5] != d.rate) return -1;
    int channels = (p[1] >> 3) & 3;
    if (channels != 1 && channels != 2) return -1;
    int bytes = ((AV_RB16(p+1) >> 2) & 511) + 4;
    if (bytes < 22 || bytes > 512 || bytes > n) return -1;
    // The LDAC bit reader reads ahead. Give each frame private zero padding.
    uint8_t frame[2048] = {0};
    int32_t raw[1024];
    float out[1024];
    memcpy(frame, p, bytes);
    int consumed = 0, written = 0;
    int ret = ldacBT_decode(d.ldac, frame, (unsigned char *)raw, LDACBT_SMPL_FMT_S32,
                            bytes, &consumed, &written);
    if (ret || consumed != bytes || written != (d.rate > 48000 ? 256 : 128) * 8) return -1;
    for (int i = 0; i < written/4; i++) out[i] = raw[i] / 2147483648.f;
    pcm_output(out, written/8);
    return bytes;
}

static int sbc_frame(const uint8_t *p, int n) {
    if (n < 4 || p[0] != 0x9c || p[2] < 2 || p[2] > 53) return -1;
    int mode = (p[1] >> 2) & 3;
    if (!mode) return -1;
    int bands = p[1] & 1 ? 8 : 4;
    int blocks = 4 * (1 + ((p[1] >> 4) & 3));
    int bits = blocks * p[2] * (mode == 1 ? 2 : 1) + (mode == 3 ? bands : 0);
    int bytes = 4 + bands + (bits + 7) / 8;
    if (bytes > n || decode_av(p, bytes)) return -1;
    return bytes;
}

static int latm_flush(void) {
    unsigned len = d.used;
    d.used = 0;
    if (!len) return 0;
    // A2DP carries AudioMuxElement without the three-byte LOAS sync header.
    d.mux[0] = 0x56;
    d.mux[1] = 0xe0 | (len >> 8);
    d.mux[2] = len;
    return decode_av(d.mux, (int)len + 3);
}

int decoder_packet(const uint8_t *p, int n, int *payload) {
    *payload = 0;
    if (!d.kind || n <= 0 || n > 4096) return -1;
    // Classic aptX is sent directly on the media channel without RTP.
    if (d.kind == APTX) {
        if (n & 3) return -1;
        *payload = n;
        return decode_av(p, n);
    }
    if (n < 12 || p[0] >> 6 != 2) return -1;
    int off = 12 + 4 * (p[0] & 15);
    if (p[0] & 0x10) {
        if (off + 4 > n) return -1;
        off += 4 + 4 * AV_RB16(p+off+2);
    }
    if (p[0] & 0x20) {
        if (!p[n-1]) return -1;
        n -= p[n-1];
    }
    if (off >= n) return -1;
    if (d.kind == AAC) {
        *payload = n-off;
        unsigned stamp = AV_RB32(p+4);
        uint16_t seq = AV_RB16(p+2);
        if (d.pending && d.seq != seq) d.used = 0;
        d.seq = seq+1;
        d.pending = 1;
        // Some sources omit the marker bit. A new timestamp also ends the AU.
        if (d.used && stamp != d.stamp) latm_flush();
        d.stamp = stamp;
        if (d.used + n-off > 8191) { d.used = 0; return -1; }
        memcpy(d.mux+3+d.used, p+off, n-off);
        d.used += n-off;
        return p[1] & 0x80 ? latm_flush() : 0;
    }
    uint8_t header = p[off++];
    if (header & 0xe0) return -1;
    int frames = header & (d.kind == LDAC ? 31 : 15);
    if (!frames) return -1;
    *payload = n-off;
    for (int i = 0; i < frames; i++) {
        int bytes = d.kind == LDAC ? ldac_frame(p+off, n-off) : sbc_frame(p+off, n-off);
        if (bytes <= 0) return -1;
        off += bytes;
    }
    return off == n ? 0 : -1;
}
