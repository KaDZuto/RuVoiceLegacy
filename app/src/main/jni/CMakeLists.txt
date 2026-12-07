cmake_minimum_required(VERSION 3.18)
project(ruvoice_mnn LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 14)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(MNN_INCLUDE_DIR "/home/tshatmatis/.local/tools/src/MNN-3.6.2/include" CACHE PATH "Path to MNN headers")
set(MNN_LIB_PATH "/home/tshatmatis/.local/tools/build-mnn-armv7-api16/libMNN.a" CACHE FILEPATH "Path to libMNN.a")

add_library(ruvoice_mnn SHARED
    istft.cpp
    mnn_tts_engine.cpp
    ruvoice_jni.cpp
)

target_include_directories(ruvoice_mnn PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${MNN_INCLUDE_DIR}"
)

target_compile_options(ruvoice_mnn PRIVATE
    -march=armv7-a
    -mcpu=cortex-a9
    -mfpu=neon
    -mfloat-abi=softfp
    -O3
    -DNDEBUG
    -fvisibility=hidden
)

target_link_libraries(ruvoice_mnn PRIVATE
    "${MNN_LIB_PATH}"
    log
    m
    dl
)

# Hide all non-JNI symbols and avoid undefined API > 16 issues
set_target_properties(ruvoice_mnn PROPERTIES
    LINK_FLAGS "-Wl,--exclude-libs,ALL"
)
