# Native part of AD ONE's on-device AI chat: libadone_llm.so = adone_llm.cpp + llama.cpp (static, CPU only).
#
# llama.cpp is expected as source at app/src/main/cpp/llama.cpp (tag b12653,
# commit 7d9b931df9bb7c689f067a7fed23e7f5253951f6). Only its `llama` library and ggml's CPU backend are built;
# tools, examples, tests, the server, `llama-common`, OpenSSL/curl and GPU backends are all off, and nothing is
# downloaded at configure time (KleidiAI and the OpenMP fetch are off by default).
#
# CPU features:
#   arm64-v8a: built for ADONE_ARM_ARCH (default armv8.2-a+dotprod+fp16). Every arm64 phone that runs
#              Android 14 has these (Cortex-A55/A75 and newer). i8mm needs armv8.6-a and is NOT in the baseline,
#              because older cores would crash on it; set -DADONE_ARM_ARCH=armv8.6-a+dotprod+fp16+i8mm only for a
#              build aimed at newer phones, or turn on ADONE_KLEIDIAI, whose kernels pick dotprod/i8mm/SME at
#              run time (it downloads the KleidiAI sources during the CMake configure step).
#   x86_64:    the emulator. SSE4.2 only, so it runs on any host CPU; slow, meant for UI testing.

cmake_minimum_required(VERSION 3.22.1)
project(adone_llm LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(LLAMA_SRC ${CMAKE_CURRENT_LIST_DIR}/llama.cpp)
if (NOT EXISTS ${LLAMA_SRC}/include/llama.h)
    message(FATAL_ERROR "llama.cpp sources not found at ${LLAMA_SRC} (add them as a git submodule, tag b12653)")
endif()

option(ADONE_KLEIDIAI "Use Arm KleidiAI kernels (downloads sources at configure time)" OFF)
set(ADONE_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "-march for the arm64-v8a build")

# ---- llama.cpp / ggml options (cache variables, set before add_subdirectory) ----
set(BUILD_SHARED_LIBS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES  OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP       OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI        OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_HTML      OFF CACHE BOOL "" FORCE)
set(LLAMA_CONNECT         OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL         OFF CACHE BOOL "" FORCE)
set(LLAMA_ALL_WARNINGS    OFF CACHE BOOL "" FORCE)

set(GGML_NATIVE           OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL       OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP           OFF CACHE BOOL "" FORCE)  # ggml's own thread pool; no libomp to ship
set(GGML_OPENMP_FETCH     OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE        OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN           OFF CACHE BOOL "" FORCE)
set(GGML_OPENCL           OFF CACHE BOOL "" FORCE)

if (ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_ARM_ARCH ${ADONE_ARM_ARCH} CACHE STRING "" FORCE)
    set(GGML_CPU_KLEIDIAI ${ADONE_KLEIDIAI} CACHE BOOL "" FORCE)
elseif (ANDROID_ABI STREQUAL "x86_64")
    set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
    set(GGML_SSE42 ON  CACHE BOOL "" FORCE)
    set(GGML_AVX   OFF CACHE BOOL "" FORCE)
    set(GGML_AVX2  OFF CACHE BOOL "" FORCE)
    set(GGML_FMA   OFF CACHE BOOL "" FORCE)
    set(GGML_F16C  OFF CACHE BOOL "" FORCE)
    set(GGML_BMI2  OFF CACHE BOOL "" FORCE)
elseif (DEFINED ANDROID_ABI)
    message(FATAL_ERROR "Unsupported ABI ${ANDROID_ABI}: AD ONE ships arm64-v8a and x86_64 only")
endif()

add_subdirectory(${LLAMA_SRC} llama-build EXCLUDE_FROM_ALL)

# ---- the JNI library ----
add_library(adone_llm SHARED adone_llm.cpp)
target_include_directories(adone_llm PRIVATE ${LLAMA_SRC}/include ${LLAMA_SRC}/ggml/include)
target_compile_options(adone_llm PRIVATE -O2 -fvisibility=hidden -Wall)
target_link_libraries(adone_llm PRIVATE llama android log)

# Smaller library, and only the JNI entry points exported.
target_link_options(adone_llm PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
if (NOT CMAKE_BUILD_TYPE STREQUAL "Debug")
    target_link_options(adone_llm PRIVATE -s)
endif()
# 16 KB page size support (required for new apps on Google Play since Android 15).
target_link_options(adone_llm PRIVATE -Wl,-z,max-page-size=16384)
