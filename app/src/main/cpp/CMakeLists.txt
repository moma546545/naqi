cmake_minimum_required(VERSION 3.22.1)
project(naqi_kissfft LANGUAGES C CXX)

include(FetchContent)

# Pinned immutable release tag of mborgerding/kissfft (BSD-3-Clause license)
FetchContent_Declare(
    kissfft
    URL https://github.com/mborgerding/kissfft/archive/refs/tags/131.2.0.tar.gz
    DOWNLOAD_EXTRACT_TIMESTAMP TRUE
)
FetchContent_Populate(kissfft)

if(EXISTS "${kissfft_SOURCE_DIR}/kiss_fftr.c")
    set(KISS_FFTR_SRC "${kissfft_SOURCE_DIR}/kiss_fftr.c")
    set(KISS_FFTR_INC "${kissfft_SOURCE_DIR}")
else()
    set(KISS_FFTR_SRC "${kissfft_SOURCE_DIR}/tools/kiss_fftr.c")
    set(KISS_FFTR_INC "${kissfft_SOURCE_DIR}/tools")
endif()

add_library(
    naqi_kissfft
    SHARED
    kissfft_jni.cpp
    "${kissfft_SOURCE_DIR}/kiss_fft.c"
    "${KISS_FFTR_SRC}"
)

target_include_directories(
    naqi_kissfft
    PRIVATE
    "${kissfft_SOURCE_DIR}"
    "${KISS_FFTR_INC}"
)

# Standard float32 scalar real FFT (mixed-radix: supports 5120, 7680, etc.)
target_compile_definitions(naqi_kissfft PRIVATE kiss_fft_scalar=float)
target_compile_options(naqi_kissfft PRIVATE -O3)

find_library(log-lib log)
target_link_libraries(naqi_kissfft ${log-lib} m)
