// Drive the real media callbacks with interleaved A2DP packets, without a radio.
#define main receiver_main
#include "sink.c"
#undef main
#include <assert.h>

static void open_db(void) {}
static int has_bond(bd_addr_t addr, link_key_t key, link_key_type_t *type) {
    return addr[0] == 1;
}
static void pairing_policy(void) {
    static const btstack_link_key_db_t db={.open=open_db,.get_link_key=has_bond};
    bd_addr_t known={1}, unknown={2}, other={3};
    btstack_memory_init();
    hci_init(&android_hal,NULL);
    hci_set_link_key_db(&db);
    init_pairing();
    assert(!pairable && !gap_get_bondable_mode());
    assert(accept_phone(known,HCI_LINK_TYPE_ACL));
    assert(!accept_phone(unknown,HCI_LINK_TYPE_ACL));
    assert(!accept_phone(known,HCI_LINK_TYPE_SCO));
    open_pairing();
    assert(gap_get_bondable_mode() && accept_phone(unknown,HCI_LINK_TYPE_ACL));
    btstack_run_loop_remove_timer(&pairing);
    end_pairing(&pairing);
    assert(!accept_phone(unknown,HCI_LINK_TYPE_ACL));
    connect_phone(1,11,known);
    open_pairing();
    assert(accept_phone(unknown,HCI_LINK_TYPE_ACL));
    connect_phone(2,12,unknown);
    assert(full() && !pairable && !gap_get_bondable_mode());
    open_pairing();
    assert(!pairable && !accept_phone(other,HCI_LINK_TYPE_ACL));
    assert(!accept_phone(known,HCI_LINK_TYPE_ACL));
    assert(phones[0].handle==11 && phones[1].handle==12);
    disconnect_phone(&phones[0]);
    assert(!full() && !pairable && !accept_phone(other,HCI_LINK_TYPE_ACL));
    assert(accept_phone(known,HCI_LINK_TYPE_ACL));
    disconnect_phone(&phones[1]);
    puts("PASS paired-only startup, manual pairing, timeout and two-device limit");
}

static void event(phone *f, int code) {
    uint8_t p[]={HCI_EVENT_A2DP_META,4,code,f->cid,f->cid>>8,f->seid};
    audio_event(HCI_EVENT_PACKET,0,p,sizeof p);
}
static void feed(FILE *file, phone *f) {
    int hi=fgetc(file), lo=fgetc(file);
    uint8_t packet[4096];
    assert(hi>=0 && lo>=0);
    size_t size=hi*256+lo;
    assert(size<=sizeof packet && fread(packet,1,size,file)==size);
    media(f->seid,packet,size);
}
static void exercise(enum codec first, int rate, const char *path) {
    phone *a=&phones[0], *b=&phones[1];
    *a=(phone){.cid=0x101};
    *b=(phone){.cid=0x201};
    FILE *left=fopen(path,"rb"), *right=fopen("aac-44100.packets","rb");
    assert(left && right);
    configure(a,1,first,rate);
    event(a,A2DP_SUBEVENT_STREAM_STARTED);
    for(int i=0;i<4;i++) feed(left,a);
    assert(audible==a && a->frames);
    configure(b,6,AAC,44100);
    event(b,A2DP_SUBEVENT_STREAM_STARTED);
    for(int i=0;i<6;i++){ feed(left,a); feed(right,b); }
    assert(audible==a && !b->frames);
    event(a,A2DP_SUBEVENT_STREAM_SUSPENDED);
    assert(!audible);
    for(int i=0;i<4;i++) feed(right,b);
    assert(audible==b && b->frames);
    event(a,A2DP_SUBEVENT_STREAM_STARTED);
    feed(left,a);
    assert(audible==b);
    b->last_pcm-=STALL_MS;
    for(int i=0;i<4;i++) feed(left,a);
    assert(audible==a && !a->errors && !b->errors);
    // The first phone keeps its stream open but only sends silent PCM.
    static const float quiet[2048]={0};
    decoding=a;
    pcm_output(quiet,1024);
    feed(right,b);
    assert(audible==a);
    decoding=a;
    for(int i=0;i<34;i++) pcm_output(quiet,1024);
    decoding=b;
    pcm_output(quiet,1024);
    assert(audible==a);
    for(int i=0;i<4;i++) feed(right,b);
    assert(audible==b);
    event(b,A2DP_SUBEVENT_STREAM_SUSPENDED);
    for(int i=0;i<4;i++) feed(left,a);
    assert(audible==a);
    event(b,A2DP_SUBEVENT_STREAM_RELEASED);
    assert(audible==a && !b->seid);
    event(a,A2DP_SUBEVENT_STREAM_RELEASED);
    assert(!audible);
    fclose(left);
    fclose(right);
}
int main(void){
    FILE *out=tmpfile();
    assert(out);
    output=fileno(out);
    btstack_run_loop_init(btstack_run_loop_posix_get_instance());
    pairing_policy();
    exercise(LDAC,96000,"ldac-96000-0.packets");
    exercise(AAC,48000,"aac-48000.packets");
    exercise(APTX,48000,"aptx-48000.packets");
    fclose(out);
    puts("PASS dual source handoff and standby isolation");
}
