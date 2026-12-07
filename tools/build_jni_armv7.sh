#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJ="$(dirname "$SCRIPT_DIR")"
source "$SCRIPT_DIR/env.sh"

CMAKE="$ANDROID_HOME/cmake/3.22.1/bin/cmake"
NINJA="$ANDROID_HOME/cmake/3.22.1/bin/ninja"
JNI_SRC="$PROJ/app/src/main/jni"
BUILD_DIR="/home/tshatmatis/.local/tools/build-jni-armv7-api16"
OUT_DIR="$PROJ/app/src/main/jniLibs/armeabi-v7a"
AUDIT_LOG="$PROJ/tests/elf_audit.log"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR" "$OUT_DIR"

"$CMAKE" -S "$JNI_SRC" -B "$BUILD_DIR" -G Ninja \
  -DCMAKE_MAKE_PROGRAM="$NINJA" \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=armeabi-v7a \
  -DANDROID_PLATFORM=android-16 \
  -DANDROID_ARM_NEON=ON \
  -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release

"$CMAKE" --build "$BUILD_DIR" --parallel 4

cp "$BUILD_DIR/libruvoice_mnn.so" "$OUT_DIR/libruvoice_mnn.so"
STRIP="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
"$STRIP" --strip-unneeded "$OUT_DIR/libruvoice_mnn.so"

echo "Built: $OUT_DIR/libruvoice_mnn.so ($(stat -c%s "$OUT_DIR/libruvoice_mnn.so") bytes)"

# Mandatory Static ELF & Cortex-A9 SIGILL Audit
LLVM_OBJDUMP="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-objdump"
SYSROOT_LIB="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/arm-linux-androideabi/16"

{
  echo "=== ELF HEADER (readelf -h) ==="
  readelf -h "$OUT_DIR/libruvoice_mnn.so"
  echo ""
  echo "=== DYNAMIC NEEDED (readelf -d) ==="
  readelf -d "$OUT_DIR/libruvoice_mnn.so" | grep -E 'NEEDED|SONAME|RPATH|RUNPATH' || true
  echo ""
  echo "=== ARM ATTRIBUTES (readelf -A) ==="
  readelf -A "$OUT_DIR/libruvoice_mnn.so"
  echo ""
  echo "=== UNDEFINED SYMBOLS CHECK AGAINST NDK API 16 SYSROOT ==="
  python3 - "$OUT_DIR/libruvoice_mnn.so" "$SYSROOT_LIB" << 'PYEOF'
import subprocess, sys, os, re

so_path, sysroot = sys.argv[1], sys.argv[2]
defined = set()
for lib in ["libc.so", "libm.so", "libdl.so", "liblog.so"]:
    p = os.path.join(sysroot, lib)
    out = subprocess.check_output(["readelf", "-Ws", "--dyn-syms", p], text=True)
    for line in out.splitlines():
        parts = line.split()
        if len(parts) >= 8 and parts[6] != "UND":
            sym = parts[7].split("@")[0]
            defined.add(sym)

out = subprocess.check_output(["readelf", "-Ws", "--dyn-syms", so_path], text=True)
missing = []
und_syms = []
for line in out.splitlines():
    parts = line.split()
    if len(parts) >= 8 and parts[6] == "UND":
        sym = parts[7].split("@")[0]
        bind = parts[4]
        und_syms.append((sym, bind))
        if sym not in defined and bind != "WEAK":
            missing.append(sym)
print(f"Total UND dynamic symbols: {len(und_syms)}")
print(f"Non-weak UND symbols missing from android-16 sysroot: {missing}")
if missing:
    sys.exit(1)
PYEOF
  echo ""
  echo "=== CORTEX-A9 ILLEGAL INSTRUCTION SCAN (llvm-objdump -d) ==="
  python3 - "$LLVM_OBJDUMP" "$OUT_DIR/libruvoice_mnn.so" << 'PYEOF'
import subprocess, sys, re

objdump, so_path = sys.argv[1], sys.argv[2]
proc = subprocess.Popen([objdump, "-d", so_path], stdout=subprocess.PIPE, text=True)
bad_re = re.compile(r'\b(vfma|vfms|vfnma|vfnms|sdiv|udiv|vdot|vudot|vsdot)\b', re.IGNORECASE)
hits = []
total_insns = 0
for line in proc.stdout:
    if "\t" in line:
        total_insns += 1
        m = bad_re.search(line)
        if m:
            hits.append(line.strip())
rc = proc.wait()
assert rc == 0
print(f"Scanned {total_insns} instructions; Cortex-A9 illegal hits: {len(hits)}")
if hits:
    for h in hits[:20]:
        print("  HIT:", h)
    sys.exit(1)
PYEOF
} | tee "$AUDIT_LOG"
