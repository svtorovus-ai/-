cmake_minimum_required(VERSION 3.22)
project(callnotes_whisper C CXX)

set(CMAKE_CXX_STANDARD 17)
set(WHISPER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/whisper.cpp)

# Статично, без прикладів/тестів, без OpenMP (у ggml свій пул потоків)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
if (ANDROID_ABI STREQUAL "arm64-v8a")
    # Snapdragon 8 Gen 3 (Fold 6) вміє dotprod + fp16 + i8mm
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
endif()

add_subdirectory(${WHISPER_DIR} whisper_build EXCLUDE_FROM_ALL)

add_library(callnotes_whisper SHARED whisper_jni.cpp)
target_link_libraries(callnotes_whisper PRIVATE whisper log android)
target_compile_options(callnotes_whisper PRIVATE -O3)
target_link_options(callnotes_whisper PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)
