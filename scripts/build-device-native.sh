#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
ndk=${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to Android NDK r27d}
cc="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android30-clang"
out=app/build/generated/device-shell/jniLibs/arm64-v8a
mkdir -p "$out" modules/mod15/build
for name in pty vulkan client; do
  flags=(-fPIE -pie)
  case $name in client) flags=(-static);; vulkan) flags+=(-lvulkan);; esac
  "$cc" -std=c11 -Os -Wall -Wextra -Werror -Wl,-z,max-page-size=16384 "app/src/main/device-shell/$name.c" "${flags[@]}" -o "$out/libdevice_$name.so"
done
"$ndk/shader-tools/linux-x86_64/glslc" modules/mod15/assets/vector-add.comp -o modules/mod15/build/vector-add.spv
