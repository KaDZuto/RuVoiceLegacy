#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/env.sh"

MNN_SRC="/home/tshatmatis/.local/tools/src/MNN-3.6.2"
BUILD_DIR="/home/tshatmatis/.local/tools/build-mnn-armv7-api16"
INSTALL_DIR="/home/tshatmatis/.local/tools/mnn-armv7-api16"
CMAKE="$ANDROID_HOME/cmake/3.22.1/bin/cmake"
NINJA="$ANDROID_HOME/cmake/3.22.1/bin/ninja"

# Cortex-A9 (Marvell PXA986 & RockChip RK3066) supports ARMv7-A + VFPv3-D32 + NEONv1.
# It does NOT support VFPv4 (vfma/vfms), sdiv/udiv, or ARMv8.2 (fp16/dotprod).
CORTEX_A9_FLAGS="-march=armv7-a -mcpu=cortex-a9 -mfpu=neon -mfloat-abi=softfp -O3 -DNDEBUG"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR" "$INSTALL_DIR"

"$CMAKE" -S "$MNN_SRC" -B "$BUILD_DIR" -G Ninja \
  -DCMAKE_MAKE_PROGRAM="$NINJA" \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=armeabi-v7a \
  -DANDROID_PLATFORM=android-16 \
  -DANDROID_ARM_NEON=ON \
  -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_INSTALL_PREFIX="$INSTALL_DIR" \
  -DMNN_BUILD_SHARED_LIBS=OFF \
  -DMNN_SEP_BUILD=OFF \
  -DMNN_ARM82=OFF \
  -DMNN_LOW_MEMORY=ON \
  -DMNN_USE_LOGCAT=ON \
  -DMNN_OPENCL=OFF \
  -DMNN_VULKAN=OFF \
  -DMNN_OPENGL=OFF \
  -DMNN_BUILD_CONVERTER=OFF \
  -DMNN_BUILD_TEST=OFF \
  -DMNN_BUILD_BENCHMARK=OFF \
  -DMNN_BUILD_TOOLS=OFF \
  -DMNN_BUILD_TRAIN=OFF \
  -DMNN_BUILD_QUANTOOLS=OFF \
  -DMNN_USE_SSE=OFF \
  -DCMAKE_C_FLAGS="$CORTEX_A9_FLAGS" \
  -DCMAKE_CXX_FLAGS="$CORTEX_A9_FLAGS" \
  -DCMAKE_ASM_FLAGS="-march=armv7-a -mcpu=cortex-a9 -mfpu=neon -mfloat-abi=softfp"

"$CMAKE" --build "$BUILD_DIR" --parallel 4
"$CMAKE" --install "$BUILD_DIR"

ls -lh "$INSTALL_DIR/lib/libMNN.a"
