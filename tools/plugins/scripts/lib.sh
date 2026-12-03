#!/bin/sh
# Shared helpers for Appine toolchain plugins.
set -eu

PAYLOAD="${APPINE_PLUGIN_PAYLOAD:?缺少 APPINE_PLUGIN_PAYLOAD}"
TOOLS="${APPINE_PLUGIN_TOOLS:?缺少 APPINE_PLUGIN_TOOLS}"
ARCHIVES="$PAYLOAD/archives"
BIN="$TOOLS/bin"

JDK="$TOOLS/jdk"
SDK="$TOOLS/android-sdk"
NDK="$TOOLS/ndk"
GRADLE="$TOOLS/gradle"
FLUTTER="$TOOLS/flutter"
RUST="$TOOLS/rust"
BUILD_TOOLS="$SDK/build-tools/35.0.0"

log() { printf '[APPINE] %s\n' "$*"; }
die() { printf '[APPINE] 错误: %s\n' "$*" >&2; exit 1; }
need() { [ -s "$1" ] || die "缺少文件: $1"; }

elf_hex() { od -An -t x1 "$@" 2>/dev/null | tr -d ' \n'; }
is_elf() { [ "$(elf_hex -N 4 "$1")" = "7f454c46" ]; }
is_aarch64_elf() { [ "$(elf_hex -j 18 -N 2 "$1")" = "b700" ]; }

extract_zip() {
    archive="$1"
    destination="$2"
    mkdir -p "$destination"
    if command -v unzip >/dev/null 2>&1; then
        unzip -q -o "$archive" -d "$destination"
    else
        need "$JDK/bin/jar"
        ( cd "$destination" && "$JDK/bin/jar" xf "$archive" )
    fi
}

ensure_bin() { mkdir -p "$BIN"; }

cleanup_payload() {
    rm -rf "$ARCHIVES"
    log "已删除安装归档，释放磁盘空间"
}
