#!/usr/bin/env python3
"""Build six self-contained Appine toolchain plugins from the TaiXu suite archive.

Each package carries its own JDK (per the chosen plan B), only its own archives,
and Appine-native paths: everything installs under {tools} and exposes commands
through {tools}/bin.
"""
import io
import json
import os
import struct
import sys
import zlib
from pathlib import Path

SRC = '/storage/emulated/0/Download/Android全栈开发套件-v1.0.0.txplugin'
OUT = Path('/storage/emulated/0/Download/appine-plugins')
SCRIPTS = Path(__file__).parent / 'scripts'
VERSION = '1.0.0'
JDK = 'jdk-17-aarch64-linux.tar.gz'
GRADLE = 'gradle-8.14.2-bin.zip'
PLATFORM = 'platform-34-ext7_r03.zip'
BUILD_TOOLS = 'build-tools_r35_linux.zip'
SDK_TOOLS = 'android-sdk-tools-static-aarch64.zip'

COMPONENTS = {
    'jdk17': {
        'name': 'JDK 17 + AI CLI 工具集（ARM64）',
        'description': 'OpenJDK 17 ARM64 运行时与编译工具，并集成 rtk、fd、jq、tree、bat、7z。',
        'version': '1.0.1',
        'component': 'jdk',
        'archives': [JDK],
        'debs': 'aitoolkit',
        'local_files': [('files/rtk', 'payload/files/rtk')],
        'links': ['java', 'javac', 'jar', 'javap', 'keytool', 'jarsigner', 'jlink', 'jshell',
                  'rtk', 'fd', 'jq', 'tree', 'bat', '7z'],
        'env': {'JAVA_HOME': '{tools}/jdk'},
        'launch': 'java -version',
    },
    'android-sdk': {
        'name': 'Android SDK 构建套件（ARM64）',
        'description': 'Platform 34、Build-Tools 35、Gradle 8.14.2 与 apk-sign，自带 JDK，可离线打包与签名 APK。adb 使用 Appine Ubuntu 运行时自带版本。',
        'version': '1.0.2',
        'component': 'sdk',
        'archives': [JDK, GRADLE, PLATFORM, BUILD_TOOLS, SDK_TOOLS],
        'links': ['gradle', 'adb', 'aapt2', 'apksigner', 'zipalign', 'd8', 'apk-sign'],
        'env': {'ANDROID_HOME': '{tools}/android-sdk',
                'ANDROID_SDK_ROOT': '{tools}/android-sdk',
                'GRADLE_USER_HOME': '/root/.gradle'},
        'launch': 'gradle --version',
    },
    'android-ndk': {
        'name': 'Android NDK r29（ARM64）',
        'description': 'NDK r29、CMake、Ninja 与 LLVM 原生工具链，用于 C/C++ 与 JNI 构建。',
        'version': '1.0.1',
        'component': 'ndk',
        'archives': ['android-ndk-r29-aarch64.tar.gz', 'cmake-linux-aarch64.tar.gz'],
        # Ninja ships as a single-file zip; ship the binary itself because this
        # package has no JDK/unzip inside the guest.
        'files': {'payload/archives/ninja-linux-aarch64.zip': 'payload/files/ninja'},
        'links': ['cmake', 'ninja', 'clang', 'clang++', 'llvm-ar', 'llvm-strip',
                  'llvm-nm', 'llvm-objcopy', 'llvm-readelf'],
        'env': {'ANDROID_NDK_HOME': '{tools}/ndk',
                'ANDROID_NDK_ROOT': '{tools}/ndk',
                'ANDROID_NDK_VERSION': 'r29'},
        'launch': 'cmake --version',
    },
    'rust-android': {
        'name': 'Rust 1.85 + Android 交叉编译（ARM64）',
        'description': 'Rust 1.85 独立工具链、cargo 与 aarch64-linux-android 标准库，配合 NDK 交叉编译。',
        'component': 'rust',
        'archives': ['rust-1.85.0-aarch64-unknown-linux-gnu.tar.gz',
                     'rust-std-1.85.0-aarch64-linux-android.tar.gz'],
        'links': ['rustc', 'cargo', 'rustdoc'],
        'env': {'RUSTUP_HOME': '{tools}/rust', 'CARGO_HOME': '/root/.cargo'},
        'launch': 'rustc --version',
    },
    'flutter-android': {
        'name': 'Flutter（Android，ARM64）',
        'description': 'Flutter ARM64 slim SDK，自带 JDK、Gradle、Android SDK 与离线 git，可直接构建 Android 应用。',
        'version': '1.0.2',
        'component': 'flutter',
        'archives': [JDK, GRADLE, PLATFORM, BUILD_TOOLS, SDK_TOOLS,
                     'flutter-linux-arm64-android-only-slim.tar.gz'],
        'links': ['flutter', 'dart'],
        'debs': 'git',
        'env': {'FLUTTER_HOME': '{tools}/flutter',
                'ANDROID_HOME': '{tools}/android-sdk',
                'ANDROID_SDK_ROOT': '{tools}/android-sdk',
                'GRADLE_USER_HOME': '/root/.gradle'},
        'launch': 'flutter --version',
    },
    'reverse-kit': {
        'name': 'APK 逆向工具包（ARM64）',
        'description': 'JADX、Apktool、dex-tools、uber-apk-signer 与 ripgrep，自带 JDK，用于反编译与改包。',
        'component': 'reverse',
        'archives': [JDK, 'jadx-1.5.0.zip', 'apktool_2.10.0.jar', 'dex-tools-v2.4.zip',
                     'uber-apk-signer-1.3.0.jar', 'ripgrep-15.2.0-aarch64-unknown-linux-musl.tar.gz'],
        'links': ['jadx', 'apktool', 'd2j-dex2jar', 'd2j-baksmali', 'd2j-smali',
                  'rg', 'uber-apk-signer'],
        'env': {},
        'launch': 'jadx --version',
    },
}



NODE_SRC = '/storage/emulated/0/Download/Node.js&Web全栈套件.txplugin'

COMPONENTS['nodejs-suite'] = {
    'name': 'Node.js 22 全栈运行时（ARM64）',
    'description': 'Node.js 22.22.3、npm 10.9.8、pnpm 12.4.2、yarn 1.22.22 与 corepack，完全离线。',
    'version': '1.0.1',
    'component': 'node',
    'source': NODE_SRC,
    'archives': [],
    'tree': 'payload/runtime/',
    'links': ['node', 'npm', 'npx', 'corepack', 'pnpm', 'pnpx', 'pn', 'pnx', 'yarn'],
    'env': {'NODE_HOME': '{tools}/runtime/22.22.3'},
    'launch': 'node -v',
}

COMPONENTS['node-build-tools'] = {
    'name': 'Node 原生编译工具链（ARM64）',
    'description': 'python3、make、g++、libc6-dev 与 Node 22 头文件，离线编译 node-gyp 原生模块。',
    'version': '1.0.4',
    'component': 'nodebuild',
    'archives': [],
    'debs': 'nodebuild',
    'local_files': [
        ('files/node-headers.tar.gz', 'payload/files/node-headers.tar.gz'),
        ('files/napi-test.c', 'payload/files/napi-test.c'),
    ],
    'links': ['node-gyp-check'],
    'env': {'npm_config_nodedir': '{tools}/node-v22.22.3',
            'npm_config_python': '/usr/bin/python3'},
    'launch': 'node-gyp-check',
}


def dos_time(date_time):
    return ((date_time[3] << 11) | (date_time[4] << 5) | (date_time[5] // 2),
            ((date_time[0] - 1980) << 9) | (date_time[1] << 5) | date_time[2])


class ZipWriter:
    def __init__(self, path):
        self.file = open(path, 'wb')
        self.entries = []
        self.offset = 0

    def _write(self, data):
        self.file.write(data)
        self.offset += len(data)

    def _local(self, name_bytes, method, time, date, crc, csize, usize):
        self._write(struct.pack('<IHHHHHIIIHH', 0x04034b50, 20, 0x0800, method,
                                time, date, crc, csize, usize, len(name_bytes), 0))
        self._write(name_bytes)

    @staticmethod
    def _mode(name, source_mode=0):
        mode = source_mode & 0o777
        if not mode:
            mode = 0o644
        if '/bin/' in name or name.endswith('.sh'):
            mode |= 0o111
        return 0o100000 | mode

    def add_bytes(self, name, data, compress=True):
        name_bytes = name.encode('utf-8')
        mode = self._mode(name)
        crc = zlib.crc32(data) & 0xffffffff
        if compress:
            deflater = zlib.compressobj(9, zlib.DEFLATED, -15)
            payload = deflater.compress(data) + deflater.flush()
            method = 8
        else:
            payload = data
            method = 0
        time, date = dos_time((2026, 1, 1, 0, 0, 0))
        self._local(name_bytes, method, time, date, crc, len(payload), len(data))
        self._write(payload)
        self.entries.append((name_bytes, method, time, date, crc, len(payload), len(data),
                             self.offset - len(payload) - 30 - len(name_bytes), mode))

    def add_raw_stream(self, name, source, info):
        name_bytes = name.encode('utf-8')
        mode = self._mode(name, info.external_attr >> 16)
        time, date = dos_time(info.date_time)
        csize = info.compress_size
        usize = info.file_size
        start = self.offset
        self._local(name_bytes, info.compress_type, time, date, info.CRC, csize, usize)
        remaining = csize
        source.seek(info.header_offset)
        header = source.read(30)
        if len(header) != 30 or struct.unpack('<I', header[:4])[0] != 0x04034b50:
            raise RuntimeError('bad local header for ' + name)
        name_len, extra_len = struct.unpack('<HH', header[26:30])
        source.seek(info.header_offset + 30 + name_len + extra_len)
        while remaining > 0:
            chunk = source.read(min(1 << 20, remaining))
            if not chunk:
                raise RuntimeError('truncated entry ' + name)
            self._write(chunk)
            remaining -= len(chunk)
        self.entries.append((name_bytes, info.compress_type, time, date,
                             info.CRC, csize, usize, start, mode))

    def close(self):
        cd_start = self.offset
        for name_bytes, method, time, date, crc, csize, usize, start, mode in self.entries:
            self._write(struct.pack('<IHHHHHHIIIHHHHHII', 0x02014b50, 0x031E, 20,
                                    0x0800, method, time, date, crc, csize, usize,
                                    len(name_bytes), 0, 0, 0, 0, mode << 16, start))
            self._write(name_bytes)
        cd_size = self.offset - cd_start
        self._write(struct.pack('<IHHHHIIH', 0x06054b50, 0, 0,
                                len(self.entries), len(self.entries),
                                cd_size, cd_start, 0))
        self.file.close()


def build(targets=None):
    import zipfile
    OUT.mkdir(parents=True, exist_ok=True)
    handles = {}

    def source_pair(path):
        if path not in handles:
            handles[path] = (open(path, 'rb'), zipfile.ZipFile(path))
        return handles[path]

    for plugin_id, spec in COMPONENTS.items():
            if targets and plugin_id not in targets:
                continue
            src_path = spec.get('source', SRC)
            source, source_zip = source_pair(src_path)
            index = {info.filename: info for info in source_zip.infolist()}
            version = spec.get('version', VERSION)
            dest = OUT / ('%s-%s.appplugin' % (plugin_id, version))
            print('building', dest.name, flush=True)
            writer = ZipWriter(dest)

            manifest = {
                'schemaVersion': 1,
                'id': plugin_id,
                'name': spec['name'],
                'description': spec['description'],
                'version': version,
                'architectures': ['arm64'],
                'launchType': 'command',
                'installSteps': ['/bin/sh "$APPINE_PLUGIN_PAYLOAD/scripts/install.sh"'],
                'uninstallSteps': ['/bin/sh "$APPINE_PLUGIN_PAYLOAD/scripts/uninstall.sh"'],
                'launchCommand': spec['launch'],
                'verifyCommand': '/bin/sh "$APPINE_PLUGIN_PAYLOAD/scripts/verify.sh"',
                'commandLinks': spec['links'],
                'environment': dict(spec['env'], APPINE_COMPONENT=spec['component']),
                'pathEntries': ['{tools}/bin'],
                'permissions': ['WORKSPACE_READ', 'WORKSPACE_WRITE'],
            }
            writer.add_bytes('manifest.json',
                             json.dumps(manifest, ensure_ascii=False, indent=2).encode('utf-8'))

            for script in ('lib.sh', 'install.sh', 'uninstall.sh', 'verify.sh'):
                writer.add_bytes('payload/scripts/' + script,
                                 (SCRIPTS / script).read_bytes())

            for archive in spec['archives']:
                name = 'payload/archives/' + archive
                info = index.get(name)
                if info is None:
                    raise SystemExit('missing archive in source: ' + name)
                print('  +', archive, '%.1f MB' % (info.file_size / 1048576.0), flush=True)
                writer.add_raw_stream(name, source, info)

            tree_prefix = spec.get('tree')
            if tree_prefix:
                copied = 0
                for info in source_zip.infolist():
                    if info.is_dir() or not info.filename.startswith(tree_prefix):
                        continue
                    writer.add_raw_stream(info.filename, source, info)
                    copied += 1
                print('  * tree %s (%d files)' % (tree_prefix, copied), flush=True)

            for host_name, dest_name in spec.get('local_files', []):
                host_path = Path(__file__).parent / host_name
                store_only = host_name.endswith(('.gz', '.deb', '.xz', '.zip'))
                writer.add_bytes(dest_name, host_path.read_bytes(), compress=not store_only)
                print('  *', dest_name, flush=True)

            for source_name, dest_name in spec.get('files', {}).items():
                if source_name not in index:
                    raise SystemExit('missing file in source: ' + source_name)
                inner_bytes = source_zip.read(source_name)
                with zipfile.ZipFile(io.BytesIO(inner_bytes)) as inner:
                    members = [n for n in inner.namelist() if not n.endswith('/')]
                    if not members:
                        raise SystemExit('empty inner archive: ' + source_name)
                    writer.add_bytes(dest_name, inner.read(members[0]))
                print('  *', dest_name, flush=True)

            deb_dir = Path(__file__).parent / 'debs' / spec['debs'] if spec.get('debs') else None
            if deb_dir is not None and deb_dir.is_dir():
                for deb in sorted(deb_dir.glob('*.deb')):
                    writer.add_bytes('payload/files/debs/' + deb.name,
                                     deb.read_bytes(), compress=False)
                print('  * payload/files/debs (%d debs)' % len(list(deb_dir.glob('*.deb'))), flush=True)

            writer.close()

            # Structural check: manifest must be first, small entries readable,
            # archive streams readable at least at the head.
            with zipfile.ZipFile(dest) as check:
                names = check.namelist()
                if not names or names[0] != 'manifest.json':
                    raise SystemExit('manifest.json is not the first entry in ' + dest.name)
                check.read('manifest.json')
                for name in names:
                    if name.startswith('payload/archives/'):
                        with check.open(name) as stream:
                            if not stream.read(1 << 16):
                                raise SystemExit('empty archive entry ' + name)

            print('  -> %.1f MB' % (dest.stat().st_size / 1048576.0), flush=True)

    if targets:
        return
    readme = OUT / 'README.txt'
    lines = [f'Appine 工具链插件（{len(COMPONENTS)} 个，各自独立，共存时自动硬链接去重）', '']
    for plugin_id, spec in COMPONENTS.items():
        version = spec.get('version', VERSION)
        size = (OUT / ('%s-%s.appplugin' % (plugin_id, version))).stat().st_size / 1048576.0
        lines.append('%-20s %7.0f MB  %s' % (plugin_id, size, spec['name']))
    lines += ['', '在 Appine → 插件中心 → 导入 .appplugin 安装。']
    readme.write_text('\n'.join(lines) + '\n', encoding='utf-8')
    print(readme.read_text())


if __name__ == '__main__':
    build(set(sys.argv[1:]) or None)
