#!/bin/sh
# Appine toolchain verification. Runs with the plugin environment applied.
set -eu
. "$(dirname "$0")/lib.sh"

fail() {
    printf '[APPINE] 校验失败: %s\n' "$*" >&2
    exit 7
}

case "${APPINE_COMPONENT:?缺少 APPINE_COMPONENT}" in
    jdk)
        [ -x "$JDK/bin/java" ] || fail "缺少 java"
        is_aarch64_elf "$JDK/bin/java" || fail "java 不是 ARM64 ELF"
        is_aarch64_elf "$JDK/bin/javac" || fail "javac 不是 ARM64 ELF"
        "$BIN/java" -version >/dev/null 2>&1 || fail "java 无法运行"
        "$BIN/javac" -version >/dev/null 2>&1 || fail "javac 无法运行"
        if [ -x "$BIN/rtk" ]; then
            "$BIN/rtk" --version >/dev/null 2>&1 || fail "rtk 无法运行"
            "$BIN/fd" --version >/dev/null 2>&1 || fail "fd 无法运行"
            "$BIN/jq" --version >/dev/null 2>&1 || fail "jq 无法运行"
            "$BIN/tree" --version >/dev/null 2>&1 || fail "tree 无法运行"
            "$BIN/bat" --version >/dev/null 2>&1 || fail "bat 无法运行"
            "$BIN/7z" i >/dev/null 2>&1 || fail "7z 无法运行"
        fi
        ;;
    sdk)
        [ -s "$BUILD_TOOLS/lib/d8.jar" ] || fail "缺少 d8.jar"
        [ -s "$SDK/platforms/android-34/android.jar" ] || fail "缺少 android.jar"
        is_aarch64_elf "$BUILD_TOOLS/aapt2" || fail "aapt2 不是 ARM64 ELF"
        [ -x "$BIN/adb" ] || fail "缺少 adb 入口"
        if [ -x /usr/bin/adb ]; then
            /usr/bin/adb version 2>/dev/null | grep -q "Android Debug Bridge" \
                || fail "Ubuntu 的 /usr/bin/adb 无法运行"
        else
            echo "[APPINE] 警告：未找到 /usr/bin/adb，请在 更多 → 设备访问 里修复 adb"
        fi
        "$BIN/gradle" --version >/dev/null 2>&1 || fail "gradle 无法运行"
        ;;
    ndk)
        clang=$(find "$NDK/toolchains/llvm/prebuilt" \( -type f -o -type l \) -name clang -print | head -n 1)
        [ -n "$clang" ] || fail "缺少 NDK clang"
        is_aarch64_elf "$clang" || fail "NDK clang 不是 ARM64 ELF"
        "$BIN/cmake" --version >/dev/null 2>&1 || fail "cmake 无法运行"
        "$BIN/ninja" --version >/dev/null 2>&1 || fail "ninja 无法运行"
        ;;
    rust)
        "$BIN/rustc" --version >/dev/null 2>&1 || fail "rustc 无法运行"
        "$BIN/cargo" --version >/dev/null 2>&1 || fail "cargo 无法运行"
        [ -d "$RUST/lib/rustlib/aarch64-linux-android" ] || fail "缺少 aarch64-linux-android 标准库"
        ;;
    flutter)
        [ -x "$FLUTTER/bin/flutter" ] || fail "缺少 flutter"
        command -v git >/dev/null 2>&1 || fail "缺少 git（Flutter 工具链依赖）"
        "$FLUTTER/bin/cache/dart-sdk/bin/dart" --version >/dev/null 2>&1 || fail "dart 无法运行"
        [ -d "$FLUTTER/bin/cache/artifacts/engine/android-arm64-release" ] || fail "缺少 Flutter engine 产物"
        ;;
    node)
        RT="$TOOLS/runtime/22.22.3"
        [ -x "$RT/bin/node" ] || fail "缺少 node"
        [ -x "$BIN/npm" ] || fail "缺少 npm 入口"
        "$BIN/node" -v | grep -q '^v22\.' || fail "node 版本异常"
        "$BIN/npm" -v >/dev/null 2>&1 || fail "npm 无法运行"
        "$BIN/pnpm" -v >/dev/null 2>&1 || fail "pnpm 无法运行"
        "$BIN/yarn" -v >/dev/null 2>&1 || fail "yarn 无法运行"
        ;;
    nodebuild)
        command -v g++ >/dev/null 2>&1 || fail "缺少 g++"
        command -v make >/dev/null 2>&1 || fail "缺少 make"
        command -v python3 >/dev/null 2>&1 || fail "缺少 python3"
        [ -f "$TOOLS/node-v22.22.3/include/node/node_api.h" ] || fail "缺少 Node 头文件"
        "$BIN/node-gyp-check" >/dev/null 2>&1 || fail "编译自检失败"
        ;;
    reverse)
        "$BIN/rg" --version >/dev/null 2>&1 || fail "rg 无法运行"
        "$BIN/jadx" --version >/dev/null 2>&1 || fail "jadx 无法运行"
        "$BIN/apktool" --version >/dev/null 2>&1 || fail "apktool 无法运行"
        [ -x "$TOOLS/dex-tools/d2j-dex2jar.sh" ] || fail "缺少 dex2jar"
        ;;
    *)
        fail "未知组件: $APPINE_COMPONENT"
        ;;
esac

printf '[APPINE] 校验通过: %s\n' "$APPINE_COMPONENT"
