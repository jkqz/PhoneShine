// Plays sound from a small ring that hides uneven Wi-Fi arrival.
#include "app.h"
#include <psp2/audioout.h>
#include <psp2/kernel/threadmgr.h>
#include <string.h>

#define GRAIN 256
#define RING 16384 // samples, power of two
#define START 1920 // 40 ms
#define TOO_MUCH 5760

static int16_t ring[RING * 2];
static uint32_t rd, wr;
static SceUID mutex = -1, thread = -1;
static int port = -1;
static volatile int running;

static int run(SceSize a, void *p) {
    (void)a; (void)p;
    static int16_t out[2][GRAIN * 2];
    int k = 0, playing = 0;
    while (running) {
        sceKernelLockMutex(mutex, 1, NULL);
        uint32_t have = wr - rd;
        if (!playing && have >= START) playing = 1;
        if (playing && have < GRAIN) playing = 0;
        if (have > TOO_MUCH) rd = wr - START; // catch up instead of lagging behind the picture
        if (playing) {
            for (int i = 0; i < GRAIN; i++) memcpy(&out[k][2 * i], &ring[2 * ((rd + i) & (RING - 1))], 4);
            rd += GRAIN;
        } else memset(out[k], 0, sizeof out[k]);
        sceKernelUnlockMutex(mutex, 1);
        sceAudioOutOutput(port, out[k]); // waits for the buffer before
        k ^= 1;
    }
    sceAudioOutOutput(port, NULL);
    return 0;
}

void audio_push(const int16_t *s, int n) {
    if (!running) return;
    sceKernelLockMutex(mutex, 1, NULL);
    if (wr - rd + n > RING) rd = wr + n - RING;
    for (int i = 0; i < n; i++) memcpy(&ring[2 * ((wr + i) & (RING - 1))], &s[2 * i], 4);
    wr += n;
    sceKernelUnlockMutex(mutex, 1);
}

int audio_start(void) {
    rd = wr = 0;
    port = sceAudioOutOpenPort(SCE_AUDIO_OUT_PORT_TYPE_BGM, GRAIN, 48000, SCE_AUDIO_OUT_MODE_STEREO);
    if (port < 0) port = sceAudioOutOpenPort(SCE_AUDIO_OUT_PORT_TYPE_MAIN, GRAIN, 48000, SCE_AUDIO_OUT_MODE_STEREO);
    if (port < 0) { app_log("audio port 0x%08x", port); return port; }
    int vol[2] = { SCE_AUDIO_VOLUME_0DB, SCE_AUDIO_VOLUME_0DB };
    sceAudioOutSetVolume(port, SCE_AUDIO_VOLUME_FLAG_L_CH | SCE_AUDIO_VOLUME_FLAG_R_CH, vol);
    mutex = sceKernelCreateMutex("ps_audio", 0, 0, NULL);
    running = 1;
    thread = sceKernelCreateThread("ps_audio", run, 0x40, 0x4000, 0, SCE_KERNEL_CPU_MASK_USER_0, NULL);
    if (thread < 0) { app_log("audio thread 0x%08x", thread); running = 0; sceAudioOutReleasePort(port); sceKernelDeleteMutex(mutex); port = mutex = -1; return -1; }
    sceKernelStartThread(thread, 0, NULL);
    return 0;
}

void audio_stop(void) {
    if (port < 0) return;
    running = 0;
    sceKernelWaitThreadEnd(thread, NULL, NULL);
    sceKernelDeleteThread(thread);
    sceAudioOutReleasePort(port);
    sceKernelDeleteMutex(mutex);
    port = thread = mutex = -1;
}
