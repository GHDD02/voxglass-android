cmake_minimum_required(VERSION 3.22.1)
project(voxglass_jni C)

if(NOT DEFINED TINYASR_ROOT)
    set(TINYASR_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/tinyasr")
endif()

set(TINYASR_LIB "${TINYASR_ROOT}/prebuilt/${ANDROID_ABI}/libtinyasr.a")
if(NOT EXISTS "${TINYASR_LIB}")
    message(FATAL_ERROR "Missing prebuilt tinyasr static library: ${TINYASR_LIB}")
endif()

add_library(tinyasr_prebuilt STATIC IMPORTED)
set_target_properties(tinyasr_prebuilt PROPERTIES
    IMPORTED_LOCATION "${TINYASR_LIB}"
)

add_library(tinyasr_jni SHARED
    tinyasr_jni.c
    language_gate.c
    audio_dsp.c
)

target_include_directories(tinyasr_jni PRIVATE
    "${TINYASR_ROOT}/include"
    "${CMAKE_CURRENT_SOURCE_DIR}"
)

target_compile_options(tinyasr_jni PRIVATE
    -O2
    -Wall
    -Wextra
    -Werror
    -ffunction-sections
    -fdata-sections
)

target_link_libraries(tinyasr_jni PRIVATE
    tinyasr_prebuilt
    m
    dl
    log
    android
)

target_link_options(tinyasr_jni PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,--gc-sections"
)
