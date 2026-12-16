# On-device language model bridge: llama.cpp (MIT licence) behind a small JNI layer.
# llama.cpp is fetched at build time at a pinned commit, never vendored or floating.
cmake_minimum_required(VERSION 3.22.1)
project(voi2tx_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

include(FetchContent)
# llama.cpp v1.1.1. Change this only together with the version recorded in CHANGELOG.md.
FetchContent_Declare(
    llama
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG        1579b02545274244eb159d204218d8dfab37baf0
    GIT_SHALLOW    FALSE
)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
# Same CPU baseline as the speech-to-text library; the app checks the CPU before loading either.
set(GGML_CPU_ARM_ARCH "armv8.2-a+fp16+dotprod" CACHE STRING "" FORCE)

FetchContent_MakeAvailable(llama)

add_library(voi2tx_llama SHARED llama_jni.cpp)
target_compile_options(voi2tx_llama PRIVATE -O3 -fvisibility=hidden -ffunction-sections -fdata-sections -Wno-deprecated-declarations)
if(ANDROID)
    target_link_libraries(voi2tx_llama PRIVATE llama log)
    target_link_options(voi2tx_llama PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
else()
    # Host build, used only by the opt-in JVM test LlamaHostTest.
    find_package(JNI REQUIRED)
    target_include_directories(voi2tx_llama PRIVATE ${JNI_INCLUDE_DIRS})
    target_link_libraries(voi2tx_llama PRIVATE llama)
endif()
