#include "decoder.h"
#include <stdio.h>
#include <stdlib.h>
void pcm_output(const float *data, int frames) {
    if (fwrite(data, 8, frames, stdout) != (size_t)frames) exit(1);
}
int main(int argc, char **argv) {
    if (argc != 3 || decoder_start(atoi(argv[1]), atoi(argv[2]))) return 2;
    uint8_t buf[4096];
    int hi, lo, packet=0;
    while ((hi=getchar()) != EOF) {
        lo=getchar();
        size_t n = hi*256 + lo;
        if (lo < 0 || n > sizeof buf || fread(buf,1,n,stdin)!=n) return 3;
        int payload;
        if (decoder_packet(buf,n,&payload) || payload != (int)n -
                (atoi(argv[1]) == APTX ? 0 : atoi(argv[1]) == AAC ? 12 : 13)) {
            fprintf(stderr,"bad packet %d, %zu bytes\n",packet,n);
            return 4;
        }
        packet++;
    }
    decoder_stop();
    return 0;
}
