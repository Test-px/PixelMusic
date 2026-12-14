# Native Audio Engines for PixelMusic (3D Stage + Audio Pass USB DAC / AAudio + FLAC decoder)
cmake_minimum_required(VERSION 3.22.1)
project(pixelmusic_native LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

include(FetchContent)

# 3D Stage spatial engine
add_library(pixelmusicstage SHARED
    stage/splitter.cpp
    stage/hrtf.cpp
    stage/tail.cpp
    stage/engine.cpp
    stage/stage_jni.cpp
)
target_compile_options(pixelmusicstage PRIVATE -O3 -ffp-contract=fast -Wall -fvisibility=hidden)
target_link_options(pixelmusicstage PRIVATE "-Wl,-z,max-page-size=16384")

# libusb (LGPL-2.1) second USB DAC transport
FetchContent_Declare(
    libusb_src
    URL https://github.com/libusb/libusb/releases/download/v1.0.27/libusb-1.0.27.tar.bz2
)
FetchContent_GetProperties(libusb_src)
if(NOT libusb_src_POPULATED)
    FetchContent_Populate(libusb_src)
endif()

add_library(usb1 STATIC
    ${libusb_src_SOURCE_DIR}/libusb/core.c
    ${libusb_src_SOURCE_DIR}/libusb/descriptor.c
    ${libusb_src_SOURCE_DIR}/libusb/hotplug.c
    ${libusb_src_SOURCE_DIR}/libusb/io.c
    ${libusb_src_SOURCE_DIR}/libusb/sync.c
    ${libusb_src_SOURCE_DIR}/libusb/strerror.c
    ${libusb_src_SOURCE_DIR}/libusb/os/linux_usbfs.c
    ${libusb_src_SOURCE_DIR}/libusb/os/linux_netlink.c
    ${libusb_src_SOURCE_DIR}/libusb/os/events_posix.c
    ${libusb_src_SOURCE_DIR}/libusb/os/threads_posix.c
)
target_include_directories(usb1
    PUBLIC ${libusb_src_SOURCE_DIR}/libusb
    PRIVATE third_party/libusb/android ${libusb_src_SOURCE_DIR}/libusb/os
)
target_compile_options(usb1 PRIVATE -std=gnu11 -O2 -w -fPIC)

add_library(pixelmusicpass SHARED usb_pass.cpp usb_io_usbfs.cpp usb_io_libusb.cpp exclusive_pass.cpp)
target_compile_options(pixelmusicpass PRIVATE -O2 -Wall -fvisibility=hidden)
target_link_libraries(pixelmusicpass usb1 log dl)
target_link_options(pixelmusicpass PRIVATE "-Wl,-z,max-page-size=16384")

# libFLAC decoder (BSD-3-Clause)
FetchContent_Declare(
    flac_src
    URL https://github.com/xiph/flac/releases/download/1.5.0/flac-1.5.0.tar.xz
)
FetchContent_GetProperties(flac_src)
if(NOT flac_src_POPULATED)
    FetchContent_Populate(flac_src)
endif()

set(FLAC_SOURCES
    ${flac_src_SOURCE_DIR}/src/libFLAC/bitmath.c
    ${flac_src_SOURCE_DIR}/src/libFLAC/bitreader.c
    ${flac_src_SOURCE_DIR}/src/libFLAC/cpu.c
    ${flac_src_SOURCE_DIR}/src/libFLAC/crc.c
    ${flac_src_SOURCE_DIR}/src/libFLAC/fixed.c
    ${flac_src_SOURCE_DIR}/src/libFLAC/float.c
    ${flac_src_SOURCE_DIR}/src/libFLAC/format.c
    ${flac_src_SOURCE_DIR}/src/libFLAC/lpc.c
    ${flac_src_SOURCE_DIR}/src/libFLAC/md5.c
    ${flac_src_SOURCE_DIR}/src/libFLAC/memory.c
    ${flac_src_SOURCE_DIR}/src/libFLAC/stream_decoder.c
    ${flac_src_SOURCE_DIR}/src/libFLAC/window.c
)
add_library(flac_decoder STATIC ${FLAC_SOURCES})
target_include_directories(flac_decoder
    PUBLIC ${flac_src_SOURCE_DIR}/include
    PRIVATE ${flac_src_SOURCE_DIR}/src/libFLAC/include third_party/flac/android
)
target_compile_definitions(flac_decoder PUBLIC FLAC__NO_DLL PRIVATE HAVE_CONFIG_H FLAC__NO_ASM)
target_compile_options(flac_decoder PRIVATE -std=gnu11 -O2 -w -fPIC -fvisibility=hidden)

add_library(pixelmusicflac SHARED flac/flac_frames.cpp flac/flac_jni.cpp)
target_compile_options(pixelmusicflac PRIVATE -O2 -Wall -fvisibility=hidden)
target_link_libraries(pixelmusicflac flac_decoder)
target_link_options(pixelmusicflac PRIVATE "-Wl,-z,max-page-size=16384")
