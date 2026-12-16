#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
NDK=${ANDROID_NDK_HOME:-${ANDROID_HOME:-$HOME/Library/Android/sdk}/ndk/27.0.12077973}
min=$(awk '$1 == "minSdk" {print $NF; exit}' build.gradle)
build_abi(){
 mkdir -p "build/helpers/$1"
 "$NDK"/toolchains/llvm/prebuilt/*/bin/"$2$min-clang" \
   -std=gnu11 -Wall -Wextra -Werror -Os -fPIE -pie -s \
   -Wl,-z,max-page-size=16384 -Wl,-z,relro,-z,now \
   -o "build/helpers/$1/libcelllock.so" native/radio.c native/qrtr.c
}
build_abi arm64-v8a aarch64-linux-android
build_abi armeabi-v7a armv7a-linux-androideabi
build_abi x86 i686-linux-android
build_abi x86_64 x86_64-linux-android
