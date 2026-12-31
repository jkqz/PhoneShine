// See docs/PROTOCOL.md. All integers are little-endian.
#include "ps_proto.h"
#include <sodium.h>
#include <stdlib.h>
#include <string.h>

enum { T_VIDEO = 1, T_AUDIO = 2, T_PONG = 3, T_STATUS = 4, T_BYE = 5,
       T_INPUT = 16, T_NACK = 17, T_KEY = 18, T_PING = 19, T_CMD = 20, T_CBYE = 21 };

#define SEAL_HEAD 9
#define TIMEOUT_MS 5000
#define CONNECT_MS 8000
#define NACK_GUARD_MS 3
#define NACK_EVERY_MS 15
#define GIVE_UP_MS 120

static void w16(uint8_t *p, uint32_t v) { p[0] = v; p[1] = v >> 8; }
static void w32(uint8_t *p, uint32_t v) { w16(p, v); w16(p + 2, v >> 16); }
static uint32_t r16(const uint8_t *p) { return p[0] | p[1] << 8; }
static uint32_t r32(const uint8_t *p) { return r16(p) | r16(p + 2) << 16; }

static const char ALPHABET[] = "ABCDEFGHJKMNPQRSTVWXYZ23456789"; // 30 symbols, none easily confused
static const uint8_t MAGIC[4] = { 'P', 'S', 'H', '1' };

void ps_random_to_code(const uint8_t rnd[PS_CODE_LEN * 2], char out[PS_CODE_LEN + 1]) {
    for (int i = 0; i < PS_CODE_LEN; i++) out[i] = ALPHABET[r16(rnd + i * 2) % 30];
    out[PS_CODE_LEN] = 0;
}

// PBKDF2-HMAC-SHA256, one block, 20000 rounds.
void ps_code_to_psk(const char *code, uint8_t psk[PS_KEY]) {
    static const char salt[] = "PhoneShine pairing v1\0\0\0\1";
    uint8_t u[32];
    crypto_auth_hmacsha256_state base, st;
    crypto_auth_hmacsha256_init(&base, (const uint8_t *)code, strlen(code));
    st = base;
    crypto_auth_hmacsha256_update(&st, (const uint8_t *)salt, sizeof salt - 1);
    crypto_auth_hmacsha256_final(&st, u);
    memcpy(psk, u, 32);
    for (int i = 1; i < 20000; i++) {
        st = base;
        crypto_auth_hmacsha256_update(&st, u, 32);
        crypto_auth_hmacsha256_final(&st, u);
        for (int j = 0; j < 32; j++) psk[j] ^= u[j];
    }
}

static void mac(const uint8_t *key, const uint8_t *m, size_t n, uint8_t out[32]) {
    crypto_auth_hmacsha256_state st;
    crypto_auth_hmacsha256_init(&st, key, PS_KEY);
    crypto_auth_hmacsha256_update(&st, m, n);
    crypto_auth_hmacsha256_final(&st, out);
}

int ps_make_discover(uint8_t *out, const uint8_t id[PS_ID]) {
    memcpy(out, MAGIC, 4);
    out[4] = 'D';
    memcpy(out + 5, id, PS_ID);
    return 5 + PS_ID;
}

int ps_parse_here(const uint8_t *p, size_t n, const uint8_t id[PS_ID], char name[33]) {
    if (n < 14 || memcmp(p, MAGIC, 4) || p[4] != 'H' || memcmp(p + 5, id, PS_ID)) return 0;
    size_t l = p[13];
    if (l > 32 || n < 14 + l) return 0;
    for (size_t i = 0; i < l; i++) name[i] = p[14 + i] >= 32 && p[14 + i] < 127 ? p[14 + i] : '?';
    name[l] = 0;
    return 1;
}

int ps_client_init(ps_client *c, const ps_callbacks *cb) {
    memset(c, 0, sizeof *c);
    c->cb = *cb;
    for (int i = 0; i < PS_SLOTS; i++)
        if (!(c->slot[i].data = malloc(PS_MAX_FRAGS * PS_FRAG))) { ps_client_free(c); return -1; }
    return 0;
}

void ps_client_free(ps_client *c) {
    for (int i = 0; i < PS_SLOTS; i++) { free(c->slot[i].data); c->slot[i].data = NULL; }
}

static void sealed(ps_client *c, const uint8_t *in, size_t n) {
    uint8_t out[256], nonce[12] = { 0 };
    if (n + SEAL_HEAD + PS_TAG > sizeof out) return;
    c->cb.lock(c->cb.user, 1);
    uint64_t ctr = ++c->tx_ctr;
    out[0] = 'S';
    w32(out + 1, (uint32_t)ctr);
    w32(out + 5, (uint32_t)(ctr >> 32));
    memcpy(nonce + 4, out + 1, 8);
    crypto_aead_chacha20poly1305_ietf_encrypt(out + SEAL_HEAD, NULL, in, n, out, SEAL_HEAD, NULL, nonce, c->ktx);
    c->cb.send(c->cb.user, out, n + SEAL_HEAD + PS_TAG);
    c->cb.lock(c->cb.user, 0);
}

static void send_connect(ps_client *c) {
    uint8_t p[64], tag[32];
    memcpy(p, MAGIC, 4);
    p[4] = 'C';
    memcpy(p + 5, c->id, PS_ID);
    memcpy(p + 13, c->nc, PS_NONCE);
    p[29] = c->req_fps;
    w16(p + 30, c->req_kbps);
    mac(c->psk, p, 32, tag);
    memcpy(p + 32, tag, PS_TAG);
    c->cb.send(c->cb.user, p, 32 + PS_TAG);
}

void ps_client_start(ps_client *c, const uint8_t id[PS_ID], const uint8_t psk[PS_KEY], const uint8_t nonce[PS_NONCE], int fps, int kbps, uint32_t now) {
    memcpy(c->id, id, PS_ID);
    memcpy(c->psk, psk, PS_KEY);
    memcpy(c->nc, nonce, PS_NONCE);
    c->req_fps = fps;
    c->req_kbps = kbps;
    c->tx_ctr = 0;
    c->error = 0;
    c->need_key = 1;
    c->seen_any = 0;
    c->next_frame = c->newest = 0;
    c->input_seq = c->audio_seq = 0;
    c->rtt_ms = c->input_mode = c->audio_on = 0;
    c->lost_frames = c->lost_reported = c->bytes = c->frames = c->nacks = 0;
    for (int i = 0; i < PS_SLOTS; i++) c->slot[i].used = 0;
    c->start_ms = c->last_connect_ms = c->last_ping_ms = c->last_idr_ms = now;
    c->state = PS_CONNECTING;
    send_connect(c);
}

void ps_client_request_key(ps_client *c) { c->need_key = 1; }

static ps_slot *find(ps_client *c, uint32_t frame) {
    for (int i = 0; i < PS_SLOTS; i++)
        if (c->slot[i].used && c->slot[i].frame == frame) return &c->slot[i];
    return NULL;
}

static void deliver(ps_client *c, ps_slot *s) {
    if (c->cb.video(c->cb.user, s->data, s->len, s->key)) {
        c->frames++;
        if (s->key) c->need_key = 0;
    } else {
        c->lost_frames++;
        c->need_key = 1;
    }
    c->next_frame = s->frame + 1;
    s->used = 0;
}

static void drop_before(ps_client *c, uint32_t frame) {
    for (int i = 0; i < PS_SLOTS; i++)
        if (c->slot[i].used && (int32_t)(c->slot[i].frame - frame) < 0) c->slot[i].used = 0;
}

static void drain(ps_client *c) {
    for (;;) {
        if (c->need_key) { // only a key frame can restart the picture
            ps_slot *k = NULL;
            for (int i = 0; i < PS_SLOTS; i++) {
                ps_slot *s = &c->slot[i];
                if (s->used && s->key && s->got == s->count && (!k || (int32_t)(s->frame - k->frame) > 0)) k = s;
            }
            if (!k) return;
            uint32_t f = k->frame;
            deliver(c, k);
            drop_before(c, f);
            if (c->need_key) return;
            continue;
        }
        ps_slot *s = find(c, c->next_frame);
        if (!s || s->got != s->count) return;
        deliver(c, s);
    }
}

static void on_video(ps_client *c, const uint8_t *p, size_t n, uint32_t now) {
    if (n < 10) return;
    uint32_t frame = r32(p);
    int idx = r16(p + 4), count = r16(p + 6), key = p[8] & 1;
    const uint8_t *d = p + 9;
    int len = n - 9;
    if (!count || count > PS_MAX_FRAGS || idx >= count || len > PS_FRAG || (idx < count - 1 && len != PS_FRAG)) return;
    if (!c->seen_any) { c->seen_any = 1; c->next_frame = c->newest = frame; }
    if ((int32_t)(frame - c->next_frame) < 0) return;
    if ((int32_t)(frame - c->newest) > 0) c->newest = frame;
    ps_slot *s = find(c, frame);
    if (!s) {
        ps_slot *old = NULL;
        for (int i = 0; i < PS_SLOTS && !s; i++) {
            if (!c->slot[i].used) s = &c->slot[i];
            else if (!old || (int32_t)(c->slot[i].frame - old->frame) < 0) old = &c->slot[i];
        }
        if (!s) { // every slot busy: we are too far behind
            if ((int32_t)(frame - old->frame) < 0) return;
            s = old;
            if (!c->need_key) c->lost_frames++;
            c->need_key = 1;
            c->next_frame = old->frame + 1;
        }
        s->used = 1;
        s->frame = frame;
        s->count = count;
        s->got = 0;
        s->key = key;
        s->len = 0;
        s->first_ms = s->nack_ms = now;
        memset(s->have, 0, count);
    }
    if (s->count < 0) { // placeholder made when the whole frame went missing
        s->count = count;
        s->key = key;
        memset(s->have, 0, count);
    }
    if (s->count != count || s->have[idx]) return;
    memcpy(s->data + idx * PS_FRAG, d, len);
    s->have[idx] = 1;
    s->got++;
    if (idx == count - 1) s->len = idx * PS_FRAG + len;
    if (s->got == s->count) drain(c);
}

static void nack(ps_client *c, uint32_t frame, ps_slot *s, int limit) {
    uint8_t p[6 + 2 * 60];
    int n = 0;
    p[0] = T_NACK;
    w32(p + 1, frame);
    if (s) for (int i = 0; i < limit && n < 60; i++) if (!s->have[i]) { w16(p + 6 + 2 * n, i); n++; }
    if (s && !n) return;
    p[5] = n; // 0 = whole frame
    sealed(c, p, 6 + 2 * n);
    c->nacks++;
}

// Ask for missing parts of one frame, if it is time to.
static void chase(ps_client *c, ps_slot *s, uint32_t now) {
    uint32_t wait = s->nack_ms == s->first_ms ? NACK_GUARD_MS : NACK_EVERY_MS;
    if (now - s->nack_ms < wait) return;
    if (s->count < 0) nack(c, s->frame, NULL, 0);
    else if (s->frame != c->newest || now - s->first_ms > 20) nack(c, s->frame, s, s->count);
    else { // still arriving: only ask for holes
        int last = 0, holes = 0;
        for (int i = 0; i < s->count; i++) if (s->have[i]) last = i;
        for (int i = 0; i < last; i++) if (!s->have[i]) holes = 1;
        if (!holes) return;
        nack(c, s->frame, s, last);
    }
    s->nack_ms = now == s->first_ms ? now + 1 : now;
}

void ps_client_tick(ps_client *c, uint32_t now) {
    if (c->state == PS_CONNECTING) {
        if (now - c->start_ms > CONNECT_MS) { c->error = c->error ? c->error : PS_ERR_TIMEOUT; c->state = PS_CLOSED; }
        else if (now - c->last_connect_ms > 300) { c->last_connect_ms = now; send_connect(c); }
        return;
    }
    if (c->state != PS_CONNECTED) return;
    if (now - c->last_rx_ms > TIMEOUT_MS) { c->error = PS_ERR_TIMEOUT; c->state = PS_CLOSED; return; }

    if (now - c->last_ping_ms >= 500) {
        uint8_t p[7];
        uint32_t lost = c->lost_frames - c->lost_reported;
        c->last_ping_ms = now;
        c->lost_reported = c->lost_frames;
        p[0] = T_PING;
        w32(p + 1, now);
        w16(p + 5, lost > 65535 ? 65535 : lost);
        sealed(c, p, 7);
    }

    if (!c->need_key && c->seen_any) {
        // Ask again for whatever blocks the next frames.
        for (uint32_t f = c->next_frame; (int32_t)(c->newest - f) >= 0; f++) {
            ps_slot *s = find(c, f);
            if (s && s->got == s->count) continue;
            if (!s) {
                // Nothing of this frame arrived, but a newer one did.
                ps_slot *spare = NULL;
                for (int i = 0; i < PS_SLOTS; i++) if (!c->slot[i].used) spare = &c->slot[i];
                if (!spare) break;
                s = spare;
                s->used = 1; s->frame = f; s->count = -1; s->got = 0; s->key = 0; s->len = 0;
                s->first_ms = now; s->nack_ms = now - NACK_EVERY_MS + NACK_GUARD_MS;
                continue;
            }
            if (now - s->first_ms > GIVE_UP_MS) {
                c->lost_frames++;
                c->need_key = 1;
                break;
            }
            chase(c, s, now);
        }
    }
    if (c->need_key) // a key frame on its way is worth repairing too
        for (int i = 0; i < PS_SLOTS; i++)
            if (c->slot[i].used && c->slot[i].key && c->slot[i].got < c->slot[i].count) chase(c, &c->slot[i], now);
    if (c->need_key && now - c->last_idr_ms >= 100) {
        uint8_t p = T_KEY;
        c->last_idr_ms = now;
        sealed(c, &p, 1);
    }
}

void ps_client_packet(ps_client *c, uint8_t *p, size_t n, uint32_t now) {
    if (c->state == PS_CONNECTING && n >= 5 && !memcmp(p, MAGIC, 4)) {
        if (p[4] == 'E' && n >= 14 && !memcmp(p + 5, c->id, PS_ID)) {
            // Not authenticated, so it only explains a later timeout.
            if (p[13] >= 1 && p[13] <= 3) c->error = p[13];
        } else if (p[4] == 'A' && n == 45 + PS_TAG && !memcmp(p + 5, c->id, PS_ID) && !memcmp(p + 13, c->nc, PS_NONCE)) {
            uint8_t tag[32], m[8 + 2 * PS_NONCE];
            mac(c->psk, p, 45, tag);
            if (sodium_memcmp(tag, p + 45, PS_TAG)) return;
            memcpy(m + 8, c->nc, PS_NONCE);
            memcpy(m + 8 + PS_NONCE, p + 29, PS_NONCE);
            memcpy(m, "psh1 c2h", 8);
            mac(c->psk, m, sizeof m, c->ktx);
            memcpy(m, "psh1 h2c", 8);
            mac(c->psk, m, sizeof m, c->krx);
            c->error = 0;
            c->last_rx_ms = now;
            c->last_ping_ms = c->last_idr_ms = now - 1000; // first sealed packet confirms the session
            c->state = PS_CONNECTED;
            ps_client_tick(c, now);
        }
        return;
    }
    if (c->state != PS_CONNECTED || n < SEAL_HEAD + PS_TAG + 1 || p[0] != 'S') return;
    uint8_t nonce[12] = { 0 };
    memcpy(nonce + 4, p + 1, 8);
    uint8_t *m = p + SEAL_HEAD; // decrypts in place
    unsigned long long ml;
    if (crypto_aead_chacha20poly1305_ietf_decrypt(m, &ml, NULL, p + SEAL_HEAD, n - SEAL_HEAD, p, SEAL_HEAD, nonce, c->krx)) return;
    c->last_rx_ms = now;
    c->bytes += n;
    switch (m[0]) {
    case T_VIDEO: on_video(c, m + 1, ml - 1, now); break;
    case T_AUDIO:
        if (ml == 1 + 4 + 8 + PS_AUDIO_SAMPLES) {
            uint32_t seq = r32(m + 1);
            if (c->audio_seq && (int32_t)(seq - c->audio_seq) <= 0) break;
            c->audio_seq = seq;
            int16_t pcm[PS_AUDIO_SAMPLES * 2];
            ps_adpcm_decode(m + 5, pcm, PS_AUDIO_SAMPLES);
            c->cb.audio(c->cb.user, pcm, PS_AUDIO_SAMPLES);
        }
        break;
    case T_PONG: if (ml >= 5) c->rtt_ms = now - r32(m + 1); break;
    case T_STATUS: if (ml >= 3) { c->input_mode = m[1]; c->audio_on = m[2]; } break;
    case T_BYE: c->error = PS_ERR_HOST_LEFT; c->state = PS_CLOSED; break;
    }
}

void ps_client_input(ps_client *c, const ps_input *in) {
    uint8_t p[14 + 5 * PS_MAX_TOUCH];
    if (c->state != PS_CONNECTED) return;
    int nt = in->ntouch > PS_MAX_TOUCH ? PS_MAX_TOUCH : in->ntouch;
    p[0] = T_INPUT;
    w32(p + 1, ++c->input_seq);
    w32(p + 5, in->buttons);
    p[9] = in->lx; p[10] = in->ly; p[11] = in->rx; p[12] = in->ry;
    p[13] = nt;
    for (int i = 0; i < nt; i++) {
        p[14 + 5 * i] = in->touch[i].id;
        w16(p + 15 + 5 * i, in->touch[i].x);
        w16(p + 17 + 5 * i, in->touch[i].y);
    }
    sealed(c, p, 14 + 5 * nt);
}

void ps_client_command(ps_client *c, int cmd) {
    uint8_t p[6] = { T_CMD, (uint8_t)cmd };
    if (c->state != PS_CONNECTED) return;
    w32(p + 2, ++c->cmd_id);
    for (int i = 0; i < 3; i++) sealed(c, p, 6); // the phone runs each id once
}

void ps_client_stop(ps_client *c) {
    if (c->state == PS_CONNECTED) { uint8_t p = T_CBYE; for (int i = 0; i < 3; i++) sealed(c, &p, 1); }
    c->state = PS_IDLE;
}

// IMA ADPCM, stereo. Block: per channel {s16 predictor, u8 index, u8 0}, then one byte per sample pair (L low nibble).
static const int16_t STEP[89] = {
    7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
    130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060,
    1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484,
    7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767 };
static const int8_t INDEX[8] = { -1, -1, -1, -1, 2, 4, 6, 8 };

void ps_adpcm_decode(const uint8_t *in, int16_t *out, int samples) {
    int pred[2], idx[2];
    for (int ch = 0; ch < 2; ch++) {
        pred[ch] = (int16_t)r16(in + 4 * ch);
        idx[ch] = in[4 * ch + 2] > 88 ? 88 : in[4 * ch + 2];
    }
    in += 8;
    for (int i = 0; i < samples; i++)
        for (int ch = 0; ch < 2; ch++) {
            int n = ch ? in[i] >> 4 : in[i] & 15, step = STEP[idx[ch]];
            int d = step >> 3;
            if (n & 1) d += step >> 2;
            if (n & 2) d += step >> 1;
            if (n & 4) d += step;
            pred[ch] += n & 8 ? -d : d;
            if (pred[ch] > 32767) pred[ch] = 32767;
            if (pred[ch] < -32768) pred[ch] = -32768;
            idx[ch] += INDEX[n & 7];
            if (idx[ch] < 0) idx[ch] = 0;
            if (idx[ch] > 88) idx[ch] = 88;
            out[2 * i + ch] = pred[ch];
        }
}
