# AGENTS.md — Appine

Android 终端应用 `com.appine`：多会话终端 + PRoot 上的 Ubuntu 24.04 沙箱。纯 Java 17（无 Kotlin），仅 `arm64-v8a`，不是 Termux。

## 构建与验证

需要 JDK 17、Android SDK API 34、Build Tools 35.0.0；原生库已预编译，不需要 NDK。

```sh
sh gradlew :app:assembleDebug            # 产物 app/build/outputs/apk/debug/
sh gradlew :app:assembleRelease --no-daemon
```

- 仓库里的 `gradlew` 没有可执行位，用 `sh gradlew`（CI 里是 `chmod +x` 后 `./gradlew`）。
- Release 签名读根目录 `keystore.properties`；没有该文件时产出未签名 APK。CI 的坑：`storeFile=proot.keystore` 相对 `app/` 解析，所以密钥放在 `app/proot.keystore`。
- 没有任何单元测试（`core` 只声明了 junit 依赖，无 `src/test`），没有 lint/format 关卡。验证手段就是编过 + `git diff --check` + 针对性自测。
- 首次构建需要联网：wrapper 下载 Gradle 8.11.1，仓库列表首项 `file:///opt/maven-repo` 通常不存在，随后走 aliyun / google / Maven Central。
- `versionCode` / `versionName` 手工在 `app/build.gradle` 维护（当前 48 / 1.0.47）。

CI：`.github/workflows/build.yml`，push `main`、tag `v*`、PR 触发，只构建 `:app:assembleRelease`；密钥经 secrets 注入，缺失时出未签名 APK；tag `v*` 自动发布 `Appine-<version>.apk`。

## 结构

- `:app`（`com.appine`）— UI、`TerminalService`、Ubuntu 安装器、侧栏、插件、各类集成
- `:core`（`com.appine.core`）— PRoot 启动/环境/进程封装，`src/main/jniLibs/arm64-v8a/*.so`
- `:termux-terminal-emulator`（`com.termux.terminal`）— 终端视图与会话 + `libtermux.so`

`:app` 依赖另外两个模块。所有终端共用 `TerminalService` 里的单个 `PRootEngine`，即同一个 rootfs、`HOME=/root`、`/app/bin` 在 PATH 里。

关键入口：`MainActivity`（主界面）、`TerminalService`（会话生命周期，未装 Ubuntu 时触发安装）、`core/.../PRootEngine.java`、`rootfs/UbuntuInstaller.java`、`sidebar/RightSidebar.java`、`plugin/`。

## 容易踩的坑

- 三个模块都固定 `abiFilters 'arm64-v8a'`；加 ABI 必须补原生库。原生 `.so` 是预编译产物，不要试图用 NDK 重建或替换。
- 各模块的 `jniLibs.useLegacyPackaging = true` 是为了让原生库以真实文件解压出来供 PRoot 执行，不要改回默认打包方式。
- Ubuntu rootfs 不随 APK 提供：运行时从 OCI 镜像（先 daocloud 镜像，回退 Docker Hub）下载到 `filesDir/ubuntu-rootfs`，缓存 `filesDir/oci-cache`。离线环境无法完成安装。
- 右侧栏固定 5 个 tab，`RightSidebar.LABELS` + `createPanel(index)` 的 switch 序号一一对应，面板在 `sidebar/panels/`。没有 `tabN.json`、没有热重载；增删 tab 必须改 Java 重新构建。
- 插件包 `.appplugin` 是 ZIP：`manifest.json` 必须在第一个条目，顶层只允许 `manifest.json` 和 `payload/`，安装器还会校验路径、重名、条目数与解压大小。改插件逻辑前先读 `docs/PLUGIN_DEVELOPMENT.md`，参考实现是 `tools/plugins/`。
- `README.md`、`AI_INDEX.md`、`docs/FILE_INDEX.md` 是手写索引且互相引用；新增/重命名入口文件或改动侧栏时同步更新。
- 不要读取或提交 `keystore.properties`、`app/proot.keystore`、`local.properties`、`*.log`；不要编辑 `build/`、`.gradle/`、`tools/__pycache__/`。

## 运行环境（Appine 沙箱内）

会话通常跑在 Appine 的 PRoot Ubuntu 24.04 中：`HOME=/root`，工具链在 `/app/bin`，是假 root（`sudo`、systemd、Docker 都不可用），只接受 ARM64 glibc 二进制（不要放 bionic/Termux 二进制）。Android SDK 由插件提供，用 `$ANDROID_HOME` 而不是猜路径。`fd`/`jq`/`tree` 等常见工具可能缺失，用前先 `command -v`；搜索优先 `rg`，避免把大文件或完整构建日志读进上下文。

## 文档

- `README.md` — 概览、构建、侧栏说明
- `AI_INDEX.md` — 按任务定位源码
- `docs/FILE_INDEX.md` — 文件与功能索引
- `docs/PLUGIN_DEVELOPMENT.md` — 插件格式、清单字段与安装生命周期
