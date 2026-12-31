// PhoneShine client protocol. Portable C: runs on the Vita and in the Linux tests.
#ifndef PS_PROTO_H
#define PS_PROTO_H
#include <stddef.h>
#include <stdint.h>

#define PS_PORT 47800
#define PS_KEY 32
#define PS_NONCE 16
#define PS_TAG 16
#define PS_ID 8
#define PS_CODE_LEN 12 // pairing code characters, without dashes

#define PS_MAX_DATAGRAM 1472
#define PS_FRAG 1300
#define PS_MAX_FRAME (384 * 1024)
#define PS_MAX_FRAGS (PS_MAX_FRAME / PS_FRAG + 1)
#define PS_SLOTS 6
#define PS_MAX_TOUCH 6
#define PS_AUDIO_SAMPLES 480

// Buttons. Same bits in host/core/phoneshine/core/Pad.java.
enum {
    PS_BTN_CROSS = 1 << 0, PS_BTN_CIRCLE = 1 << 1, PS_BTN_SQUARE = 1 << 2, PS_BTN_TRIANGLE = 1 << 3,
    PS_BTN_L1 = 1 << 4, PS_BTN_R1 = 1 << 5, PS_BTN_L2 = 1 << 6, PS_BTN_R2 = 1 << 7,
    PS_BTN_L3 = 1 << 8, PS_BTN_R3 = 1 << 9, PS_BTN_SELECT = 1 << 10, PS_BTN_START = 1 << 11,
    PS_BTN_UP = 1 << 12, PS_BTN_DOWN = 1 << 13, PS_BTN_LEFT = 1 << 14, PS_BTN_RIGHT = 1 << 15,
};
enum { PS_CMD_BACK = 1, PS_CMD_HOME = 2, PS_CMD_RECENTS = 3, PS_CMD_SWITCH_INPUT = 4 };
enum { PS_ERR_NONE = 0, PS_ERR_KEY = 1, PS_ERR_NOT_STARTED = 2, PS_ERR_BUSY = 3, PS_ERR_TIMEOUT = 4, PS_ERR_HOST_LEFT = 5 };
enum { PS_INPUT_NONE = 0, PS_INPUT_TOUCH = 1, PS_INPUT_GAMEPAD = 2 };

typedef struct { uint8_t id; uint16_t x, y; } ps_touch; // 0..65535 across the video
typedef struct {
    uint32_t buttons;
    uint8_t lx, ly, rx, ry; // 128 = centre
    uint8_t ntouch;
    ps_touch touch[PS_MAX_TOUCH];
} ps_input;

typedef enum { PS_IDLE, PS_CONNECTING, PS_CONNECTED, PS_CLOSED } ps_state;

typedef struct {
    void *user;
    void (*send)(void *user, const uint8_t *data, size_t len);
    // Complete access unit, in decode order. Return 0 if it could not be taken (a key frame is then requested).
    int (*video)(void *user, const uint8_t *data, size_t len, int key);
    void (*audio)(void *user, const int16_t *stereo, int samples);
    void (*lock)(void *user, int on);
} ps_callbacks;

typedef struct {
    int used;
    uint32_t frame;
    int count, got, key;
    uint32_t first_ms, nack_ms;
    int len;
    uint8_t have[PS_MAX_FRAGS];
    uint8_t *data;
} ps_slot;

typedef struct {
    ps_callbacks cb;
    uint8_t id[PS_ID], psk[PS_KEY], nc[PS_NONCE];
    uint8_t ktx[PS_KEY], krx[PS_KEY];
    uint64_t tx_ctr;
    volatile ps_state state;
    volatile int error;
    int req_fps, req_kbps;
    uint32_t start_ms, last_connect_ms, last_rx_ms, last_ping_ms, last_idr_ms;
    ps_slot slot[PS_SLOTS];
    uint32_t next_frame, newest;
    int need_key, seen_any;
    uint32_t input_seq, cmd_id;
    uint32_t audio_seq;
    // stats
    int rtt_ms, input_mode, audio_on;
    uint32_t lost_frames, lost_reported, bytes, frames, nacks;
} ps_client;

void ps_code_to_psk(const char *code, uint8_t psk[PS_KEY]);
void ps_random_to_code(const uint8_t rnd[PS_CODE_LEN * 2], char out[PS_CODE_LEN + 1]);

int ps_make_discover(uint8_t *out, const uint8_t id[PS_ID]);
// Returns 1 and the phone's name if the packet is an answer to our discovery.
int ps_parse_here(const uint8_t *p, size_t n, const uint8_t id[PS_ID], char name[33]);

int ps_client_init(ps_client *c, const ps_callbacks *cb); // allocates frame buffers
void ps_client_free(ps_client *c);
void ps_client_start(ps_client *c, const uint8_t id[PS_ID], const uint8_t psk[PS_KEY], const uint8_t nonce[PS_NONCE], int fps, int kbps, uint32_t now);
void ps_client_packet(ps_client *c, uint8_t *p, size_t n, uint32_t now);
void ps_client_tick(ps_client *c, uint32_t now); // call at least every ~5 ms
void ps_client_input(ps_client *c, const ps_input *in);
void ps_client_command(ps_client *c, int cmd);
void ps_client_request_key(ps_client *c);
void ps_client_stop(ps_client *c);

void ps_adpcm_decode(const uint8_t *in, int16_t *out, int samples);
#endif
