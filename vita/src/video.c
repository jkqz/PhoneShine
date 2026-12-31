// H.264 with the Vita's hardware decoder. Pictures go straight into textures.
#include "app.h"
#include <psp2/kernel/sysmem.h>
#include <psp2/kernel/threadmgr.h>
#include <psp2/sysmodule.h>
#include <psp2/videodec.h>
#include <stdlib.h>
#include <string.h>

#define QUEUE 4
#define TEXTURES 4
#define PAD 64

static struct { uint8_t *data; size_t len; } queue[QUEUE];
static int head, count;
static SceUID mutex = -1, ready = -1, thread = -1, block = -1;
static volatile int running;
static int library, created, yuv;
static SceAvcdecCtrl decoder;
static vita2d_texture *tex[TEXTURES];
static int newest, shown, previous;
volatile int video_fps, video_error;

static void decode(const uint8_t *data, size_t len) {
    static uint32_t second;
    static int frames;
    int t = 0;
    sceKernelLockMutex(mutex, 1, NULL);
    while (t == newest || t == shown || t == previous) t++;
    sceKernelUnlockMutex(mutex, 1);

    SceAvcdecAu au;
    SceAvcdecPicture pic, *pics = &pic;
    SceAvcdecArrayPicture out = { 0, 1, &pics };
    memset(&au, 0, sizeof au);
    memset(&pic, 0, sizeof pic);
    au.pts.upper = au.pts.lower = au.dts.upper = au.dts.lower = 0xFFFFFFFF;
    au.es.pBuf = (void *)data;
    au.es.size = len;
    pic.size = sizeof pic;
    if (yuv) { // the GPU converts the colours
        pic.frame.pixelType = SCE_AVCDEC_PIXELFORMAT_YUV420_PACKED_RASTER;
        pic.frame.framePitch = SCREEN_W;
        pic.frame.pPicture[1] = (uint8_t *)vita2d_texture_get_datap(tex[t]) + SCREEN_W * SCREEN_H;
    } else {
        pic.frame.pixelType = SCE_AVCDEC_PIXELFORMAT_RGBA8888;
        pic.frame.framePitch = vita2d_texture_get_stride(tex[t]) / 4;
    }
    pic.frame.frameWidth = SCREEN_W;
    pic.frame.frameHeight = SCREEN_H;
    pic.frame.pPicture[0] = vita2d_texture_get_datap(tex[t]);
    int r = sceAvcdecDecode(&decoder, &au, &out);
    if (r < 0) {
        if (video_error != r) app_log("decode 0x%08x len %u", r, (unsigned)len);
        video_error = r;
        ps_client_request_key(&client);
        return;
    }
    if (out.numOfOutput < 1) return;
    video_error = 0;
    sceKernelLockMutex(mutex, 1, NULL);
    newest = t;
    sceKernelUnlockMutex(mutex, 1);
    frames++;
    uint32_t n = now_ms();
    if (n - second >= 1000) { video_fps = n - second < 2000 ? frames : 0; frames = 0; second = n; }
}

static int run(SceSize a, void *p) {
    (void)a; (void)p;
    while (running) {
        SceUInt timeout = 100000;
        if (sceKernelWaitSema(ready, 1, &timeout) < 0) continue;
        if (!running) break;
        decode(queue[head].data, queue[head].len); // the slot stays ours until count drops
        sceKernelLockMutex(mutex, 1, NULL);
        head = (head + 1) % QUEUE;
        count--;
        sceKernelUnlockMutex(mutex, 1);
    }
    return 0;
}

int video_submit(const uint8_t *data, size_t len, int key) {
    (void)key;
    int slot = -1;
    if (!running || len > PS_MAX_FRAME) return 0;
    sceKernelLockMutex(mutex, 1, NULL);
    if (count < QUEUE) slot = (head + count) % QUEUE;
    sceKernelUnlockMutex(mutex, 1);
    if (slot < 0) return 0;
    memcpy(queue[slot].data, data, len);
    memset(queue[slot].data + len, 0, PAD);
    queue[slot].len = len;
    sceKernelLockMutex(mutex, 1, NULL);
    count++;
    sceKernelUnlockMutex(mutex, 1);
    sceKernelSignalSema(ready, 1);
    return 1;
}

vita2d_texture *video_frame(void) {
    sceKernelLockMutex(mutex, 1, NULL);
    if (newest != shown) { previous = shown; shown = newest; }
    else previous = shown; // the picture before it has left the screen by now
    int s = shown;
    sceKernelUnlockMutex(mutex, 1);
    return s < 0 ? NULL : tex[s];
}

int video_start(int use_yuv) {
    int r;
    yuv = use_yuv;
    head = count = 0;
    newest = shown = previous = -1;
    video_fps = video_error = 0;
    sceSysmoduleLoadModule(SCE_SYSMODULE_AVCDEC);
    mutex = sceKernelCreateMutex("ps_video", 0, 0, NULL);
    ready = sceKernelCreateSema("ps_video", 0, 0, QUEUE, NULL);
    for (int i = 0; i < QUEUE; i++)
        if (!(queue[i].data = malloc(PS_MAX_FRAME + PAD))) { r = -1; goto fail; }
    for (int i = 0; i < TEXTURES; i++) {
        tex[i] = vita2d_create_empty_texture_format(SCREEN_W, SCREEN_H, SCE_GXM_TEXTURE_FORMAT_U8U8U8U8_ABGR);
        if (!tex[i]) { r = -2; goto fail; }
        if (yuv) sceGxmTextureInitLinear(&tex[i]->gxm_tex, vita2d_texture_get_datap(tex[i]), SCE_GXM_TEXTURE_FORMAT_YVU420P2_CSC0, SCREEN_W, SCREEN_H, 0);
        else sceGxmTextureSetFormat(&tex[i]->gxm_tex, SCE_GXM_TEXTURE_FORMAT_X8U8U8U8_1BGR); // ignore alpha
    }
    SceVideodecQueryInitInfoHwAvcdec init = { sizeof init, SCREEN_W, SCREEN_H, 4, 1 };
    if ((r = sceVideodecInitLibrary(SCE_VIDEODEC_TYPE_HW_AVCDEC, &init)) < 0) goto fail;
    library = 1;
    SceAvcdecQueryDecoderInfo query = { SCREEN_W, SCREEN_H, 4 };
    SceAvcdecDecoderInfo need = { 0 };
    if ((r = sceAvcdecQueryDecoderMemSize(SCE_VIDEODEC_TYPE_HW_AVCDEC, &query, &need)) < 0) goto fail;
    decoder.frameBuf.size = (need.frameMemSize + 0xFFFFF) & ~0xFFFFFu;
    if ((r = block = sceKernelAllocMemBlock("ps_decoder", SCE_KERNEL_MEMBLOCK_TYPE_USER_MAIN_PHYCONT_NC_RW, decoder.frameBuf.size, NULL)) < 0) goto fail;
    if ((r = sceKernelGetMemBlockBase(block, &decoder.frameBuf.pBuf)) < 0) goto fail;
    if ((r = sceAvcdecCreateDecoder(SCE_VIDEODEC_TYPE_HW_AVCDEC, &decoder, &query)) < 0) goto fail;
    created = 1;
    running = 1;
    if ((r = thread = sceKernelCreateThread("ps_video", run, 0x48, 0x10000, 0, SCE_KERNEL_CPU_MASK_USER_2, NULL)) < 0) goto fail;
    sceKernelStartThread(thread, 0, NULL);
    return 0;
fail:
    app_log("video_start 0x%08x", r);
    video_stop();
    return r;
}

void video_stop(void) {
    running = 0;
    if (thread >= 0) {
        sceKernelSignalSema(ready, 1);
        sceKernelWaitThreadEnd(thread, NULL, NULL);
        sceKernelDeleteThread(thread);
        thread = -1;
    }
    if (created) sceAvcdecDeleteDecoder(&decoder);
    created = 0;
    if (block >= 0) sceKernelFreeMemBlock(block);
    block = -1;
    if (library) sceVideodecTermLibrary(SCE_VIDEODEC_TYPE_HW_AVCDEC);
    library = 0;
    vita2d_wait_rendering_done();
    for (int i = 0; i < TEXTURES; i++) { if (tex[i]) vita2d_free_texture(tex[i]); tex[i] = NULL; }
    for (int i = 0; i < QUEUE; i++) { free(queue[i].data); queue[i].data = NULL; }
    if (ready >= 0) sceKernelDeleteSema(ready);
    if (mutex >= 0) sceKernelDeleteMutex(mutex);
    ready = mutex = -1;
}
