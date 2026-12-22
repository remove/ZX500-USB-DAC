// Test vector source, linked only to the AOSP encoder.
#include <ldacBT.h>
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>

int main(int argc, char **argv) {
    if (argc != 3) return 2;
    HANDLE_LDAC_BT h = ldacBT_get_handle();
    int rate = atoi(argv[1]);
    if (!h || ldacBT_init_handle_encode(h, 1000, atoi(argv[2]), LDACBT_CHANNEL_MODE_STEREO,
                                        LDACBT_SMPL_FMT_S16, rate)) return 1;
    for (int i=0; i<rate; i+=128) {
        int16_t pcm[256];
        for (int j=0; j<256; j++)
            pcm[j] = 4000 * sin(6.28318530718*(i+j/2)*(j%2 ? 733 : 997)/rate);
        uint8_t data[2048];
        int used, len, count;
        if (ldacBT_encode(h, pcm, &used, data, &len, &count)) return 1;
        if (len) {
            putchar((len+13)>>8);
            putchar((len+13)&255);
            putchar(128);
            for (int k=0;k<11;k++) putchar(0);
            putchar(count);
            fwrite(data,1,len,stdout);
        }
    }
    ldacBT_free_handle(h);
    return 0;
}
