#!/bin/sh
# Appine toolchain uninstall. Appine deletes the version directory (tools,
# payload, command links) itself; only paths outside it are cleaned here.
set -eu
COMPONENT="${APPINE_COMPONENT:?缺少 APPINE_COMPONENT}"

case "$COMPONENT" in
    jdk)
        if [ -x "$APPINE_PLUGIN_TOOLS/bin/rtk" ]; then
            "$APPINE_PLUGIN_TOOLS/bin/rtk" init -g --uninstall --no-patch </dev/null >/dev/null 2>&1 || true
        fi
        ;;
    sdk|flutter)
        rm -f /root/.gradle/init.d/appine-android-ndk.gradle 2>/dev/null || true
        ;;
    rust)
        if grep -q 'APPINE_RUST_CONFIG' /root/.cargo/config.toml 2>/dev/null; then
            rm -f /root/.cargo/config.toml
        fi
        ;;
esac

printf '[APPINE] 已清理 %s\n' "$COMPONENT"
