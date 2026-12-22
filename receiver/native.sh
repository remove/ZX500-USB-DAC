#!/bin/bash
# Invoked inside the same Linux/arm64 container as the USB bridge.
set -euo pipefail
cd /build
src=/src/receiver
if [[ ! -f ffmpeg/libavcodec/libavcodec.a || ! -f ffmpeg/libavutil/libavutil.a ]]; then
    (cd ffmpeg && ./configure --disable-everything --disable-programs --disable-doc --disable-network --disable-autodetect --disable-debug --disable-shared --enable-static --enable-decoder=aptx,aac_latm,sbc --disable-avformat --disable-avdevice --disable-swscale --disable-avfilter --disable-swresample --disable-postproc --disable-asm --extra-cflags=-Os &&
      make -j6 libavcodec/libavcodec.a libavutil/libavutil.a) >ff.log 2>&1 || { tail -40 ff.log; exit 1; }
fi
# The upstream initializer passes cleared fields (-1) instead of the local
# channel configuration and frame length it just calculated.
sed -i 's/hLdacBT->sfid, hLdacBT->cci, hLdacBT->frmlen, hLdacBT->frm_status/sfid, cci, frmlen, 0/' ldac/src/ldacBT_api.o.c
flags=(-O2 -std=gnu11 -static -ffunction-sections -fdata-sections -Wl,--gc-sections -Iffmpeg -Ildac/inc -I"$src")
libs=(ffmpeg/libavcodec/libavcodec.a ffmpeg/libavutil/libavutil.a -lm -lpthread -ldl)
gcc "${flags[@]}" -c "$src/decoder.c" ldac/src/ldacBT.c ldac/src/ldaclib.c
objects=(decoder.o ldacBT.o ldaclib.o)
gcc "${flags[@]}" "$src/replay.c" "${objects[@]}" "${libs[@]}" -o replay
gcc -O2 -Iencoder/inc "$src/ldac-tone.c" encoder/src/ldacBT.c encoder/src/ldaclib.c -lm -o tone
for hz in 44100 48000 88200 96000; do
    for quality in 0 1 2; do
        ./tone "$hz" "$quality" >"ldac-$hz-$quality.packets"
        ./replay 1 "$hz" <"ldac-$hz-$quality.packets" >"ldac-$hz-$quality.pcm"
    done
done
for item in aac:2 aptx:3 sbc:4; do
    for hz in 44100 48000; do
        base=${item%:*}-$hz
        ./replay "${item#*:}" "$hz" <"$base.packets" >"$base.pcm"
    done
done
bt=btstack/src
posix=btstack/platform/posix
stack=(zx_acceptor.c \
    "$bt"/{ad_parser,btstack_linked_list,btstack_memory,btstack_memory_pool,btstack_run_loop,btstack_util,btstack_tlv,hci,hci_cmd,hci_dump,l2cap,l2cap_signaling}.c \
    "$bt"/classic/{a2dp,a2dp_sink,avdtp,avdtp_initiator,avdtp_sink,avdtp_util,avrcp,avrcp_controller,avrcp_target,btstack_link_key_db_tlv,sdp_client,sdp_server,sdp_util}.c \
    "$posix"/{btstack_run_loop_posix,btstack_tlv_posix}.c \
    "${objects[@]}" "${libs[@]}")
gcc "${flags[@]}" -I"$bt" -I"$posix" "$src/sink.c" "${stack[@]}" -o zx-sink
gcc "${flags[@]}" -I"$bt" -I"$posix" /src/tests/multipoint.c "${stack[@]}" -o multipoint-test
./multipoint-test
strip zx-sink
