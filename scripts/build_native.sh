#!/usr/bin/env bash
# Compila XMRig para Android arm64 y lo deja en jniLibs. Requiere git, cmake y el NDK.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-}}"
[ -f "$NDK/build/cmake/android.toolchain.cmake" ] || { echo "Define ANDROID_NDK_HOME"; exit 1; }
WORK="$ROOT/.native"; mkdir -p "$WORK"
[ -d "$WORK/libuv" ] || git clone --depth 1 --branch v1.53.0 https://github.com/libuv/libuv "$WORK/libuv"
[ -d "$WORK/xmrig" ] || git clone --depth 1 --branch v6.27.0 https://github.com/xmrig/xmrig "$WORK/xmrig"
# Android (bionic) no tiene libpthread ni librt: ya vienen dentro de libc
sed -i "s/pthread rt dl log/dl log/" "$WORK/xmrig/CMakeLists.txt"
ANDROID=(-DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DCMAKE_BUILD_TYPE=Release)
cmake -S "$WORK/libuv" -B "$WORK/uv-build" "${ANDROID[@]}" -DLIBUV_BUILD_SHARED=OFF -DBUILD_TESTING=OFF
cmake --build "$WORK/uv-build" -j"$(nproc)"
cmake -S "$WORK/xmrig" -B "$WORK/xmrig-build" "${ANDROID[@]}" \
  -DUV_LIBRARY="$WORK/uv-build/libuv.a" -DUV_INCLUDE_DIR="$WORK/libuv/include" \
  -DARM_V8=ON -DWITH_HWLOC=OFF -DWITH_TLS=OFF -DWITH_OPENCL=OFF -DWITH_CUDA=OFF -DWITH_MSR=OFF -DWITH_DMI=OFF
cmake --build "$WORK/xmrig-build" -j"$(nproc)"
mkdir -p "$ROOT/app/src/main/jniLibs/arm64-v8a"
BIN="$(find "$WORK/xmrig-build" -maxdepth 1 -type f \( -name xmrig -o -name xmrig-notls \) | head -1)"
[ -n "$BIN" ] || { echo "No se generó el motor"; exit 1; }
cp "$BIN" "$ROOT/app/src/main/jniLibs/arm64-v8a/libxmrig.so"
echo "Motor listo."
