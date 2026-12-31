#ifndef APP_H
#define APP_H
#include "../core/ps_proto.h"
#include <psp2/types.h>
#include <vita2d.h>

#define SCREEN_W 960
#define SCREEN_H 544

uint32_t now_ms(void);
void app_log(const char *fmt, ...);

// video.c
int video_start(int yuv);
void video_stop(void);
int video_submit(const uint8_t *data, size_t len, int key);
vita2d_texture *video_frame(void); // newest picture, or NULL. Call from the drawing thread.
extern volatile int video_fps, video_error;

// audio.c
int audio_start(void);
void audio_stop(void);
void audio_push(const int16_t *stereo, int samples);

// net.c
typedef struct { uint32_t ip; char name[33]; uint32_t seen; } net_phone;
int net_init(void);
int net_online(void);
void net_search(const uint8_t id[PS_ID], uint32_t manual_ip); // call every frame while in the menu
extern net_phone net_phones[4];
int net_connect(uint32_t ip, const uint8_t id[PS_ID], const uint8_t psk[PS_KEY], int fps, int kbps);
void net_disconnect(void);
extern ps_client client;
#endif
