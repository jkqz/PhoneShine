#include "app.h"
#include <psp2/kernel/rng.h>
#include <psp2/kernel/threadmgr.h>
#include <psp2/net/net.h>
#include <psp2/net/netctl.h>
#include <psp2/sysmodule.h>
#include <stdlib.h>
#include <string.h>

ps_client client;
net_phone net_phones[4];
static int search = -1, sock = -1;
static SceNetSockaddrIn phone;
static SceUID thread = -1, mutex = -1;
static volatile int running;

int net_init(void) {
    static uint8_t mem[1024 * 1024];
    sceSysmoduleLoadModule(SCE_SYSMODULE_NET);
    SceNetInitParam p = { mem, sizeof mem, 0 };
    int r = sceNetInit(&p);
    if (r < 0 && (unsigned)r != 0x80410110) app_log("sceNetInit 0x%08x", r); // 0x80410110: already running
    r = sceNetCtlInit();
    if (r < 0 && (unsigned)r != 0x80412102) app_log("sceNetCtlInit 0x%08x", r);
    mutex = sceKernelCreateMutex("ps_net", 0, 0, NULL);
    return 0;
}

int net_online(void) {
    int s = 0;
    return sceNetCtlInetGetState(&s) >= 0 && s == SCE_NETCTL_STATE_CONNECTED;
}

static SceNetSockaddrIn addr(uint32_t ip) {
    SceNetSockaddrIn a;
    memset(&a, 0, sizeof a);
    a.sin_len = sizeof a;
    a.sin_family = SCE_NET_AF_INET;
    a.sin_port = sceNetHtons(PS_PORT);
    a.sin_addr.s_addr = ip;
    return a;
}

static uint32_t info_ip(int what) {
    SceNetCtlInfo i;
    SceNetInAddr a = { 0 };
    memset(&i, 0, sizeof i);
    if (sceNetCtlInetGetInfo(what, &i) < 0) return 0;
    const char *s = what == SCE_NETCTL_INFO_GET_IP_ADDRESS ? i.ip_address : what == SCE_NETCTL_INFO_GET_NETMASK ? i.netmask : i.default_route;
    return sceNetInetPton(SCE_NET_AF_INET, s, &a) > 0 ? a.s_addr : 0;
}

void net_search(const uint8_t id[PS_ID], uint32_t manual_ip) {
    static uint32_t last;
    uint32_t now = now_ms();
    if (!net_online()) {
        if (search >= 0) { sceNetSocketClose(search); search = -1; }
        memset(net_phones, 0, sizeof net_phones);
        return;
    }
    if (search < 0) {
        int on = 1;
        search = sceNetSocket("ps_search", SCE_NET_AF_INET, SCE_NET_SOCK_DGRAM, SCE_NET_IPPROTO_UDP);
        if (search < 0) return;
        sceNetSetsockopt(search, SCE_NET_SOL_SOCKET, SCE_NET_SO_BROADCAST, &on, sizeof on);
        sceNetSetsockopt(search, SCE_NET_SOL_SOCKET, SCE_NET_SO_NBIO, &on, sizeof on);
        last = now - 1000;
    }
    if (now - last >= 1000) {
        uint8_t p[16];
        int n = ps_make_discover(p, id);
        uint32_t ip = info_ip(SCE_NETCTL_INFO_GET_IP_ADDRESS), mask = info_ip(SCE_NETCTL_INFO_GET_NETMASK);
        // The router is asked directly too: on the phone's own hotspot, the router is the phone.
        uint32_t to[4] = { 0xFFFFFFFF, ip && mask ? ip | ~mask : 0, info_ip(SCE_NETCTL_INFO_GET_DEFAULT_ROUTE), manual_ip };
        last = now;
        for (int i = 0; i < 4; i++) if (to[i]) {
            SceNetSockaddrIn a = addr(to[i]);
            sceNetSendto(search, p, n, 0, (SceNetSockaddr *)&a, sizeof a);
        }
    }
    for (int k = 0; k < 16; k++) {
        uint8_t b[256];
        char name[33];
        SceNetSockaddrIn from;
        unsigned int l = sizeof from;
        int n = sceNetRecvfrom(search, b, sizeof b, 0, (SceNetSockaddr *)&from, &l);
        if (n <= 0) break;
        if (!ps_parse_here(b, n, id, name)) continue;
        int slot = -1;
        for (int i = 3; i >= 0; i--) if (!net_phones[i].ip) slot = i;
        for (int i = 0; i < 4; i++) if (net_phones[i].ip == from.sin_addr.s_addr) slot = i;
        if (slot < 0) continue;
        net_phones[slot].ip = from.sin_addr.s_addr;
        net_phones[slot].seen = now;
        memcpy(net_phones[slot].name, name, sizeof name);
    }
    for (int i = 0; i < 4; i++) if (net_phones[i].ip && now - net_phones[i].seen > 4500) net_phones[i].ip = 0;
}

static void cb_send(void *u, const uint8_t *d, size_t n) { (void)u; sceNetSendto(sock, d, n, 0, (SceNetSockaddr *)&phone, sizeof phone); }
static int cb_video(void *u, const uint8_t *d, size_t n, int key) { (void)u; return video_submit(d, n, key); }
static void cb_audio(void *u, const int16_t *s, int n) { (void)u; audio_push(s, n); }
static void cb_lock(void *u, int on) { (void)u; if (on) sceKernelLockMutex(mutex, 1, NULL); else sceKernelUnlockMutex(mutex, 1); }

static int run(SceSize a, void *arg) {
    (void)a; (void)arg;
    static uint8_t b[2048];
    while (running) {
        SceNetSockaddrIn from;
        unsigned int l = sizeof from;
        int n = sceNetRecvfrom(sock, b, sizeof b, 0, (SceNetSockaddr *)&from, &l);
        uint32_t t = now_ms();
        if (n > 0 && from.sin_addr.s_addr == phone.sin_addr.s_addr) ps_client_packet(&client, b, n, t);
        else if (n < 0) sceKernelDelayThread(1000); // nothing waiting
        static uint32_t last;
        if (t != last) { last = t; ps_client_tick(&client, t); }
    }
    return 0;
}

int net_connect(uint32_t ip, const uint8_t id[PS_ID], const uint8_t psk[PS_KEY], int fps, int kbps) {
    static int ready;
    uint8_t nonce[PS_NONCE];
    if (!ready) {
        ps_callbacks cb = { NULL, cb_send, cb_video, cb_audio, cb_lock };
        if (ps_client_init(&client, &cb) < 0) return -1;
        ready = 1;
    }
    phone = addr(ip);
    sock = sceNetSocket("phoneshine", SCE_NET_AF_INET, SCE_NET_SOCK_DGRAM, SCE_NET_IPPROTO_UDP);
    if (sock < 0) { app_log("socket 0x%08x", sock); return sock; }
    int on = 1;
    sceNetSetsockopt(sock, SCE_NET_SOL_SOCKET, SCE_NET_SO_NBIO, &on, sizeof on);
    for (int size = 512 * 1024; size >= 64 * 1024; size /= 2)
        if (sceNetSetsockopt(sock, SCE_NET_SOL_SOCKET, SCE_NET_SO_RCVBUF, &size, sizeof size) >= 0) break;
    if (sceKernelGetRandomNumber(nonce, sizeof nonce) < 0) { sceNetSocketClose(sock); sock = -1; return -1; } // never reuse a nonce
    ps_client_start(&client, id, psk, nonce, fps, kbps, now_ms());
    running = 1;
    thread = sceKernelCreateThread("ps_net", run, 0x40, 0x10000, 0, SCE_KERNEL_CPU_MASK_USER_1, NULL); // 0x40 is the highest allowed
    if (thread < 0) { app_log("net thread 0x%08x", thread); running = 0; sceNetSocketClose(sock); sock = -1; return thread; }
    sceKernelStartThread(thread, 0, NULL);
    return 0;
}

void net_disconnect(void) {
    if (sock < 0) return;
    ps_client_stop(&client);
    running = 0;
    sceKernelWaitThreadEnd(thread, NULL, NULL);
    sceKernelDeleteThread(thread);
    thread = -1;
    sceKernelDelayThread(20000); // let the goodbye leave
    sceNetSocketClose(sock);
    sock = -1;
}
