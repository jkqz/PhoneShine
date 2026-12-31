#include "app.h"
#include <psp2/apputil.h>
#include <psp2/ctrl.h>
#include <psp2/io/fcntl.h>
#include <psp2/io/stat.h>
#include <psp2/kernel/processmgr.h>
#include <psp2/kernel/rng.h>
#include <psp2/kernel/threadmgr.h>
#include <psp2/power.h>
#include <psp2/system_param.h>
#include <psp2/touch.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

int _newlib_heap_size_user = 48 * 1024 * 1024;

#define DIR "ux0:data/PhoneShine"
#define BG RGBA8(14, 20, 36, 255)
#define CARD RGBA8(25, 34, 58, 255)
#define LIT RGBA8(44, 62, 104, 255)
#define TEXT RGBA8(234, 240, 255, 255)
#define DIM RGBA8(159, 176, 208, 255)
#define BLUE RGBA8(92, 200, 255, 255)
#define GOLD RGBA8(255, 209, 102, 255)

static struct {
    uint8_t id[PS_ID];
    char code[PS_CODE_LEN + 1];
    int fps, mbps, swap, rear, stats, yuv;
    uint8_t ip[4];
} cfg;
static uint8_t psk[PS_KEY];
static vita2d_font *font;
static SceCtrlData pad, old;
static uint32_t pressed;
static uint32_t ok_button = SCE_CTRL_CROSS, back_button = SCE_CTRL_CIRCLE;
static SceTouchData front, rear;
static int tapped, tap_x, tap_y;
static char notice[160];

uint32_t now_ms(void) { return (uint32_t)(sceKernelGetSystemTimeWide() / 1000); }

void app_log(const char *fmt, ...) {
    char b[256];
    va_list v;
    va_start(v, fmt);
    int n = vsnprintf(b, sizeof b - 1, fmt, v);
    va_end(v);
    if (n > (int)sizeof b - 2) n = sizeof b - 2;
    b[n++] = '\n';
    SceUID f = sceIoOpen(DIR "/log.txt", SCE_O_WRONLY | SCE_O_CREAT | SCE_O_APPEND, 0666);
    if (f >= 0) { sceIoWrite(f, b, n); sceIoClose(f); }
}

// --- settings ---

static void save(void) {
    char b[256];
    int n = 0;
    for (int i = 0; i < PS_ID; i++) n += snprintf(b + n, sizeof b - n, "%02x", cfg.id[i]);
    n += snprintf(b + n, sizeof b - n, " %s %d %d %d %d %d %d.%d.%d.%d %d\n", cfg.code, cfg.fps, cfg.mbps, cfg.swap, cfg.rear, cfg.stats,
                  cfg.ip[0], cfg.ip[1], cfg.ip[2], cfg.ip[3], cfg.yuv);
    SceUID f = sceIoOpen(DIR "/settings.txt", SCE_O_WRONLY | SCE_O_CREAT | SCE_O_TRUNC, 0666);
    if (f >= 0) { sceIoWrite(f, b, n); sceIoClose(f); }
}

static void new_code(void) {
    uint8_t r[PS_CODE_LEN * 2];
    sceKernelGetRandomNumber(r, sizeof r);
    ps_random_to_code(r, cfg.code);
    ps_code_to_psk(cfg.code, psk);
    save();
}

static void load(void) {
    char b[256] = { 0 }, id[17] = { 0 };
    int ip[4], ok = 0;
    sceIoMkdir("ux0:data", 0777);
    sceIoMkdir(DIR, 0777);
    sceIoRemove(DIR "/log.txt");
    cfg.fps = 60; cfg.mbps = 6; cfg.rear = 1;
    SceUID f = sceIoOpen(DIR "/settings.txt", SCE_O_RDONLY, 0);
    if (f >= 0) { sceIoRead(f, b, sizeof b - 1); sceIoClose(f); }
    if (sscanf(b, "%16s %12s %d %d %d %d %d %d.%d.%d.%d %d", id, cfg.code, &cfg.fps, &cfg.mbps, &cfg.swap, &cfg.rear, &cfg.stats,
               &ip[0], &ip[1], &ip[2], &ip[3], &cfg.yuv) == 12 && strlen(id) == 16 && strlen(cfg.code) == PS_CODE_LEN) {
        ok = 1;
        for (int i = 0; i < PS_ID; i++) { unsigned v; if (sscanf(id + 2 * i, "%2x", &v) != 1) ok = 0; else cfg.id[i] = v; }
        for (int i = 0; i < 4; i++) cfg.ip[i] = ip[i];
        if (cfg.fps != 30) cfg.fps = 60;
        if (cfg.mbps < 2 || cfg.mbps > 12) cfg.mbps = 6;
    }
    if (ok) ps_code_to_psk(cfg.code, psk);
    else { sceKernelGetRandomNumber(cfg.id, PS_ID); new_code(); }
}

// --- drawing and input helpers ---

static int px(float size) { return (int)(size * 19 + 0.5f); }
static int width(float size, const char *s) { return vita2d_font_text_width(font, px(size), s); }
static void text(int x, int y, unsigned color, float size, const char *s) { vita2d_font_draw_text(font, x, y, color, px(size), s); }
static void center(int y, unsigned color, float size, const char *s) { text((SCREEN_W - width(size, s)) / 2, y, color, size, s); }

static void read_input(void) {
    static int down;
    old = pad;
    sceCtrlPeekBufferPositive(0, &pad, 1);
    // The left stick also moves through menus.
    uint32_t b = pad.buttons, o = old.buttons;
    if (pad.ly < 50) b |= SCE_CTRL_UP;
    if (pad.ly > 205) b |= SCE_CTRL_DOWN;
    if (old.ly < 50) o |= SCE_CTRL_UP;
    if (old.ly > 205) o |= SCE_CTRL_DOWN;
    pressed = b & ~o;
    memset(&front, 0, sizeof front);
    memset(&rear, 0, sizeof rear);
    sceTouchPeek(SCE_TOUCH_PORT_FRONT, &front, 1);
    sceTouchPeek(SCE_TOUCH_PORT_BACK, &rear, 1);
    tapped = down && !front.reportNum; // on release, at the last place touched
    down = front.reportNum > 0;
    if (down) { tap_x = front.report[0].x / 2; tap_y = front.report[0].y / 2; }
}

// Highlights and taps for a list of rows. Returns the chosen row or -1.
static int choose(int *sel, int n, int x, int y, int w, int h) {
    if (pressed & SCE_CTRL_UP) *sel = (*sel + n - 1) % n;
    if (pressed & SCE_CTRL_DOWN) *sel = (*sel + 1) % n;
    if (*sel >= n) *sel = n - 1;
    if (tapped && tap_x >= x && tap_x < x + w && tap_y >= y && tap_y < y + n * h) { *sel = (tap_y - y) / h; return *sel; }
    return pressed & ok_button ? *sel : -1;
}

static void row(int x, int y, int w, int h, int lit, const char *left, const char *right) {
    vita2d_draw_rectangle(x, y + 2, w, h - 4, lit ? LIT : CARD);
    if (lit) vita2d_draw_rectangle(x, y + 2, 4, h - 4, BLUE);
    text(x + 18, y + h / 2 + 7, TEXT, 1.0f, left);
    if (right) text(x + w - 18 - width(1.0f, right), y + h / 2 + 7, GOLD, 1.0f, right);
}

// --- typing the phone's address ---

static void address_screen(void) {
    int pos = 0, d[12];
    for (int i = 0; i < 4; i++) { d[3 * i] = cfg.ip[i] / 100; d[3 * i + 1] = cfg.ip[i] / 10 % 10; d[3 * i + 2] = cfg.ip[i] % 10; }
    if (!cfg.ip[0]) { int s[12] = { 1, 9, 2, 1, 6, 8, 0, 4, 3, 0, 0, 1 }; memcpy(d, s, sizeof d); }
    for (;;) {
        read_input();
        if (pressed & SCE_CTRL_LEFT) pos = (pos + 11) % 12;
        if (pressed & SCE_CTRL_RIGHT) pos = (pos + 1) % 12;
        if (pressed & SCE_CTRL_UP) d[pos] = (d[pos] + 1) % 10;
        if (pressed & SCE_CTRL_DOWN) d[pos] = (d[pos] + 9) % 10;
        if (pressed & back_button) return;
        int v[4], bad = 0;
        for (int i = 0; i < 4; i++) { v[i] = d[3 * i] * 100 + d[3 * i + 1] * 10 + d[3 * i + 2]; bad |= v[i] > 255; }
        if ((pressed & ok_button) && !bad) { for (int i = 0; i < 4; i++) cfg.ip[i] = v[i]; save(); return; }
        vita2d_start_drawing();
        vita2d_clear_screen();
        center(130, TEXT, 1.3f, "Phone address");
        center(170, DIM, 1.0f, "PhoneShine on the phone shows it after you press Start there.");
        for (int i = 0; i < 12; i++) {
            char c[2] = { '0' + d[i], 0 };
            int x = 190 + i * 45 + i / 3 * 20;
            if (i == pos) vita2d_draw_rectangle(x - 8, 240, 36, 58, LIT);
            text(x, 284, v[i / 3] > 255 ? RGBA8(255, 110, 110, 255) : TEXT, 1.6f, c);
            if (i % 3 == 2 && i < 11) text(x + 38, 284, DIM, 1.6f, ".");
        }
        center(400, DIM, 1.0f, "Left / Right: move     Up / Down: change     Confirm: save     Back: cancel");
        vita2d_end_drawing();
        vita2d_swap_buffers();
    }
}

// --- streaming ---

static uint32_t rear_buttons(void) {
    static struct { int id; uint32_t b; } held[8]; // a finger keeps the button it landed on
    static int n;
    int m = 0;
    uint32_t all = 0;
    typeof(held[0]) next[8];
    for (int i = 0; cfg.rear && i < (int)rear.reportNum && i < 8; i++) {
        int id = rear.report[i].id;
        uint32_t b = 0;
        for (int k = 0; k < n; k++) if (held[k].id == id) b = held[k].b;
        if (!b) {
            int right = rear.report[i].x >= 960, low = rear.report[i].y >= 498;
            uint32_t up = cfg.swap ? (right ? PS_BTN_R2 : PS_BTN_L2) : (right ? PS_BTN_R1 : PS_BTN_L1);
            b = !low ? up : cfg.rear == 2 ? (right ? PS_BTN_R3 : PS_BTN_L3) : up;
        }
        next[m].id = id;
        next[m++].b = b;
        all |= b;
    }
    memcpy(held, next, sizeof held);
    n = m;
    return all;
}

static void gather(ps_input *in, int blocked) {
    static const uint32_t map[][2] = {
        { SCE_CTRL_CROSS, PS_BTN_CROSS }, { SCE_CTRL_CIRCLE, PS_BTN_CIRCLE }, { SCE_CTRL_SQUARE, PS_BTN_SQUARE }, { SCE_CTRL_TRIANGLE, PS_BTN_TRIANGLE },
        { SCE_CTRL_SELECT, PS_BTN_SELECT }, { SCE_CTRL_START, PS_BTN_START }, { SCE_CTRL_UP, PS_BTN_UP }, { SCE_CTRL_DOWN, PS_BTN_DOWN },
        { SCE_CTRL_LEFT, PS_BTN_LEFT }, { SCE_CTRL_RIGHT, PS_BTN_RIGHT } };
    memset(in, 0, sizeof *in);
    in->lx = in->ly = in->rx = in->ry = 128;
    uint32_t back = rear_buttons();
    if (blocked) return;
    for (unsigned i = 0; i < sizeof map / sizeof map[0]; i++) if (pad.buttons & map[i][0]) in->buttons |= map[i][1];
    // Shoulders are L2/R2 unless swapped: Roblox uses R2 for the tool in your hand.
    if (pad.buttons & SCE_CTRL_LTRIGGER) in->buttons |= cfg.swap ? PS_BTN_L1 : PS_BTN_L2;
    if (pad.buttons & SCE_CTRL_RTRIGGER) in->buttons |= cfg.swap ? PS_BTN_R1 : PS_BTN_R2;
    in->buttons |= back;
    in->lx = pad.lx; in->ly = pad.ly; in->rx = pad.rx; in->ry = pad.ry;
    for (int i = 0; i < (int)front.reportNum && in->ntouch < PS_MAX_TOUCH; i++) {
        ps_touch *t = &in->touch[in->ntouch++];
        int x = front.report[i].x, y = front.report[i].y;
        t->id = front.report[i].id;
        t->x = (x < 0 ? 0 : x > 1919 ? 1919 : x) * 65535 / 1919;
        t->y = (y < 0 ? 0 : y > 1087 ? 1087 : y) * 65535 / 1087;
    }
}

static const char *why(int e) {
    switch (e) {
    case PS_ERR_KEY: return "The phone does not know this Vita. Enter the pairing code shown here in the phone app.";
    case PS_ERR_NOT_STARTED: return "The phone is not sharing yet. Press Start in PhoneShine on the phone.";
    case PS_ERR_BUSY: return "The phone is busy.";
    case PS_ERR_HOST_LEFT: return "Sharing was stopped on the phone.";
    default: return "No answer from the phone. Check that both are on the same Wi-Fi.";
    }
}

static void stream(uint32_t ip) {
    static const char *items[] = { "Back to the game", "Phone: Back", "Phone: Home", "Phone: Recent apps", "Switch touch / controller", "Show connection info", "Disconnect" };
    int menu = 0, sel = 0, was = 0, quit = 0, hold = 0, release = 0;
    uint32_t lost = 0, last_input = 0, last_stat = 0, since = now_ms();
    int kbps = 0;
    ps_input prev = { 0 };
    notice[0] = 0;
    if (video_start(cfg.yuv) < 0) { snprintf(notice, sizeof notice, "The video decoder did not start. Close other apps and try again. Details are in " DIR "/log.txt"); return; }
    audio_start();
    if (net_connect(ip, cfg.id, psk, cfg.fps, cfg.mbps * 1000) < 0) { snprintf(notice, sizeof notice, "Could not open a connection."); quit = 1; }
    while (!quit) {
        uint32_t now = now_ms();
        read_input();
        sceKernelPowerTick(SCE_KERNEL_POWER_TICK_DISABLE_AUTO_SUSPEND);
        sceKernelPowerTick(SCE_KERNEL_POWER_TICK_DISABLE_OLED_OFF);
        if (client.state == PS_CONNECTED) { if (!was) since = now; was = 1; lost = 0; }
        if (client.state == PS_CLOSED) {
            int e = client.error;
            if (!lost) lost = now;
            // A dropped Wi-Fi link or a nap of the Vita: keep trying for a while.
            if (was && e == PS_ERR_TIMEOUT && now - lost < 30000) {
                net_disconnect();
                if (net_connect(ip, cfg.id, psk, cfg.fps, cfg.mbps * 1000) >= 0) continue;
                e = PS_ERR_TIMEOUT;
            }
            snprintf(notice, sizeof notice, "%s", why(e));
            break;
        }
        // Start + Select together, held for half a second, opens the menu.
        int combo = (pad.buttons & (SCE_CTRL_START | SCE_CTRL_SELECT)) == (SCE_CTRL_START | SCE_CTRL_SELECT);
        hold = combo ? hold + 1 : 0;
        if (hold == 30) { menu = !menu; sel = 0; }
        if (client.state == PS_CONNECTING && (pressed & back_button)) break;
        if (menu && hold < 30) {
            int c = choose(&sel, 7, 280, 110, 400, 48);
            if (pressed & back_button) c = 0;
            if (c >= 0) release = 1;
            if (c == 0) menu = 0;
            if (c >= 1 && c <= 3) { ps_client_command(&client, c == 1 ? PS_CMD_BACK : c == 2 ? PS_CMD_HOME : PS_CMD_RECENTS); menu = 0; }
            if (c == 4) ps_client_command(&client, PS_CMD_SWITCH_INPUT);
            if (c == 5) { cfg.stats = !cfg.stats; save(); }
            if (c == 6) quit = 1;
        }
        // After the menu closes, wait for the button that closed it to be let go.
        if (!menu && release && !pad.buttons && !front.reportNum) release = 0;
        ps_input in;
        gather(&in, menu || release || combo);
        if (memcmp(&in, &prev, sizeof in) || now - last_input >= 50) { ps_client_input(&client, &in); prev = in; last_input = now; }
        if (now - last_stat >= 1000) { kbps = client.bytes * 8 / (now - last_stat); client.bytes = 0; last_stat = now; }

        vita2d_texture *t = video_frame();
        vita2d_start_drawing();
        vita2d_clear_screen();
        if (t) vita2d_draw_texture(t, 0, 0);
        if (client.state != PS_CONNECTED) {
            vita2d_draw_rectangle(230, 220, 500, 100, RGBA8(14, 20, 36, 230));
            center(265, TEXT, 1.1f, was ? "Connection lost. Trying again..." : "Connecting to the phone...");
            center(298, DIM, 0.9f, "Back: cancel");
        } else if (!t) center(280, DIM, 1.0f, "Waiting for the picture...");
        if (client.state == PS_CONNECTED && now - since > 1500 && client.input_mode == PS_INPUT_NONE) {
            vita2d_draw_rectangle(0, 500, SCREEN_W, 44, RGBA8(14, 20, 36, 220));
            center(529, GOLD, 0.9f, "Controls are off. In the phone app, turn on touch controls or controller mode.");
        } else if (client.state == PS_CONNECTED && now - since < 5000) {
            vita2d_draw_rectangle(0, 500, SCREEN_W, 44, RGBA8(14, 20, 36, 200));
            center(529, DIM, 0.9f, "Hold Start + Select for the menu");
        }
        if (cfg.stats) {
            char s[128];
            snprintf(s, sizeof s, "%d fps   %.1f Mbit/s   ping %d ms   lost %u%s", video_fps, kbps / 1000.0f, client.rtt_ms, (unsigned)client.lost_frames,
                     video_error ? "   decoder error" : "");
            vita2d_draw_rectangle(8, 6, width(0.8f, s) + 16, 26, RGBA8(0, 0, 0, 170));
            text(16, 25, TEXT, 0.8f, s);
        }
        if (menu) {
            vita2d_draw_rectangle(0, 0, SCREEN_W, SCREEN_H, RGBA8(0, 0, 0, 150));
            vita2d_draw_rectangle(260, 50, 440, 412, BG);
            center(88, TEXT, 1.2f, "PhoneShine");
            for (int i = 0; i < 7; i++)
                row(280, 110 + 48 * i, 400, 48, sel == i, items[i], i == 4 ? (client.input_mode == PS_INPUT_GAMEPAD ? "pad" : "touch") : i == 5 ? (cfg.stats ? "on" : "off") : NULL);
        }
        vita2d_end_drawing();
        vita2d_swap_buffers();
    }
    net_disconnect();
    audio_stop();
    video_stop();
    // Do not let the button that ended the stream act on the menu.
    do { read_input(); sceKernelDelayThread(16000); } while (pad.buttons || front.reportNum);
}

// --- main menu ---

#define ROW 41
static void main_menu(void) {
    int sel = 0;
    for (;;) {
        uint32_t manual;
        memcpy(&manual, cfg.ip, 4);
        read_input();
        net_search(cfg.id, manual);
        int n = 0, who[4];
        for (int i = 0; i < 4 && n < 3; i++) if (net_phones[i].ip) who[n++] = i;
        int first = n ? n : 1, rows = first + 7, c = choose(&sel, rows, 40, 104, 520, ROW);
        int s = (c >= 0 ? c : sel) - first;
        int change = c >= 0 ? 1 : pressed & SCE_CTRL_RIGHT ? 1 : pressed & SCE_CTRL_LEFT ? -1 : 0;
        if (c >= 0 && c < n) { stream(net_phones[who[c]].ip); continue; }
        if (c >= 0 && s == 0) address_screen();
        if (s >= 1 && s <= 5 && change) {
            static const int rates[] = { 2, 3, 4, 6, 8, 10, 12 };
            int k = 0;
            for (int i = 0; i < 7; i++) if (rates[i] == cfg.mbps) k = i;
            if (s == 1) cfg.fps = 90 - cfg.fps;
            if (s == 2) cfg.mbps = rates[(k + change + 7) % 7];
            if (s == 3) cfg.swap = !cfg.swap;
            if (s == 4) cfg.rear = (cfg.rear + change + 3) % 3;
            if (s == 5) cfg.yuv = !cfg.yuv;
            save();
        }
        if (c >= 0 && s == 6) { new_code(); snprintf(notice, sizeof notice, "New code made. Enter it in the phone app."); }

        char b[64];
        vita2d_start_drawing();
        vita2d_clear_screen();
        text(40, 58, TEXT, 1.6f, "PhoneShine");
        text(40, 88, DIM, 0.9f, n ? "Choose your phone" : net_online() ? "Press Start in PhoneShine on the phone, and it will show up here." : "Connect the Vita to Wi-Fi, or to the phone's hotspot.");
        int y = 104;
        for (int i = 0; i < first; i++, y += ROW) row(40, y, 520, ROW, sel == i, n ? net_phones[who[i]].name : "Looking for a phone...", n ? "Play" : NULL);
        if (cfg.ip[0]) snprintf(b, sizeof b, "%d.%d.%d.%d", cfg.ip[0], cfg.ip[1], cfg.ip[2], cfg.ip[3]); else strcpy(b, "not set");
        row(40, y, 520, ROW, sel == first, "Phone address (if it is not found)", b); y += ROW;
        snprintf(b, sizeof b, "%d fps", cfg.fps);
        row(40, y, 520, ROW, sel == first + 1, "Smoothness", b); y += ROW;
        snprintf(b, sizeof b, "%d Mbit/s", cfg.mbps);
        row(40, y, 520, ROW, sel == first + 2, "Picture quality", b); y += ROW;
        row(40, y, 520, ROW, sel == first + 3, "L and R buttons", cfg.swap ? "L1 / R1" : "L2 / R2"); y += ROW;
        row(40, y, 520, ROW, sel == first + 4, "Rear touchpad", !cfg.rear ? "off" : cfg.rear == 1 ? (cfg.swap ? "L2 / R2" : "L1 / R1") : (cfg.swap ? "L2 R2 L3 R3" : "L1 R1 L3 R3")); y += ROW;
        row(40, y, 520, ROW, sel == first + 5, "Picture mode (change if it looks wrong)", cfg.yuv ? "B" : "A"); y += ROW;
        row(40, y, 520, ROW, sel == first + 6, "Make a new pairing code", NULL);

        vita2d_draw_rectangle(590, 106, 330, 180, CARD);
        text(610, 142, DIM, 0.95f, "Pairing code");
        snprintf(b, sizeof b, "%.4s-%.4s-%.4s", cfg.code, cfg.code + 4, cfg.code + 8);
        text(610, 190, GOLD, 1.35f, b);
        text(610, 228, DIM, 0.85f, "Type this in PhoneShine on the");
        text(610, 252, DIM, 0.85f, "phone. You only do it once.");
        if (notice[0]) center(526, GOLD, 0.9f, notice);
        vita2d_end_drawing();
        vita2d_swap_buffers();
    }
}

int main(void) {
    scePowerSetArmClockFrequency(444);
    scePowerSetBusClockFrequency(222);
    scePowerSetGpuClockFrequency(222);
    SceAppUtilInitParam ip;
    SceAppUtilBootParam bp;
    memset(&ip, 0, sizeof ip);
    memset(&bp, 0, sizeof bp);
    sceAppUtilInit(&ip, &bp);
    int enter = 1;
    sceAppUtilSystemParamGetInt(SCE_SYSTEM_PARAM_ID_ENTER_BUTTON, &enter);
    if (enter == SCE_SYSTEM_PARAM_ENTER_BUTTON_CIRCLE) { ok_button = SCE_CTRL_CIRCLE; back_button = SCE_CTRL_CROSS; }
    sceCtrlSetSamplingMode(SCE_CTRL_MODE_ANALOG_WIDE);
    sceTouchSetSamplingState(SCE_TOUCH_PORT_FRONT, SCE_TOUCH_SAMPLING_STATE_START);
    sceTouchSetSamplingState(SCE_TOUCH_PORT_BACK, SCE_TOUCH_SAMPLING_STATE_START);
    vita2d_init();
    vita2d_set_clear_color(BG);
    font = vita2d_load_font_file("app0:font.otf");
    load();
    net_init();
    main_menu();
    return 0;
}
