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
enum { SLOTS = 2, STALL_MS = 750 };
_Static_assert(MAX_NR_HCI_CONNECTIONS == SLOTS, "HCI and A2DP limits must match");
typedef struct {
    bd_addr_t address;
    uint16_t cid, handle;
    uint8_t seid;
    enum codec codec;
    int rate, started;
    unsigned frames, errors, packets, quiet_frames;
    uint32_t last_pcm;
} phone;
static phone phones[SLOTS];
static phone *audible, *decoding;
static int pairable;
static void open_pairing(void);
static void end_pairing(btstack_timer_source_t *timer);

static bool full(void) { return phones[0].cid && phones[1].cid; }

// Reject unpaired addresses before they occupy an ACL slot. BTstack still
// authenticates the link using its normal pairing database.
static int accept_phone(bd_addr_t addr, hci_link_type_t type) {
    if (type != HCI_LINK_TYPE_ACL || full()) return 0;
    if (pairable) return 1;
    link_key_t key;
    link_key_type_t kind = 0;
    return gap_get_link_key_for_bd_addr(addr,key,&kind);
}

static void init_pairing(void) {
    pairable = 0;
    gap_register_classic_connection_filter(accept_phone);
    gap_set_bondable_mode(0);
    gap_discoverable_control(0);
    gap_connectable_control(1);
    btstack_run_loop_set_timer_handler(&pairing,end_pairing);
}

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
// 8 ready, 9 slot + name, 10 slot + format, 11 pairing state, 12 payload bytes.
static void emit(uint8_t type, const void *data, int size) {
    uint8_t head[] = {type, size >> 8, size};
    transfer(output,head,3,1);
    transfer(output,(void *)data,size,1);
}

static int slot(phone *f) { return (int)(f - phones); }

static void silence(phone *f) {
    if (audible != f) return;
    audible = NULL;
    emit(7,NULL,0);
}

static int has_signal(const float *data, int frames) {
    // Ignore quantization noise below about -84 dBFS, without modifying PCM.
    for (int i=0;i<frames*2;i++)
        if (data[i] > 0.000063f || data[i] < -0.000063f) return 1;
    return 0;
}

static void route_pcm(phone *f, uint32_t now, int signal, int frames) {
    if (signal) f->quiet_frames = 0;
    else if (f->quiet_frames < (unsigned)f->rate) f->quiet_frames += frames;
    // A second START or a short gap cannot steal the output. Switch on decoded
    // audio, so a phone that negotiates but never sends audio stays on standby.
    if (audible != f) {
        // Some phones keep sending silent AAC or LDAC packets after pause.
        // Don't let digital silence claim the output, even when both send it.
        if (!signal) return;
        if (audible && (uint32_t)(now-audible->last_pcm) < STALL_MS &&
            audible->quiet_frames < (unsigned)audible->rate/3) return;
        if (audible) silence(audible);
        audible = f;
        uint8_t config[] = {f->codec,f->rate>>16,f->rate>>8,f->rate,slot(f)};
        emit(5,config,sizeof config);
        fprintf(stderr,"PLAY slot=%d %s %d Hz\n",slot(f)+1,codec_names[f->codec],f->rate);
    }
    f->last_pcm = now;
}

void pcm_output(const float *data, int n) {
    phone *f = decoding;
    route_pcm(f,btstack_run_loop_get_time_ms(),has_signal(data,n),n);
    if (audible != f) return;
    emit(6, data, n*8);
    if (f->frames == 0 || (f->frames+n)/(f->rate*5) != f->frames/(f->rate*5))
        fprintf(stderr,"PCM %d Hz, frames=%u errors=%u packets=%u slot=%d\n",
                f->rate,f->frames+n,f->errors,f->packets,slot(f)+1);
    f->frames += n;
}

static void receive(btstack_data_source_t *source, btstack_data_source_callback_type_t cb) {
    static uint8_t buf[HCI_INCOMING_PRE_BUFFER_SIZE+HCI_INCOMING_PACKET_BUFFER_SIZE];
    uint8_t *p = buf+HCI_INCOMING_PRE_BUFFER_SIZE, head[3];
    transfer(0,head,3,0);
    int n = (head[1]<<8) | head[2];
    if (n > HCI_INCOMING_PACKET_BUFFER_SIZE) exit(2);
    transfer(0,p,n,0);
    if (head[0] == 13 && n == 0) { open_pairing(); return; }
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
static const endpoint formats[] = {
    {LDAC, AVDTP_CODEC_NON_A2DP, 8, {0x2d,1,0,0,0xaa,0,0x3c,1}},
    {AAC, AVDTP_CODEC_MPEG_2_4_AAC, 6, {0xc0,1,0x84,0x86,0,0}},
    {APTX, AVDTP_CODEC_NON_A2DP, 7, {0x4f,0,0,0,1,0,0x32}},
    {SBC, AVDTP_CODEC_SBC, 4, {0x3f,0xff,2,53}}
};
#define COUNT (sizeof formats/sizeof formats[0])
static endpoint endpoints[SLOTS][COUNT];
static phone *by_cid(uint16_t cid) {
    for (int i=0; i<SLOTS; ++i)
        if (cid && phones[i].cid == cid) return &phones[i];
    return NULL;
}
static endpoint *by_seid(phone *f, uint8_t seid) {
    for (int i=0; i<COUNT; ++i) {
        endpoint *ep = &endpoints[slot(f)][i];
        if (ep->sep && avdtp_local_seid(ep->sep) == seid) return ep;
    }
    return NULL;
}
bool zx_owns_sep(uint16_t cid, uint8_t seid) {
    phone *f = by_cid(cid);
    return f && by_seid(f,seid);
}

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
    for (int j=0; j<SLOTS; ++j)
        for (int i=0; i<COUNT; ++i) {
            endpoint *ep = &endpoints[j][i];
            if (ep->sep == sep && config_rate(ep,p,size)) return 0;
        }
    return AVDTP_ERROR_CODE_UNSUPPORTED_CONFIGURATION;
}

static void publish_name(phone *f, const char *name, size_t len) {
    uint8_t msg[249] = {slot(f)};
    if (len > 248) len = 248;
    if (len) memcpy(msg+1,name,len);
    emit(9,msg,1+len);
}
static void publish_format(phone *f) {
    uint8_t config[] = {slot(f),f->codec,f->rate>>16,f->rate>>8,f->rate};
    emit(10,config,sizeof config);
}
static void release_stream(phone *f) {
    silence(f);
    decoder_select(slot(f));
    decoder_stop();
    f->started = f->seid = f->rate = 0;
    f->codec = NONE;
    publish_format(f);
}
static void disconnect_phone(phone *f) {
    fprintf(stderr,"DISCONNECT slot=%d cid=%u\n",slot(f)+1,f->cid);
    release_stream(f);
    publish_name(f,NULL,0);
    memset(f,0,sizeof *f);
    gap_connectable_control(1);
}
static void connect_phone(uint16_t cid, uint16_t handle, bd_addr_t address) {
    if (!cid || by_cid(cid)) return;
    phone *f = NULL;
    for (int i=0; i<SLOTS; ++i)
        if (!phones[i].cid) { f = &phones[i]; break; }
    if (!f) { gap_disconnect(handle); return; }
    f->cid = cid;
    f->handle = handle;
    memcpy(f->address,address,6);
    const char *addr = bd_addr_to_str(address);
    publish_name(f,addr,strlen(addr));
    gap_remote_name_request(address,1,0);
    fprintf(stderr,"CONNECT slot=%d cid=%u\n",slot(f)+1,cid);
    if (full()) {
        gap_connectable_control(0);
        if (pairable) {
            btstack_run_loop_remove_timer(&pairing);
            end_pairing(NULL);
        }
    }
}
static void configure(phone *f, uint8_t seid, enum codec kind, int hz) {
    silence(f);
    decoder_select(slot(f));
    if (decoder_start(kind,hz)) {
        fprintf(stderr,"Decoder setup failed slot=%d\n",slot(f)+1);
        release_stream(f);
        return;
    }
    f->codec = kind;
    f->rate = hz;
    f->seid = seid;
    f->quiet_frames = f->frames = f->errors = f->packets = 0;
    publish_format(f);
    fprintf(stderr,"CONFIG %s %d Hz stereo SEID=%u slot=%d\n",codec_names[kind],hz,seid,slot(f)+1);
}
static void audio_event(uint8_t type, uint16_t channel, uint8_t *p, uint16_t size) {
    if (type != HCI_EVENT_PACKET || size < 5 || p[0] != HCI_EVENT_A2DP_META) return;
    // All A2DP signaling and stream events below carry CID at 3, local SEID at 5.
    uint16_t cid = little_endian_read_16(p,3);
    if (p[2] == A2DP_SUBEVENT_SIGNALING_CONNECTION_ESTABLISHED) {
        if (size >= 14 && !a2dp_subevent_signaling_connection_established_get_status(p)) {
            bd_addr_t addr;
            a2dp_subevent_signaling_connection_established_get_bd_addr(p,addr);
            connect_phone(cid,a2dp_subevent_signaling_connection_established_get_con_handle(p),addr);
        }
        return;
    }
    phone *f = by_cid(cid);
    if (!f) return;
    if (p[2] == A2DP_SUBEVENT_SIGNALING_CONNECTION_RELEASED) {
        disconnect_phone(f);
        return;
    }
    if (size < 6) return;
    uint8_t seid = p[5];
    switch (p[2]) {
        case A2DP_SUBEVENT_SIGNALING_MEDIA_CODEC_OTHER_CONFIGURATION:
        case A2DP_SUBEVENT_SIGNALING_MEDIA_CODEC_SBC_CONFIGURATION:
        case A2DP_SUBEVENT_SIGNALING_MEDIA_CODEC_MPEG_AAC_CONFIGURATION: {
            endpoint *ep = by_seid(f,seid);
            int hz = ep ? config_rate(ep,p,size) : 0;
            if (hz) configure(f,seid,ep->kind,hz);
            return;
        }
    }
    if (!seid || f->seid != seid) return;
    switch (p[2]) {
        case A2DP_SUBEVENT_STREAM_STARTED:
            f->started = 1;
            fprintf(stderr,"START slot=%d\n",slot(f)+1);
            break;
        case A2DP_SUBEVENT_STREAM_SUSPENDED:
        case A2DP_SUBEVENT_STREAM_STOPPED:
            f->started = 0;
            silence(f);
            fprintf(stderr,"PAUSE slot=%d\n",slot(f)+1);
            break;
        case A2DP_SUBEVENT_STREAM_RELEASED:
            release_stream(f);
            break;
    }
}
static void media(uint8_t seid, uint8_t *p, uint16_t n) {
    for (int i=0; i<SLOTS; ++i) {
        phone *f = &phones[i];
        if (!f->started || seid != f->seid) continue;
        decoding = f;
        decoder_select(i);
        ++f->packets;
        int payload;
        if (decoder_packet(p,n,&payload) && (++f->errors <= 3 || f->errors % 100 == 0))
            fprintf(stderr,"Dropped packet slot=%d length=%u errors=%u\n",i+1,n,f->errors);
        if (audible == f && f->quiet_frames < (unsigned)f->rate && payload > 0) {
            const uint8_t bytes[] = {payload >> 8, payload};
            emit(12,bytes,sizeof bytes);
        }
        return;
    }
}
static void end_pairing(btstack_timer_source_t *timer) {
    pairable = 0;
    gap_discoverable_control(0);
    gap_set_bondable_mode(0);
    const uint8_t closed = 0;
    emit(11,&closed,1);
    fprintf(stderr,"Pairing window closed\n");
}
static void open_pairing(void) {
    if (full() || pairable) return;
    pairable = 1;
    gap_set_bondable_mode(1);
    gap_discoverable_control(1);
    btstack_run_loop_set_timer(&pairing,120000);
    btstack_run_loop_add_timer(&pairing);
    const uint8_t opened = 1;
    emit(11,&opened,1);
    fprintf(stderr,"Pairing window opened (120 s)\n");
}
static void controller(uint8_t type, uint16_t channel, uint8_t *p, uint16_t n) {
    if (type != HCI_EVENT_PACKET) return;
    bd_addr_t addr;
    switch (p[0]) {
        case BTSTACK_EVENT_STATE:
            if (btstack_event_state_get_state(p) == HCI_STATE_WORKING) {
                const btstack_tlv_t *tlv = btstack_tlv_posix_init_instance(&bonds,"pairings.tlv");
                hci_set_link_key_db(btstack_link_key_db_tlv_get_instance(tlv,&bonds));
                emit(8,NULL,0);
                fprintf(stderr,"READY ZX505 BT DAC (paired devices only, maximum 2)\n");
            }
            break;
        case HCI_EVENT_USER_CONFIRMATION_REQUEST:
            hci_event_user_confirmation_request_get_bd_addr(p,addr);
            if (pairable && !full()) gap_ssp_confirmation_response(addr);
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
            if (n > 9 && !p[2]) {
                hci_event_remote_name_request_complete_get_bd_addr(p,addr);
                const char *name = hci_event_remote_name_request_complete_get_remote_name(p);
                for (int i=0;i<SLOTS;i++) {
                    phone *f = &phones[i];
                    if (f->cid && !memcmp(addr,f->address,6) && name[0])
                        publish_name(f,name,strnlen(name,n-9));
                }
            }
            break;
        case HCI_EVENT_SIMPLE_PAIRING_COMPLETE:
            fprintf(stderr,"Pairing status=%u\n", p[2]);
            break;
        case HCI_EVENT_DISCONNECTION_COMPLETE:
            for (int i=0; i<SLOTS; ++i)
                if (phones[i].cid && phones[i].handle == hci_event_disconnection_complete_get_connection_handle(p))
                    disconnect_phone(&phones[i]);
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
    for (int j=0;j<SLOTS;j++) for (int i=0;i<COUNT;i++) {
        endpoint *ep = &endpoints[j][i];
        *ep = formats[i];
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
    init_pairing();
    // Prefer central for incoming links so both phones share a piconet.
    hci_set_master_slave_policy(0);
    gap_set_allow_role_switch(true);
    hci_power_control(HCI_POWER_ON);
    btstack_run_loop_execute();
    return 0;
}
