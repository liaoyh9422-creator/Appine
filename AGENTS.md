# AGENTS.md — Appine

本文件面向在此仓库工作的 AI 编码代理。项目是 Android 终端应用 **Appine**，不是 Termux 环境；路径和工具以实际运行环境为准。

## 项目概览

Appine 是 Android 上的终端应用：提供多会话终端、基于 PRoot 的 Ubuntu 24.04 沙箱、固定右侧栏、插件中心，以及 SSH、ADB、存储挂载等集成。

- 应用 ID：`com.appine`
- 最低 API：24，`compileSdk` 34，Build Tools 35
- 语言：Java 17
- ABI：仅 `arm64-v8a`
- Ubuntu rootfs 从 OCI 镜像下载安装，不是随 APK 内置的 Alpine/Glibc 旧运行时

## 运行环境

在 Appine 自带的 Ubuntu 24.04 ARM64/PRoot 沙箱中：

- `HOME=/root`，工作区：`/app/workspace`
- 工具链入口在 `/app/bin`
- 假 root，无真实 root 权限；不要尝试 `sudo` 或系统级修改
- 只接受 ARM64 glibc 二进制；不要放入 bionic/Termux 二进制
- 这里没有 systemd、Docker 或完整桌面环境

在其他环境（Termux、桌面 Linux、Android 本机）开发时，先确认 `pwd`、`command -v` 和实际 SDK 路径，不要照搬 `/app/...` 路径。

## 可用工具

Appine 沙箱中通常可用：

```text
git curl ssh rg
node npm pnpm
java javac gradle
aapt2 apksigner d8 zipalign adb
unzip zip tar
```

通常**不可用**，不要假设存在：

```text
rtk fd jq tree bat fzf tmux micro 7z
```

需要时先 `command -v <tool>`。搜索优先用 `rg`；避免把超大文件或完整构建日志直接读入上下文。

## 构建

需要 JDK 17、Android SDK API 34、Build Tools 35。

仓库中的 `gradlew` 可能没有可执行位，使用：

```sh
sh gradlew assembleDebug
sh gradlew assembleRelease
```

产物在 `app/build/outputs/apk/`。Release 签名依赖本地 `keystore.properties`；没有该文件时产物为未签名 APK。

不要提交：

```text
keystore.properties
app/proot.keystore
local.properties
releases/
app/build/  core/build/  termux-terminal-emulator/build/
.gradle/
```

## 代码结构

```text
app/                       Android 应用：UI、终端服务、Ubuntu 安装器、侧栏、集成
core/                      PRoot 引擎 API 与 ARM64 原生库
termux-terminal-emulator/  终端模拟器与会话模块
docs/                      架构、插件与文件索引
tools/                     图标生成与插件打包脚本
```

关键入口：

- 主界面：`app/src/main/java/com/appine/MainActivity.java`
- 终端生命周期：`app/src/main/java/com/appine/TerminalService.java`
- PRoot：`core/src/main/java/com/appine/core/PRootEngine.java`
- Ubuntu 安装：`app/src/main/java/com/appine/rootfs/UbuntuInstaller.java`
- 侧栏：`app/src/main/java/com/appine/sidebar/`（五个固定 Java tab）
- 插件：`app/src/main/java/com/appine/plugin/`

## 编码约定

- 使用 Java 17，4 空格缩进，遵循周围代码风格；不要把 Kotlin 引入现有 Java 模块。
- 不要编辑 `build/`、`.gradle/`、`tools/__pycache__/` 等生成目录。
- 修改前先读相关实现和文档；保持公开 API 与现有命名一致。
- 不要为了让代码“更严格”而随意改变配置语义或增加硬校验；本项目偏好宽容、可回退的配置行为。
- 右侧栏固定五个 tab，全部由 Java 面板实现：`SystemMonitorPanel`、`ShortcutsPanel`、`OpenCodePanel`、`OpenCodeConfigsPanel`、`SkillsPanel`；不读取 `tabN.json`，也没有热重载。新增 tab 需要改 `RightSidebar` 并重新构建。`ShortcutsPanel` 的自定义命令保存在 `ShortcutStore`，每条命令可设置是否自动回车；已生成的 OpenCode 配置由 `OpenCodeConfigsPanel` 管理；OpenCode 技能（`~/.config/opencode/skills`）由 `SkillsPanel` 管理；内置模板位于 `app/src/main/assets/skills/`，安装时才复制到技能目录。
- 插件包是 `.appplugin`（ZIP），`manifest.json` 必须是第一个条目，顶层只允许 `manifest.json` 和 `payload/`。

## 验证

当前没有单元测试套件。常用静态验证：

```sh
git diff --check
```

修改侧栏面板时，同时检查：

- `README.md`
- `docs/FILE_INDEX.md`
- `docs/PLUGIN_DEVELOPMENT.md`

## 文档

- `README.md` — 项目概览、构建、右侧栏说明
- `AI_INDEX.md` — 按任务定位源码
- `docs/FILE_INDEX.md` — 文件与功能入口索引
- `docs/PLUGIN_DEVELOPMENT.md` — 插件格式与安装生命周期

## 安全

- 不要读取、打印或提交 `keystore.properties`、`app/proot.keystore`、`local.properties` 中的密钥内容。
- 不要把 API Key、令牌、密码写入项目文件或提交到 Git；使用环境变量或私有文件引用。
- 涉及 root、Shizuku、ADB 设备控制的操作，只有用户明确要求时才执行。
