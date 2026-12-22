#pragma once
#include <stdint.h>
enum codec { NONE, LDAC, AAC, APTX, SBC };
extern const char *const codec_names[];
void decoder_select(unsigned slot);
int decoder_start(enum codec codec, int rate);
void decoder_stop(void);
int decoder_packet(const uint8_t *p, int len, int *payload);
void pcm_output(const float *stereo, int frames);
