cmake_minimum_required(VERSION 3.5)
if(NOT DEFINED CMAKE_TOOLCHAIN_FILE)
  set(CMAKE_TOOLCHAIN_FILE "$ENV{VITASDK}/share/vita.toolchain.cmake" CACHE PATH "toolchain file")
endif()
project(PhoneShine C)
include("$ENV{VITASDK}/share/vita.cmake" REQUIRED)
set(TITLEID PSHN00001)
file(STRINGS ../VERSION V)
string(REGEX REPLACE "^([0-9]+)\\.([0-9]+).*" "0\\1.0\\2" VITA_VERSION "${V}")
set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -std=gnu11 -O2 -Wall -Wextra")
add_executable(PhoneShine src/main.c src/net.c src/video.c src/audio.c core/ps_proto.c)
target_link_libraries(PhoneShine vita2d sodium SceDisplay_stub SceGxm_stub SceSysmodule_stub SceCtrl_stub SceTouch_stub
  SceCommonDialog_stub SceAppUtil_stub SceAppMgr_stub SceNet_stub SceNetCtl_stub SceAudio_stub SceVideodec_stub
  ScePower_stub SceLibKernel_stub SceKernelThreadMgr_stub freetype bz2 png jpeg z m c)
vita_create_self(eboot.bin PhoneShine)
vita_create_vpk(PhoneShine.vpk ${TITLEID} eboot.bin VERSION ${VITA_VERSION} NAME PhoneShine
  FILE sce_sys/icon0.png sce_sys/icon0.png
  FILE res/font.otf font.otf
  FILE sce_sys/livearea/contents/bg.png sce_sys/livearea/contents/bg.png
  FILE sce_sys/livearea/contents/startup.png sce_sys/livearea/contents/startup.png
  FILE sce_sys/livearea/contents/template.xml sce_sys/livearea/contents/template.xml)
