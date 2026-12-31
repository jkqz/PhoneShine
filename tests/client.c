// Linux client built on the Vita's protocol code. Args: port code seconds loss% out.h264 out.pcm
#include "../vita/core/ps_proto.h"
#include <arpa/inet.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>
static int fd, loss; static struct sockaddr_in to; static FILE *fv, *fa; static int bad_order, keys;
static uint32_t ms(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1000u + t.tv_nsec / 1000000; }
static int lose(void) { return rand() % 1000 < loss; }
static void tx(void *u, const uint8_t *d, size_t n) { (void)u; if (!lose()) sendto(fd, d, n, 0, (void *)&to, sizeof to); }
static int video(void *u, const uint8_t *d, size_t n, int k) { (void)u; keys += k; fwrite(d, 1, n, fv); return 1; }
static void audio(void *u, const int16_t *s, int n) { (void)u; fwrite(s, 4, n, fa); }
static void lock(void *u, int on) { (void)u; (void)on; }
int main(int c, char **a) {
    (void)c; (void)bad_order;
    uint8_t id[8] = { 1, 2, 3 }, psk[32], nonce[16], b[2048]; char name[33];
    srand(7); loss = atof(a[4]) * 10; fv = fopen(a[5], "wb"); fa = fopen(a[6], "wb");
    FILE *r = fopen("/dev/urandom", "rb"); if (fread(nonce, 1, 16, r) != 16) return 9;
    fd = socket(AF_INET, SOCK_DGRAM, 0); int sz = 1 << 20; setsockopt(fd, SOL_SOCKET, SO_RCVBUF, &sz, sizeof sz);
    to.sin_family = AF_INET; to.sin_port = htons(atoi(a[1])); to.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    int l = loss; loss = 0; tx(0, b, ps_make_discover(b, id));
    int n = recv(fd, b, sizeof b, 0); printf("found %s\n", ps_parse_here(b, n, id, name) ? name : "NO"); loss = l;
    ps_code_to_psk(a[2], psk);
    ps_client cl; ps_callbacks cb = { 0, tx, video, audio, lock }; ps_client_init(&cl, &cb);
    uint32_t t0 = ms(), t = t0, li = 0; int cmd = 0;
    ps_client_start(&cl, id, psk, nonce, 60, 6000, t0);
    while (t - t0 < (uint32_t)atoi(a[3]) * 1000 && cl.state != PS_CLOSED) {
        struct pollfd p = { fd, POLLIN, 0 }; poll(&p, 1, 2); t = ms();
        while ((n = recv(fd, b, sizeof b, MSG_DONTWAIT)) > 0) if (!lose()) ps_client_packet(&cl, b, n, t);
        ps_client_tick(&cl, t);
        if (t - li > 100) { li = t; ps_input in = { PS_BTN_CROSS, 10, 128, 128, 128, 1, { { 3, 32768, 32768 } } }; ps_client_input(&cl, &in); }
        if (!cmd && t - t0 > 1000) { cmd = 1; ps_client_command(&cl, PS_CMD_HOME); }
    }
    printf("state %d error %d frames %u keys %d lost %u nacks %u rtt %d mode %d audio %d seconds %.1f\n", cl.state, cl.error, cl.frames, keys, cl.lost_frames, cl.nacks, cl.rtt_ms, cl.input_mode, cl.audio_on, (t - t0) / 1000.0);
    ps_client_stop(&cl); ps_client_free(&cl); fclose(fv); fclose(fa); return 0;
}
