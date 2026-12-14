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

clone_hardlink_tree() {
    src="$1"
    dst="$2"
    if command -v python3 >/dev/null 2>&1; then
        python3 - "$src" "$dst" <<'PYEOF'
import os, shutil, sys
src_root, dst_root = sys.argv[1], sys.argv[2]
os.makedirs(dst_root, exist_ok=True)
for dirpath, dirnames, filenames in os.walk(src_root):
    rel = os.path.relpath(dirpath, src_root)
    out_dir = dst_root if rel == "." else os.path.join(dst_root, rel)
    os.makedirs(out_dir, exist_ok=True)
    for d in dirnames:
        s = os.path.join(dirpath, d)
        t = os.path.join(out_dir, d)
        if os.path.islink(s):
            os.symlink(os.readlink(s), t)
    dirnames[:] = [d for d in dirnames if not os.path.islink(os.path.join(dirpath, d))]
    for f in filenames:
        s = os.path.join(dirpath, f)
        t = os.path.join(out_dir, f)
        if os.path.islink(s):
            os.symlink(os.readlink(s), t)
        else:
            try:
                os.link(s, t)
            except OSError:
                shutil.copy2(s, t)
PYEOF
        return $?
    fi
    mkdir -p "$dst"
    (
        cd "$src" || exit 1
        find . -mindepth 1 -type d -exec sh -c 'dst="$1"; shift; for d do mkdir -p "$dst/$d"; done' _ "$dst" {} +
        find . -mindepth 1 -type l -exec sh -c 'dst="$1"; shift; for l do cp -P "$l" "$dst/$l"; done' _ "$dst" {} +
        find . -mindepth 1 -type f -exec sh -c 'dst="$1"; shift; for f do ln "$f" "$dst/$f" 2>/dev/null || cp -p "$f" "$dst/$f"; done' _ "$dst" {} +
    )
}

reuse_existing_tree() {
    sub="$1"
    marker="$2"
    dest="$3"
    label="$4"
    for existing in /app/plugins/*/versions/*/tools/"$sub"; do
        [ -d "$existing" ] || continue
        case "$existing" in
            "$TOOLS"/*) continue ;;
        esac
        [ -e "$existing/$marker" ] || continue
        plugin_root=${existing%%/versions/*}
        grep -Eq '"installed"[[:space:]]*:[[:space:]]*true' "$plugin_root/state.json" 2>/dev/null || continue
        mkdir -p "$(dirname "$dest")"
        rm -rf "$dest"
        if clone_hardlink_tree "$existing" "$dest"; then
            log "复用已安装的 $label（硬链接去重）"
            return 0
        fi
        rm -rf "$dest"
    done
    return 1
}

cleanup_payload() {
    rm -rf "$ARCHIVES" "$PAYLOAD/runtime" "$PAYLOAD/files" "$PAYLOAD/debs" "$PAYLOAD/tools"
    log "已删除安装归档与临时载荷，释放磁盘空间"
}
