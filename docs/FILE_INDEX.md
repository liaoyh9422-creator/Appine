# Appine 项目文件索引

本文档按功能列出当前源码和主要配置入口。产品概览见 [README](../README.md)，模块关系见 [AI 与开发者导航](../AI_INDEX.md)。

## 根目录

| 路径 | 用途 |
| --- | --- |
| `settings.gradle` | Gradle 工程名与模块声明 |
| `build.gradle` | Android Gradle Plugin 与仓库配置 |
| `app/build.gradle` | Android 应用 SDK、版本、签名和依赖配置 |
| `gradle/wrapper/` | Gradle Wrapper 配置与运行器 |
| `keystore.properties.example` | 本地 Release 签名配置模板 |
| `README.md` | 项目介绍、构建和配置入口 |
| `AI_INDEX.md` | 按开发任务定位源码与文档 |

## Gradle 模块

| 模块 | 入口与职责 |
| --- | --- |
| `:app` | `app/src/main/java/com/appine/`；Android UI、终端服务、Ubuntu 安装器、插件和设备集成 |
| `:core` | `core/src/main/java/com/appine/core/`；PRoot 启动 API、环境配置、证书和进程封装 |
| `:termux-terminal-emulator` | `termux-terminal-emulator/src/main/java/com/termux/terminal/`；终端模拟器、会话及 JNI 后端 |

## 主要功能入口

| 功能 | 文件/目录 |
| --- | --- |
| 主界面 | `app/src/main/java/com/appine/MainActivity.java`、`app/src/main/res/layout/activity_main.xml` |
| 终端生命周期与会话 | `app/src/main/java/com/appine/TerminalService.java`、`app/src/main/java/com/appine/terminal/` |
| PRoot 引擎与配置 | `core/src/main/java/com/appine/core/PRootEngine.java`、`PRootConfig.java`、`PRootProcess.java` |
| Ubuntu OCI 安装与运行时包 | `app/src/main/java/com/appine/rootfs/UbuntuInstaller.java`、`RuntimePackInstaller.java` |
| Ubuntu shell 与时区 | `app/src/main/java/com/appine/ubuntu/` |
| 侧栏与面板（五个固定 Java tab） | `app/src/main/java/com/appine/sidebar/` |
| 自定义快捷命令存储 | `app/src/main/java/com/appine/shortcuts/ShortcutStore.java` |
| OpenCode 模型配置 | `app/src/main/java/com/appine/sidebar/panels/OpenCodePanel.java`、`app/src/main/java/com/appine/opencode/` |
| 已生成配置管理 | `app/src/main/java/com/appine/sidebar/panels/OpenCodeConfigsPanel.java`、`OpenCodeProfile.java` |
| 技能管理 | `app/src/main/java/com/appine/sidebar/panels/SkillsPanel.java`、`app/src/main/java/com/appine/skills/` |
| 内置技能模板 | `app/src/main/assets/skills/`、`SkillTemplate.java` |
| 插件管理 | `app/src/main/java/com/appine/plugin/`、`PluginInstallService.java`、`docs/PLUGIN_DEVELOPMENT.md` |
| SSH | `app/src/main/java/com/appine/ssh/`、`SshClientActivity.java`、`SshServerActivity.java` |
| ADB 与设备访问 | `app/src/main/java/com/appine/adb/`、`app/src/main/java/com/appine/device/` |
| 存储挂载与环境变量 | `app/src/main/java/com/appine/storage/`、`app/src/main/java/com/appine/environment/` |
| GitHub 与 ZakoAI | `app/src/main/java/com/appine/github/`、`app/src/main/java/com/appine/zakoai/` |
| 内置 OpenCode 插件包 | `app/src/main/assets/plugins/` |
| 内置运行时 Debian 包 | `app/src/main/assets/runtime-debs/` |
| PRoot ARM64 原生库 | `core/src/main/jniLibs/arm64-v8a/` |
| Termux JNI 库 | `termux-terminal-emulator/src/main/jniLibs/arm64-v8a/libtermux.so` |

## 文档与工具

- `docs/PLUGIN_DEVELOPMENT.md` — 插件包结构、安装生命周期和开发约定。
- `tools/plugins/` — 插件包生成脚本、安装脚本及插件构建资源。
- `tools/gen_icons.py`、`tools/*preview*.py`、`tools/contact_sheet.py` — 启动器图标生成与预览工具。

## 当前构建配置摘要

应用 ID 为 `com.appine`；最低 Android API 24，`compileSdk` 34，Java 兼容级别 17，目标 ABI 为 `arm64-v8a`。Ubuntu 24.04 ARM64 rootfs 在首次运行时从 OCI 镜像下载并展开，不属于随 APK 内置的 Alpine/Glibc 旧运行时。
