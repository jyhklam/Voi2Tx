# Native speech-to-text bridge: whisper.cpp (MIT licence) behind a small JNI layer.
# whisper.cpp is fetched at build time at a pinned commit, never vendored or floating.
cmake_minimum_required(VERSION 3.22.1)
project(voi2tx_whisper LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
# The static whisper/ggml libraries are linked into a shared JNI library.
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

include(FetchContent)
# whisper.cpp v1.9.6. Change this only together with the version recorded in CHANGELOG.md.
FetchContent_Declare(
    whisper
    GIT_REPOSITORY https://github.com/ggml-org/whisper.cpp.git
    GIT_TAG        96ec4d9823e9d0211944172da35f9f29134af990
    GIT_SHALLOW    FALSE
)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_CURL OFF CACHE BOOL "" FORCE)
set(WHISPER_SDL2 OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
# Cross-compiling: never tune for the build machine. OpenMP off so no extra runtime library ships.
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
# ARMv8.2 with fp16 and dot product: present on every arm64 phone core since 2018 (Cortex-A55/A75).
# The app checks the CPU's feature flags before loading this library, so older cores get a clear
# "not supported on this phone" state instead of a crash.
set(GGML_CPU_ARM_ARCH "armv8.2-a+fp16+dotprod" CACHE STRING "" FORCE)

FetchContent_MakeAvailable(whisper)

add_library(voi2tx_whisper SHARED whisper_jni.cpp)
if(ANDROID)
    target_link_libraries(voi2tx_whisper PRIVATE whisper log)
else()
    # Host build, used only by the opt-in JVM test WhisperHostTest.
    find_package(JNI REQUIRED)
    target_include_directories(voi2tx_whisper PRIVATE ${JNI_INCLUDE_DIRS})
    target_link_libraries(voi2tx_whisper PRIVATE whisper)
endif()
target_compile_options(voi2tx_whisper PRIVATE -O3 -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(voi2tx_whisper PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
