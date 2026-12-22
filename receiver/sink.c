// Local, non-commercial BTstack receiver. Android owns the controller HAL.
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <errno.h>
#include <string.h>
#include <grp.h>
#include <sys/stat.h>
#include <sys/prctl.h>
#include "btstack_memory.h"
#include "btstack_event.h"
#include "classic/a2dp_sink.h"
#include "classic/avdtp_util.h"
#include "classic/avrcp_controller.h"
#include "classic/avrcp_target.h"
#include "classic/sdp_server.h"
#include "btstack_run_loop_posix.h"
#include "btstack_tlv_posix.h"
#include "classic/btstack_link_key_db_tlv.h"
#include "decoder.h"

static int output;
static void (*hci_rx)(uint8_t, uint8_t *, uint16_t);
static btstack_data_source_t input;
static btstack_packet_callback_registration_t events;
static btstack_tlv_posix_t bonds;
static btstack_timer_source_t pairing;
static uint8_t sdp[256], remote[256];
static unsigned frames, errors, packets;
static int rate, active, pairable = 1;
static uint8_t selected;
static bd_addr_t peer;
static uint16_t peer_handle = 0xffff;
static uint16_t peer_cid;

static void transfer(int fd, void *data, size_t n, int writing) {
    uint8_t *p = data;
    while (n) {
        ssize_t k = writing ? write(fd,p,n) : read(fd,p,n);
        if (k < 0 && errno == EINTR) continue;
        if (k <= 0) exit(k < 0);
        p += k;
        n -= k;
    }
}

// Packet type, length (big endian), body. 1..4 HCI, 5..7 audio,
// 8 ready, 9 peer, 10 clear codec, 11 pairing closed, 12 payload bytes.
static void emit(uint8_t type, const void *data, int size) {
    uint8_t head[] = {type, size >> 8, size};
    transfer(output,head,3,1);
    transfer(output,(void *)data,size,1);
}

void pcm_output(const float *data, int n) {
    emit(6, data, n*8);
    if (frames == 0 || (frames+n)/(rate*5) != frames/(rate*5))
        fprintf(stderr,"PCM %d Hz, frames=%u errors=%u packets=%u\n",rate,frames+n,errors,packets);
    frames += n;
}

static void receive(btstack_data_source_t *source, btstack_data_source_callback_type_t cb) {
    static uint8_t buf[HCI_INCOMING_PRE_BUFFER_SIZE+HCI_INCOMING_PACKET_BUFFER_SIZE];
    uint8_t *p = buf+HCI_INCOMING_PRE_BUFFER_SIZE, head[3];
    transfer(0,head,3,0);
    int n = (head[1]<<8) | head[2];
    if (n > HCI_INCOMING_PACKET_BUFFER_SIZE) exit(2);
    transfer(0,p,n,0);
    if ((head[0] == HCI_EVENT_PACKET && n >= 2 && n == p[1]+2) ||
        (head[0] == HCI_ACL_DATA_PACKET && n >= 4 && n == little_endian_read_16(p,2)+4))
        hci_rx(head[0],p,n);
}
static int transport_open(void) {
    btstack_run_loop_set_data_source_fd(&input,0);
    btstack_run_loop_set_data_source_handler(&input,receive);
    btstack_run_loop_enable_data_source_callbacks(&input,DATA_SOURCE_CALLBACK_READ);
    btstack_run_loop_add_data_source(&input);
    return 0;
}
static int transport_close(void) { btstack_run_loop_remove_data_source(&input); return 0; }
static void bind_rx(void (*cb)(uint8_t,uint8_t *,uint16_t)) { hci_rx = cb; }
static int send_hci(uint8_t type, uint8_t *p, int n) { emit(type,p,n); return 0; }
static const hci_transport_t android_hal = {
    .name="android-hci", .open=transport_open, .close=transport_close,
    .register_packet_handler=bind_rx, .send_packet=send_hci
};

typedef struct {
    enum codec kind;
    uint8_t type, length, cap[8], config[8];
    avdtp_stream_endpoint_t *sep;
} endpoint;
static endpoint endpoints[] = {
    {LDAC, AVDTP_CODEC_NON_A2DP, 8, {0x2d,1,0,0,0xaa,0,0x3c,1}},
    {AAC, AVDTP_CODEC_MPEG_2_4_AAC, 6, {0xc0,1,0x84,0x86,0,0}},
    {APTX, AVDTP_CODEC_NON_A2DP, 7, {0x4f,0,0,0,1,0,0x32}},
    {SBC, AVDTP_CODEC_SBC, 4, {0x3f,0xff,2,53}}
};
#define COUNT (sizeof endpoints/sizeof endpoints[0])
static int config_rate(endpoint *ep, const uint8_t *p, int size) {
    if (size < 9) return 0;
    int hz;
    switch (p[2]) {
        case A2DP_SUBEVENT_SIGNALING_MEDIA_CODEC_SBC_CONFIGURATION:
            if (ep->kind != SBC || size < 16 ||
                a2dp_subevent_signaling_media_codec_sbc_configuration_get_num_channels(p) != 2) return 0;
            hz = a2dp_subevent_signaling_media_codec_sbc_configuration_get_sampling_frequency(p);
            break;
        case A2DP_SUBEVENT_SIGNALING_MEDIA_CODEC_MPEG_AAC_CONFIGURATION:
            if (ep->kind != AAC || size < 15 ||
                a2dp_subevent_signaling_media_codec_mpeg_aac_configuration_get_num_channels(p) != 2) return 0;
            hz = a2dp_subevent_signaling_media_codec_mpeg_aac_configuration_get_sampling_frequency(p);
            break;
        case A2DP_SUBEVENT_SIGNALING_MEDIA_CODEC_OTHER_CONFIGURATION: {
            if (ep->type != AVDTP_CODEC_NON_A2DP || size < 13+ep->length ||
                a2dp_subevent_signaling_media_codec_other_configuration_get_media_codec_information_len(p) != ep->length)
                return 0;
            const uint8_t *v = a2dp_subevent_signaling_media_codec_other_configuration_get_media_codec_information(p);
            if (memcmp(v,ep->cap,6)) return 0;
            if (ep->kind == APTX) return v[6]==0x22 ? 44100 : v[6]==0x12 ? 48000 : 0;
            if (v[7]!=1) return 0;
            return v[6]==32 ? 44100 : v[6]==16 ? 48000 : v[6]==8 ? 88200 : v[6]==4 ? 96000 : 0;
        }
        default: return 0;
    }
    return hz == 44100 || hz == 48000 ? hz : 0;
}

static uint8_t validate(const avdtp_stream_endpoint_t *sep, const uint8_t *p, uint16_t size) {
    for (int i=0; i<COUNT; ++i)
        if (endpoints[i].sep == sep && config_rate(&endpoints[i],p,size)) return 0;
    fprintf(stderr,"Rejected codec configuration, event=%02x length=%d\n",p[2],size);
    return AVDTP_ERROR_CODE_UNSUPPORTED_CONFIGURATION;
}
static void audio_event(uint8_t type, uint16_t channel, uint8_t *p, uint16_t size) {
    if (type != HCI_EVENT_PACKET || p[0] != HCI_EVENT_A2DP_META || size < 3) return;
    switch (p[2]) {
        case A2DP_SUBEVENT_SIGNALING_CONNECTION_ESTABLISHED:
            if (size >= 14 && !a2dp_subevent_signaling_connection_established_get_status(p)) {
                a2dp_subevent_signaling_connection_established_get_bd_addr(p,peer);
                peer_handle = a2dp_subevent_signaling_connection_established_get_con_handle(p);
                peer_cid = a2dp_subevent_signaling_connection_established_get_a2dp_cid(p);
                const char *address = bd_addr_to_str(peer);
                emit(9,address,strlen(address));
                gap_remote_name_request(peer, 1, 0);
            }
            break;
        case A2DP_SUBEVENT_SIGNALING_MEDIA_CODEC_OTHER_CONFIGURATION:
        case A2DP_SUBEVENT_SIGNALING_MEDIA_CODEC_SBC_CONFIGURATION:
        case A2DP_SUBEVENT_SIGNALING_MEDIA_CODEC_MPEG_AAC_CONFIGURATION:
            for (int i=0; i<COUNT; i++) {
                endpoint *ep = &endpoints[i];
                if (!ep->sep || size < 6 || avdtp_local_seid(ep->sep) != p[5]) continue;
                rate = config_rate(ep,p,size);
                if (decoder_start(ep->kind,rate)) { fprintf(stderr,"Decoder setup failed\n"); exit(3); }
                selected = p[5];
                frames = errors = packets = 0;
                uint8_t config[] = {ep->kind,rate>>16,rate>>8,rate};
                emit(5, config, sizeof config);
                fprintf(stderr,"CONFIG %s %d Hz stereo SEID=%u\n",codec_names[ep->kind],rate,selected);
                break;
            }
            break;
        case A2DP_SUBEVENT_STREAM_STARTED:
            active = 1;
            fprintf(stderr,"STREAM started\n");
            break;
        case A2DP_SUBEVENT_STREAM_SUSPENDED:
            active = 0;
            emit(7,NULL,0);
            fprintf(stderr,"STREAM suspended\n");
            break;
        case A2DP_SUBEVENT_STREAM_RELEASED:
        case A2DP_SUBEVENT_SIGNALING_CONNECTION_RELEASED:
            if (p[2] == A2DP_SUBEVENT_SIGNALING_CONNECTION_RELEASED) {
                if (a2dp_subevent_signaling_connection_released_get_a2dp_cid(p) != peer_cid) break;
                peer_handle = 0xffff;
                peer_cid = 0;
                emit(9,NULL,0);
            }
            active = 0;
            selected = 0;
            decoder_stop();
            emit(7,NULL,0);
            emit(10,NULL,0);
            fprintf(stderr,"STREAM released\n");
            break;
    }
}
static void media(uint8_t seid, uint8_t *p, uint16_t n) {
    if (!active || seid != selected) return;
    ++packets;
    int payload;
    if (decoder_packet(p,n,&payload) && (++errors <= 3 || errors % 100 == 0))
        fprintf(stderr,"Dropped media packet length=%u errors=%u\n",n,errors);
    if (payload > 0) {
        const uint8_t bytes[] = {payload >> 8, payload};
        emit(12,bytes,sizeof bytes);
    }
}
static void end_pairing(btstack_timer_source_t *timer) {
    pairable = 0;
    gap_discoverable_control(0);
    gap_set_bondable_mode(0);
    emit(11,NULL,0);
    fprintf(stderr,"Pairing window closed\n");
}
static void controller(uint8_t type, uint16_t channel, uint8_t *p, uint16_t n) {
    if (type != HCI_EVENT_PACKET) return;
    bd_addr_t addr;
    switch (p[0]) {
        case BTSTACK_EVENT_STATE:
            if (btstack_event_state_get_state(p) == HCI_STATE_WORKING) {
                const btstack_tlv_t *tlv = btstack_tlv_posix_init_instance(&bonds,"pairings.tlv");
                hci_set_link_key_db(btstack_link_key_db_tlv_get_instance(tlv,&bonds));
                btstack_run_loop_set_timer_handler(&pairing,end_pairing);
                btstack_run_loop_set_timer(&pairing,120000);
                btstack_run_loop_add_timer(&pairing);
                fprintf(stderr,"READY ZX505 BT DAC (pairing 120 s)\n");
                emit(8,NULL,0);
            }
            break;
        case HCI_EVENT_USER_CONFIRMATION_REQUEST:
            hci_event_user_confirmation_request_get_bd_addr(p,addr);
            if (pairable) gap_ssp_confirmation_response(addr);
            else gap_ssp_confirmation_negative(addr);
            break;
        case HCI_EVENT_PIN_CODE_REQUEST:
            hci_event_pin_code_request_get_bd_addr(p,addr);
            gap_pin_code_negative(addr);
            break;
        case HCI_EVENT_CONNECTION_COMPLETE:
            fprintf(stderr,"Connection status=%u\n", p[2]);
            break;
        case HCI_EVENT_REMOTE_NAME_REQUEST_COMPLETE:
            if (n > 9 && peer_handle != 0xffff && !p[2]) {
                hci_event_remote_name_request_complete_get_bd_addr(p,addr);
                const char *name = hci_event_remote_name_request_complete_get_remote_name(p);
                if (!memcmp(addr,peer,6) && name[0]) emit(9,name,strnlen(name,n-9));
            }
            break;
        case HCI_EVENT_SIMPLE_PAIRING_COMPLETE:
            fprintf(stderr,"Pairing status=%u\n", p[2]);
            break;
        case HCI_EVENT_DISCONNECTION_COMPLETE:
            if (peer_handle == hci_event_disconnection_complete_get_connection_handle(p)) {
                peer_handle = 0xffff;
                emit(9,NULL,0);
            }
            fprintf(stderr,"Disconnected reason=%u\n", p[5]);
            break;
    }
}
static void ignore_avrcp(uint8_t type, uint16_t channel, uint8_t *p, uint16_t n) {}

int main(int argc, char **argv) {
    if (argc != 2) return 2;
    output = dup(1);
    if (output < 0 || dup2(2,1)<0) return 2;
    umask(077);
    // Work in a dedicated directory. Never run the radio stack/decoders as root.
    if (getuid() == 0 && (setgroups(0,NULL) || setgid(9999) || setuid(9999))) return 3;
    if (prctl(PR_SET_NO_NEW_PRIVS,1,0,0,0) || access(".",W_OK)) { perror("pairing directory"); return 3; }
    btstack_memory_init();
    btstack_run_loop_init(btstack_run_loop_posix_get_instance());
    hci_init(&android_hal,NULL);
    events.callback = controller;
    hci_add_event_handler(&events);
    l2cap_init();
    sdp_init();
    a2dp_sink_init();
    a2dp_sink_register_packet_handler(audio_event);
    a2dp_sink_register_media_handler(media);
    a2dp_sink_register_media_config_validator(validate);
    for (int i=0;i<COUNT;i++) {
        endpoint *ep = &endpoints[i];
        if (ep->kind != SBC && strcmp(argv[1],"auto") && strcasecmp(argv[1],codec_names[ep->kind])) continue;
        ep->sep = a2dp_sink_create_stream_endpoint(AVDTP_AUDIO,ep->type,ep->cap,ep->length,ep->config,ep->length);
        if (!ep->sep) return 4;
        fprintf(stderr,"SEP %d %s\n", avdtp_local_seid(ep->sep),codec_names[ep->kind]);
    }
    avrcp_init();
    avrcp_controller_init();
    avrcp_target_init();
    avrcp_target_register_packet_handler(ignore_avrcp);
    avrcp_register_packet_handler(ignore_avrcp);
    avrcp_controller_register_packet_handler(ignore_avrcp);
    a2dp_sink_create_sdp_record(sdp,sdp_create_service_record_handle(),AVDTP_SINK_FEATURE_MASK_HEADPHONE,NULL,NULL);
    avrcp_controller_create_sdp_record(remote,sdp_create_service_record_handle(),1,NULL,NULL);
    if (sdp_register_service(sdp) || sdp_register_service(remote)) return 5;
    gap_set_local_name("ZX505 BT DAC");
    gap_set_class_of_device(0x240418);
    gap_ssp_set_io_capability(SSP_IO_CAPABILITY_NO_INPUT_NO_OUTPUT);
    gap_set_bondable_mode(1);
    gap_discoverable_control(1);
    gap_connectable_control(1);
    gap_set_allow_role_switch(true);
    hci_power_control(HCI_POWER_ON);
    btstack_run_loop_execute();
    return 0;
}
