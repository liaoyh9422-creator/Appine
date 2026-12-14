#!/bin/sh
# Appine toolchain installer. One script for six self-contained packages;
# APPINE_COMPONENT (from the manifest environment) selects what to install.
set -eu
. "$(dirname "$0")/lib.sh"

install_jdk() {
    if [ ! -x "$JDK/bin/java" ] && ! reuse_existing_tree "jdk" "bin/javac" "$JDK" "JDK 17"; then
        need "$ARCHIVES/jdk-17-aarch64-linux.tar.gz"
        log "解压 JDK 17"
        rm -rf "$JDK" "$TOOLS/.jdk"
        mkdir -p "$TOOLS/.jdk"
        tar -xzf "$ARCHIVES/jdk-17-aarch64-linux.tar.gz" -C "$TOOLS/.jdk"
        found=$(find "$TOOLS/.jdk" -type f -path '*/bin/java' -print | head -n 1)
        [ -n "$found" ] || die "JDK 归档解压失败"
        found=$(dirname "$(dirname "$found")")
        mv "$found" "$JDK"
        rm -rf "$TOOLS/.jdk"
    fi
    is_aarch64_elf "$JDK/bin/java" || die "JDK java 不是 ARM64 ELF"
    is_aarch64_elf "$JDK/bin/javac" || die "JDK javac 不是 ARM64 ELF"
    ensure_bin
    for command in java javac jar javap keytool jarsigner jlink jshell; do
        [ -x "$JDK/bin/$command" ] && ln -sfn "$JDK/bin/$command" "$BIN/$command"
    done
    cat > "$BIN/unzip" <<EOF
#!/bin/sh
archive=
dest=.
while [ "\$#" -gt 0 ]; do
    case "\$1" in
        -d) dest="\$2"; shift 2 ;;
        -q|-qq|-o) shift ;;
        -*) shift ;;
        *) archive="\$1"; shift ;;
    esac
done
[ -n "\$archive" ] || exit 2
mkdir -p "\$dest"
cd "\$dest" && exec "$JDK/bin/jar" xf "\$archive"
EOF
    chmod 755 "$BIN/unzip"
    "$JDK/bin/java" -version >/dev/null 2>&1 || die "java 无法运行"
    log "JDK 17 安装完成"
}

install_gradle() {
    [ -x "$GRADLE/bin/gradle" ] && return 0
    ensure_bin
    if ! reuse_existing_tree "gradle" "lib/gradle-launcher-8.14.2.jar" "$GRADLE" "Gradle 8.14.2"; then
        need "$ARCHIVES/gradle-8.14.2-bin.zip"
        log "解压 Gradle 8.14.2"
        rm -rf "$GRADLE" "$TOOLS/.gradle"
        extract_zip "$ARCHIVES/gradle-8.14.2-bin.zip" "$TOOLS/.gradle"
        found=$(find "$TOOLS/.gradle" -type f -name 'gradle-launcher-8.14.2.jar' -print | head -n 1)
        [ -n "$found" ] || die "Gradle 归档解压失败"
        found=$(dirname "$(dirname "$found")")
        mv "$found" "$GRADLE"
        rm -rf "$TOOLS/.gradle"
    fi
    chmod 755 "$GRADLE/bin/gradle"
    cat > "$BIN/gradle" <<EOF
#!/bin/sh
JAVA_HOME="$JDK"; export JAVA_HOME
PATH="$JDK/bin:\$PATH"; export PATH
exec "$GRADLE/bin/gradle" "\$@"
EOF
    chmod 755 "$BIN/gradle"
    log "Gradle 8.14.2 安装完成"
}

install_platform() {
    [ -s "$SDK/platforms/android-34/android.jar" ] && return 0
    if reuse_existing_tree "android-sdk/platforms/android-34" "android.jar" "$SDK/platforms/android-34" "Android Platform 34"; then
        return 0
    fi
    need "$ARCHIVES/platform-34-ext7_r03.zip"
    log "解压 Android Platform 34"
    rm -rf "$SDK/platforms/android-34" "$TOOLS/.platform"
    extract_zip "$ARCHIVES/platform-34-ext7_r03.zip" "$TOOLS/.platform"
    found=$(find "$TOOLS/.platform" -type f -name android.jar -print | head -n 1)
    [ -n "$found" ] || die "Platform 归档解压失败"
    found=$(dirname "$found")
    mkdir -p "$SDK/platforms"
    mv "$found" "$SDK/platforms/android-34"
    rm -rf "$TOOLS/.platform"
    log "Android Platform 34 安装完成"
}

install_build_tools() {
    if reuse_existing_tree "android-sdk/build-tools/35.0.0" "aapt2" "$BUILD_TOOLS" "Build-Tools 35"; then
        if [ -s "$BUILD_TOOLS/lib/d8.jar" ] && is_aarch64_elf "$BUILD_TOOLS/aapt2"; then
            log "Build-Tools 35 安装完成"
            return 0
        fi
        rm -rf "$BUILD_TOOLS"
    fi
    need "$ARCHIVES/build-tools_r35_linux.zip"
    if [ ! -s "$BUILD_TOOLS/lib/d8.jar" ]; then
        log "解压 Build-Tools 35"
        rm -rf "$BUILD_TOOLS" "$TOOLS/.build-tools"
        extract_zip "$ARCHIVES/build-tools_r35_linux.zip" "$TOOLS/.build-tools"
        found=$(find "$TOOLS/.build-tools" -type f -name source.properties -print | head -n 1)
        [ -n "$found" ] || die "Build-Tools 归档解压失败"
        found=$(dirname "$found")
        mkdir -p "$SDK/build-tools"
        mv "$found" "$BUILD_TOOLS"
        rm -rf "$TOOLS/.build-tools"
    fi
    # Google's archive ships x86 host helpers; keep only Java/JAR assets plus ARM64.
    find "$BUILD_TOOLS" -type f | while IFS= read -r file_path; do
        if is_elf "$file_path" && ! is_aarch64_elf "$file_path"; then
            rm -f "$file_path"
        fi
    done
    need "$ARCHIVES/android-sdk-tools-static-aarch64.zip"
    log "覆盖 ARM64 SDK 工具"
    rm -rf "$TOOLS/.sdk-tools"
    extract_zip "$ARCHIVES/android-sdk-tools-static-aarch64.zip" "$TOOLS/.sdk-tools"
    aapt2=$(find "$TOOLS/.sdk-tools" -type f -name aapt2 -print | head -n 1)
    [ -n "$aapt2" ] || die "缺少 aapt2"
    is_aarch64_elf "$aapt2" || die "aapt2 不是 ARM64"
    cp -a "$(dirname "$aapt2")/." "$BUILD_TOOLS/"
    rm -rf "$TOOLS/.sdk-tools"
    for command in aapt aapt2 aidl zipalign d8 apksigner dexdump split-select; do
        [ -f "$BUILD_TOOLS/$command" ] && chmod 755 "$BUILD_TOOLS/$command"
    done
    log "Build-Tools 35 安装完成"
}

install_adb() {
    ensure_bin
    cat > "$BIN/adb" <<'EOF'
#!/bin/sh
# Never bundle a bionic adb here: it cannot run inside the Ubuntu rootfs and
# would shadow the distro package. Delegate to the runtime's own adb.
if [ -x /usr/bin/adb ]; then
    exec /usr/bin/adb "$@"
fi
echo "adb 未安装：请先在 Appine 里完成 Ubuntu 运行时安装，或执行 apt-get install adb" >&2
exit 127
EOF
    chmod 755 "$BIN/adb"
    log "adb 入口已指向 Ubuntu 运行时的 /usr/bin/adb"
}

install_sdk_layout() {
    mkdir -p "$SDK/platform-tools" "$SDK/licenses"
    [ -x "$BIN/adb" ] && ln -sfn "$BIN/adb" "$SDK/platform-tools/adb"
    printf '\x89\x50\x41\x59\x0d\x0a\x1a\x0a\xd0\x4a\x87\x95\x6d\x7d\x3c\xcf\x9d\nd56f5187d9450ff8409f4ab7c8ab84e9\n' \
        > "$SDK/licenses/android-sdk-license"
    printf '\x89\x50\x41\x59\x0d\x0a\x1a\x0a\xd0\x4a\x87\x95\x6d\x7d\x3c\xcf\x9d\n84831b9409646a918db3050d3fba6e9c\n' \
        > "$SDK/licenses/android-sdk-preview-license"
}

install_gradle_config() {
    mkdir -p /root/.gradle/init.d
    cat > /root/.gradle/gradle.properties <<EOF
# Managed by Appine (android-sdk / flutter-android plugin).
android.builder.sdkDownload=false
android.aapt2FromMavenOverride=$BUILD_TOOLS/aapt2
org.gradle.daemon=false
org.gradle.parallel=false
org.gradle.workers.max=2
org.gradle.jvmargs=-Xmx1024m -XX:MaxMetaspaceSize=384m -XX:+UseSerialGC -Dfile.encoding=UTF-8
kotlin.daemon.jvmargs=-Xmx512m -XX:MaxMetaspaceSize=256m
EOF
    cat > /root/.gradle/init.d/appine-android-ndk.gradle <<'EOF'
// Managed by Appine. Applies the active ARM64 NDK and pins ABI filters.
def appineNdkHome = System.getenv('ANDROID_NDK_HOME')
if (appineNdkHome == null || !new File(appineNdkHome, 'source.properties').isFile()) {
    return
}
def appineNdkProps = new Properties()
new File(appineNdkHome, 'source.properties').withInputStream { appineNdkProps.load(it) }
def appineNdkVersion = appineNdkProps.getProperty('Pkg.Revision', '').trim()
def appineAndroidPlugins = [
    'com.android.application',
    'com.android.library',
    'com.android.dynamic-feature',
    'com.android.test',
    'com.android.kotlin.multiplatform.library'
]
gradle.beforeProject { project ->
    appineAndroidPlugins.each { pluginId ->
        project.pluginManager.withPlugin(pluginId) {
            def androidExtension = project.extensions.findByName('android')
            if (androidExtension != null && androidExtension.hasProperty('ndkPath')) {
                androidExtension.ndkPath = appineNdkHome
            }
        }
    }
}
gradle.projectsEvaluated {
    gradle.rootProject.allprojects.each { project ->
        def androidExtension = project.extensions.findByName('android')
        if (androidExtension == null || !androidExtension.hasProperty('ndkPath')) {
            return
        }
        if (appineNdkVersion && androidExtension.hasProperty('ndkVersion')) {
            androidExtension.ndkVersion = appineNdkVersion
        }
        try {
            def ndkOptions = androidExtension.defaultConfig.ndk
            def abiFilters = ndkOptions.abiFilters
            abiFilters.removeAll(['x86', 'x86_64', 'armeabi-v7a'])
            if (abiFilters.isEmpty()) {
                abiFilters.add('arm64-v8a')
            }
        } catch (Throwable ignored) {
        }
    }
}
EOF
}

install_sdk_links() {
    ensure_bin
    for command in aapt aapt2 aidl zipalign dexdump; do
        [ -f "$BUILD_TOOLS/$command" ] && ln -sfn "$BUILD_TOOLS/$command" "$BIN/$command"
    done
    for command in apksigner d8; do
        [ -f "$BUILD_TOOLS/$command" ] || continue
        cat > "$BIN/$command" <<EOF
#!/bin/sh
JAVA_HOME="$JDK"; export JAVA_HOME
PATH="$JDK/bin:\$PATH"; export PATH
exec "$BUILD_TOOLS/$command" "\$@"
EOF
        chmod 755 "$BIN/$command"
    done
    cat > "$BIN/apk-sign" <<EOF
#!/bin/sh
set -eu
if [ "\$#" -lt 1 ]; then
    echo "用法: apk-sign <未签名.apk> [输出.apk]"
    exit 1
fi
INPUT="\$1"
OUTPUT="\${2:-\${INPUT%.apk}-signed.apk}"
[ -f "\$INPUT" ] || { echo "找不到文件: \$INPUT" >&2; exit 2; }
KS_DIR="/root/.android"
KS="\$KS_DIR/debug.keystore"
if [ ! -f "\$KS" ]; then
    mkdir -p "\$KS_DIR"
    "$BIN/keytool" -genkeypair -keystore "\$KS" -storepass android \
        -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 \
        -validity 10000 -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
TMP="\${TMPDIR:-/tmp}/apine-aligned-\$\$.apk"
"$BIN/zipalign" -p -f 4 "\$INPUT" "\$TMP"
"$BIN/apksigner" sign --ks "\$KS" --ks-pass pass:android \
    --ks-key-alias androiddebugkey --key-pass pass:android \
    --out "\$OUTPUT" "\$TMP"
rm -f "\$TMP"
echo "已签名: \$OUTPUT"
EOF
    chmod 755 "$BIN/apk-sign"
    log "SDK 命令入口创建完成"
}

install_sdk() {
    install_jdk
    install_gradle
    install_platform
    install_build_tools
    install_adb
    install_sdk_layout
    install_gradle_config
    install_sdk_links
}

install_ndk() {
    ensure_bin
    if [ ! -s "$NDK/source.properties" ]; then
        need "$ARCHIVES/android-ndk-r29-aarch64.tar.gz"
        log "解压 NDK r29"
        rm -rf "$NDK" "$TOOLS/.ndk"
        mkdir -p "$TOOLS/.ndk"
        tar -xzf "$ARCHIVES/android-ndk-r29-aarch64.tar.gz" -C "$TOOLS/.ndk"
        found=$(find "$TOOLS/.ndk" -type f -name source.properties -print | head -n 1)
        [ -n "$found" ] || die "NDK 归档解压失败"
        found=$(dirname "$found")
        mv "$found" "$NDK"
        rm -rf "$TOOLS/.ndk"
    fi
    clang=$(find "$NDK/toolchains/llvm/prebuilt" \( -type f -o -type l \) -name clang -print | head -n 1)
    [ -n "$clang" ] || die "NDK 缺少 clang"
    is_aarch64_elf "$clang" || die "NDK clang 不是 ARM64"

    need "$ARCHIVES/cmake-linux-aarch64.tar.gz"
    if [ ! -x "$TOOLS/cmake/bin/cmake" ]; then
        log "解压 CMake"
        rm -rf "$TOOLS/cmake" "$TOOLS/.cmake"
        mkdir -p "$TOOLS/.cmake"
        tar -xzf "$ARCHIVES/cmake-linux-aarch64.tar.gz" -C "$TOOLS/.cmake"
        found=$(find "$TOOLS/.cmake" -type f -path '*/bin/cmake' -print | head -n 1)
        [ -n "$found" ] || die "CMake 归档解压失败"
        mv "$(dirname "$(dirname "$found")")" "$TOOLS/cmake"
        rm -rf "$TOOLS/.cmake"
    fi

    if [ ! -x "$BIN/ninja" ]; then
        log "安装 Ninja"
        need "$PAYLOAD/files/ninja"
        cp "$PAYLOAD/files/ninja" "$BIN/ninja"
        chmod 755 "$BIN/ninja"
    fi

    ensure_bin
    ln -sfn "$TOOLS/cmake/bin/cmake" "$BIN/cmake"
    clang_dir=$(dirname "$clang")
    for tool in clang clang++ llvm-ar llvm-ranlib llvm-strip llvm-objcopy llvm-readelf; do
        [ -e "$clang_dir/$tool" ] && ln -sfn "$clang_dir/$tool" "$BIN/$tool"
    done
    for api in 21 23 24 26 28 29 30 31 32 33 34 35; do
        for tool in "aarch64-linux-android$api-clang" "aarch64-linux-android$api-clang++"; do
            [ -e "$clang_dir/$tool" ] && ln -sfn "$clang_dir/$tool" "$BIN/$tool"
        done
    done
    for tool in llvm-objdump llvm-nm llvm-strings llvm-cxxfilt; do
        [ -e "$clang_dir/$tool" ] && ln -sfn "$clang_dir/$tool" "$BIN/$tool"
    done
    [ -e "$clang_dir/llvm-readelf" ] && ln -sfn "$clang_dir/llvm-readelf" "$BIN/readelf"
    [ -e "$clang_dir/llvm-objdump" ] && ln -sfn "$clang_dir/llvm-objdump" "$BIN/objdump"
    [ -e "$clang_dir/llvm-nm" ] && ln -sfn "$clang_dir/llvm-nm" "$BIN/nm"
    [ -e "$clang_dir/llvm-strings" ] && ln -sfn "$clang_dir/llvm-strings" "$BIN/strings"
    [ -e "$clang_dir/llvm-cxxfilt" ] && ln -sfn "$clang_dir/llvm-cxxfilt" "$BIN/cxxfilt"
    [ -e "$clang_dir/llvm-cxxfilt" ] && ln -sfn "$clang_dir/llvm-cxxfilt" "$BIN/c++filt"
    log "NDK / CMake / Ninja 安装完成"
}

install_rust() {
    if [ ! -x "$RUST/bin/rustc" ]; then
        need "$ARCHIVES/rust-1.85.0-aarch64-unknown-linux-gnu.tar.gz"
        log "解压 Rust 1.85.0"
        rm -rf "$RUST" "$TOOLS/.rust"
        mkdir -p "$TOOLS/.rust" "$RUST"
        tar -xf "$ARCHIVES/rust-1.85.0-aarch64-unknown-linux-gnu.tar.gz" \
            -C "$TOOLS/.rust" --strip-components=1
        [ -x "$TOOLS/.rust/install.sh" ] || die "Rust 归档缺少 install.sh"
        sh "$TOOLS/.rust/install.sh" --prefix="$RUST" \
            --components=rustc,cargo,rust-std-aarch64-unknown-linux-gnu \
            --disable-ldconfig >/dev/null 2>&1
        rm -rf "$TOOLS/.rust"
    fi
    need "$ARCHIVES/rust-std-1.85.0-aarch64-linux-android.tar.gz"
    if [ ! -d "$RUST/lib/rustlib/aarch64-linux-android" ]; then
        log "安装 aarch64-linux-android 标准库"
        rm -rf "$TOOLS/.rust-std"
        mkdir -p "$TOOLS/.rust-std"
        tar -xf "$ARCHIVES/rust-std-1.85.0-aarch64-linux-android.tar.gz" \
            -C "$TOOLS/.rust-std" --strip-components=1
        sh "$TOOLS/.rust-std/install.sh" --prefix="$RUST" --disable-ldconfig >/dev/null 2>&1
        rm -rf "$TOOLS/.rust-std"
    fi
    ensure_bin
    chmod 755 "$RUST/bin/"* 2>/dev/null || true
    for command in rustc cargo rustdoc; do
        [ -x "$RUST/bin/$command" ] && ln -sfn "$RUST/bin/$command" "$BIN/$command"
    done
    mkdir -p /root/.cargo
    if ! grep -q 'APPINE_RUST_CONFIG' /root/.cargo/config.toml 2>/dev/null; then
        cat > /root/.cargo/config.toml <<'EOF'
# APPINE_RUST_CONFIG
# Linker/ar are resolved from PATH: install the android-ndk plugin to cross-build.
[target.aarch64-linux-android]
linker = "aarch64-linux-android29-clang"
ar = "llvm-ar"

[source.crates-io]
replace-with = 'tuna'

[source.tuna]
registry = "sparse+https://mirrors.tuna.tsinghua.edu.cn/crates.io-index/"
EOF
    fi
    log "Rust 与 Android 交叉编译配置完成"
}


install_node() {
    log "部署 Node.js 22.22.3"
    mkdir -p "$TOOLS/runtime"
    RT="$TOOLS/runtime/22.22.3"
    node_src="$PAYLOAD/runtime/22.22.3/bin/node"
    if [ -f "$node_src" ]; then
        chmod 755 "$node_src" 2>/dev/null || true
    fi
    if [ -x "$node_src" ]; then
        rm -rf "$RT"
        mv "$PAYLOAD/runtime/22.22.3" "$RT"
        rm -rf "$PAYLOAD/runtime"
    elif [ -f "$RT/bin/node" ]; then
        chmod 755 "$RT/bin/node" 2>/dev/null || true
    fi
    [ -x "$RT/bin/node" ] || die "缺少可执行的 node: $RT/bin/node"
    chmod 755 "$RT/bin/node"
    for exe in "$RT"/lib/node_modules/pnpm/node_modules/@pnpm/exe.*/*; do
        [ -f "$exe" ] && chmod 755 "$exe"
    done
    [ -x "$RT/bin/node" ] || die "node 部署失败"

    ensure_bin
    ln -sfn "$RT/bin/node" "$BIN/node"
    write_node_exec() {
        name="$1"
        target="$2"
        printf '#!/bin/sh\nexec "%s/bin/node" "%s" "$@"\n' "$RT" "$target" > "$BIN/$name"
        chmod 755 "$BIN/$name"
    }
    write_node_exec npm "$RT/lib/node_modules/npm/bin/npm-cli.js"
    write_node_exec npx "$RT/lib/node_modules/npm/bin/npx-cli.js"
    write_node_exec corepack "$RT/lib/node_modules/corepack/dist/corepack.js"
    write_node_exec pnpm "$RT/lib/node_modules/pnpm/bin/pnpm.mjs"
    write_node_exec pnpx "$RT/lib/node_modules/pnpm/bin/pnpx.mjs"
    write_node_exec yarn "$RT/lib/node_modules/yarn/bin/yarn.js"
    write_node_exec pn "$RT/lib/node_modules/pnpm/bin/pnpm.mjs"
    write_node_exec pnx "$RT/lib/node_modules/pnpm/bin/pnpx.mjs"
    log "Node.js 与包管理器命令入口创建完成"
}

install_nodebuild() {
    export DEBIAN_FRONTEND=noninteractive
    debs="$PAYLOAD/files/debs"
    if [ -d "$debs" ]; then
        log "安装编译工具链（python3 / make / g++ / libc6-dev）"
        # dpkg processes archives in argument order, which can violate
        # pre-depends (python3-minimal sort before python3.12-minimal), so run
        # several passes until the toolchain is actually usable.
        for pass in 1 2 3; do
            log "dpkg 安装第 $pass 轮"
            dpkg -i "$debs"/*.deb 2>&1 || true
            dpkg --configure -a 2>&1 || true
            if command -v python3 >/dev/null 2>&1 \
                    && command -v g++ >/dev/null 2>&1 \
                    && command -v make >/dev/null 2>&1; then
                break
            fi
        done
    fi
    command -v g++ >/dev/null 2>&1 || die "g++ 安装失败"
    command -v make >/dev/null 2>&1 || die "make 安装失败"
    command -v python3 >/dev/null 2>&1 || die "python3 安装失败（检查 python3 依赖 deb）"
    rm -rf "$debs"

    need "$PAYLOAD/files/node-headers.tar.gz"
    log "解压 Node 头文件"
    mkdir -p "$TOOLS"
    rm -rf "$TOOLS/node-v22.22.3"
    tar -xzf "$PAYLOAD/files/node-headers.tar.gz" -C "$TOOLS"
    [ -f "$TOOLS/node-v22.22.3/include/node/node_api.h" ] || die "头文件解压失败"
    need "$PAYLOAD/files/napi-test.c"
    cp "$PAYLOAD/files/napi-test.c" "$TOOLS/napi-test.c"

    ensure_bin
    cat > "$BIN/node-gyp-check" <<'EOF'
#!/bin/sh
set -eu
ROOT="${APPINE_PLUGIN_TOOLS:?缺少 APPINE_PLUGIN_TOOLS}"
OUT="${TMPDIR:-/tmp}/appine-napi-$$.node"
g++ -shared -fPIC -DNAPI_VERSION=8 -DNODE_GYP_MODULE_NAME=appine_check \
    -I "$ROOT/node-v22.22.3/include/node" -o "$OUT" "$ROOT/napi-test.c"
echo "编译自检通过: $OUT"
EOF
    chmod 755 "$BIN/node-gyp-check"
    "$BIN/node-gyp-check" >/dev/null 2>&1 || die "编译自检失败"
    log "原生编译工具链就绪"
}

install_git() {
    if command -v git >/dev/null 2>&1; then
        rm -rf "$PAYLOAD/files/debs"
        log "git 已存在: $(git --version)"
        return 0
    fi
    debs="$PAYLOAD/files/debs"
    if [ ! -d "$debs" ]; then
        log "警告：插件未携带 git 依赖，跳过"
        return 0
    fi
    log "安装 git 与离线依赖"
    dpkg -i "$debs"/*.deb >/dev/null 2>&1 || true
    if ! command -v git >/dev/null 2>&1; then
        dpkg --configure -a >/dev/null 2>&1 || true
    fi
    command -v git >/dev/null 2>&1 || die "git 安装失败"
    rm -rf "$debs"
    log "git 安装完成: $(git --version)"
}

install_flutter() {
    need "$ARCHIVES/flutter-linux-arm64-android-only-slim.tar.gz"
    if [ ! -x "$FLUTTER/bin/flutter" ]; then
        log "解压 Flutter"
        rm -rf "$FLUTTER" "$TOOLS/.flutter"
        mkdir -p "$TOOLS/.flutter"
        tar -xzf "$ARCHIVES/flutter-linux-arm64-android-only-slim.tar.gz" -C "$TOOLS/.flutter"
        found=$(find "$TOOLS/.flutter" -type f -path '*/bin/flutter' -print | head -n 1)
        [ -n "$found" ] || die "Flutter 归档解压失败"
        found=$(dirname "$(dirname "$found")")
        mv "$found" "$FLUTTER"
        rm -rf "$TOOLS/.flutter"
    fi
    ensure_bin
    cat > "$BIN/flutter" <<EOF
#!/bin/sh
JAVA_HOME="$JDK"; export JAVA_HOME
PATH="$JDK/bin:\$PATH"; export PATH
exec "$FLUTTER/bin/flutter" "\$@"
EOF
    cat > "$BIN/dart" <<EOF
#!/bin/sh
JAVA_HOME="$JDK"; export JAVA_HOME
PATH="$JDK/bin:\$PATH"; export PATH
exec "$FLUTTER/bin/dart" "\$@"
EOF
    chmod 755 "$BIN/flutter" "$BIN/dart"
    ENGINE="$FLUTTER/bin/cache/artifacts/engine"
    if [ -x "$ENGINE/linux-arm64/gen_snapshot" ]; then
        for mode in release profile; do
            target="$ENGINE/android-arm64-$mode/linux-arm64"
            mkdir -p "$target" 2>/dev/null || true
            [ -e "$target/gen_snapshot" ] || ln -sf "$ENGINE/linux-arm64/gen_snapshot" "$target/gen_snapshot" 2>/dev/null || true
        done
    fi
    log "Flutter 安装完成"
}

install_reverse() {
    ensure_bin
    if [ -f "$ARCHIVES/ripgrep-15.2.0-aarch64-unknown-linux-musl.tar.gz" ] && [ ! -x "$BIN/rg" ]; then
        log "解压 ripgrep"
        rm -rf "$TOOLS/.rg"
        mkdir -p "$TOOLS/.rg"
        tar -xzf "$ARCHIVES/ripgrep-15.2.0-aarch64-unknown-linux-musl.tar.gz" -C "$TOOLS/.rg"
        found=$(find "$TOOLS/.rg" -type f -name rg -print | head -n 1)
        [ -n "$found" ] || die "ripgrep 解压失败"
        is_aarch64_elf "$found" || die "ripgrep 不是 ARM64"
        cp "$found" "$BIN/rg"
        chmod 755 "$BIN/rg"
        rm -rf "$TOOLS/.rg"
    fi

    if [ -f "$ARCHIVES/jadx-1.5.0.zip" ] && [ ! -d "$TOOLS/jadx" ]; then
        log "解压 JADX"
        rm -rf "$TOOLS/.jadx"
        extract_zip "$ARCHIVES/jadx-1.5.0.zip" "$TOOLS/.jadx"
        found=$(find "$TOOLS/.jadx" -type f -name jadx -print | head -n 1)
        [ -n "$found" ] || die "JADX 解压失败"
        mkdir -p "$TOOLS/jadx"
        cp -a "$(dirname "$(dirname "$found")")/." "$TOOLS/jadx/"
        chmod 755 "$TOOLS/jadx/bin/jadx" 2>/dev/null || true
        rm -rf "$TOOLS/.jadx"
    fi
    if [ -x "$TOOLS/jadx/bin/jadx" ]; then
        cat > "$BIN/jadx" <<EOF
#!/bin/sh
JAVA_HOME="$JDK"; export JAVA_HOME
PATH="$JDK/bin:\$PATH"; export PATH
exec "$TOOLS/jadx/bin/jadx" "\$@"
EOF
        chmod 755 "$BIN/jadx"
    fi

    if [ -f "$ARCHIVES/apktool_2.10.0.jar" ]; then
        mkdir -p "$TOOLS/lib"
        cp "$ARCHIVES/apktool_2.10.0.jar" "$TOOLS/lib/apktool.jar"
        cat > "$BIN/apktool" <<EOF
#!/bin/sh
exec "$JDK/bin/java" -jar "$TOOLS/lib/apktool.jar" "\$@"
EOF
        chmod 755 "$BIN/apktool"
    fi

    if [ -f "$ARCHIVES/dex-tools-v2.4.zip" ] && [ ! -d "$TOOLS/dex-tools" ]; then
        log "解压 dex-tools"
        rm -rf "$TOOLS/.d2j"
        extract_zip "$ARCHIVES/dex-tools-v2.4.zip" "$TOOLS/.d2j"
        found=$(find "$TOOLS/.d2j" -type f -name 'd2j-dex2jar.sh' -print | head -n 1)
        [ -n "$found" ] || die "dex-tools 解压失败"
        mkdir -p "$TOOLS/dex-tools"
        cp -a "$(dirname "$found")/." "$TOOLS/dex-tools/"
        chmod 755 "$TOOLS/dex-tools/"*.sh 2>/dev/null || true
        rm -rf "$TOOLS/.d2j"
    fi
    for script in "$TOOLS/dex-tools"/*.sh; do
        [ -f "$script" ] || continue
        name=$(basename "$script" .sh)
        cat > "$BIN/$name" <<EOF
#!/bin/sh
JAVA_HOME="$JDK"; export JAVA_HOME
PATH="$JDK/bin:\$PATH"; export PATH
exec "$script" "\$@"
EOF
        chmod 755 "$BIN/$name"
    done

    if [ -f "$ARCHIVES/uber-apk-signer-1.3.0.jar" ]; then
        mkdir -p "$TOOLS/lib"
        cp "$ARCHIVES/uber-apk-signer-1.3.0.jar" "$TOOLS/lib/uber-apk-signer.jar"
        cat > "$BIN/uber-apk-signer" <<EOF
#!/bin/sh
exec "$JDK/bin/java" -jar "$TOOLS/lib/uber-apk-signer.jar" "\$@"
EOF
        chmod 755 "$BIN/uber-apk-signer"
    fi
    log "逆向工具安装完成"
}

install_ai_toolkit() {
    export DEBIAN_FRONTEND=noninteractive
    debs="$PAYLOAD/files/debs"
    if [ -d "$debs" ] && ls "$debs"/*.deb >/dev/null 2>&1; then
        log "安装 AI CLI 工具包（fd / jq / tree / bat / 7z）"
        dpkg -i "$debs"/*.deb >/dev/null 2>&1 || dpkg --configure -a >/dev/null 2>&1 || true
        rm -rf "$debs"
    fi
    command -v fdfind >/dev/null 2>&1 || die "fd-find 安装失败"
    command -v batcat >/dev/null 2>&1 || die "bat 安装失败"
    command -v 7z >/dev/null 2>&1 || die "7zip 安装失败"
    command -v jq >/dev/null 2>&1 || die "jq 安装失败"
    command -v tree >/dev/null 2>&1 || die "tree 安装失败"

    ensure_bin
    ln -sfn "$(command -v fdfind)" "$BIN/fd"
    ln -sfn "$(command -v batcat)" "$BIN/bat"
    ln -sfn "$(command -v 7z)" "$BIN/7z"
    ln -sfn "$(command -v jq)" "$BIN/jq"
    ln -sfn "$(command -v tree)" "$BIN/tree"

    if [ -f "$PAYLOAD/files/rtk" ]; then
        mv -f "$PAYLOAD/files/rtk" "$BIN/rtk"
        chmod 755 "$BIN/rtk"
    fi
    [ -x "$BIN/rtk" ] || die "缺少 rtk"
    is_aarch64_elf "$BIN/rtk" || die "rtk 不是 ARM64 ELF"

    if ! "$BIN/rtk" init -g --opencode --auto-patch --trust-filters </dev/null >/dev/null 2>&1; then
        "$BIN/rtk" init -g --opencode --no-patch --no-trust-filters </dev/null >/dev/null 2>&1 || true
    fi
    log "AI CLI 工具集成完成"
}

case "${APPINE_COMPONENT:?缺少 APPINE_COMPONENT}" in
    jdk) install_jdk; install_ai_toolkit ;;
    sdk) install_sdk ;;
    ndk) install_ndk ;;
    rust) install_rust ;;
    flutter) install_jdk; install_gradle; install_platform; install_build_tools; install_adb; install_sdk_layout; install_gradle_config; install_sdk_links; install_git; install_flutter ;;
    reverse) install_jdk; install_reverse ;;
    node) install_node ;;
    nodebuild) install_nodebuild ;;
    *) die "未知组件: $APPINE_COMPONENT" ;;
esac

cleanup_payload
log "安装完成: $APPINE_COMPONENT"
