# Appine：AI 与开发者导航

本文档索引当前 Appine Android 应用的代码入口和开发文档。产品概览请先看 [README.md](README.md)。

## 按任务查找

| 任务 | 入口 |
| --- | --- |
| Android 应用入口与主界面 | `app/src/main/java/com/appine/MainActivity.java` |
| 终端服务、会话生命周期与本地 Ubuntu shell | `app/src/main/java/com/appine/TerminalService.java`、`app/src/main/java/com/appine/terminal/` |
| PRoot 启动、运行配置与进程封装 | `core/src/main/java/com/appine/core/PRootEngine.java`、`PRootConfig.java`、`PRootProcess.java` |
| Ubuntu OCI rootfs 安装 | `app/src/main/java/com/appine/rootfs/UbuntuInstaller.java` |
| Ubuntu shell 与设备时区 | `app/src/main/java/com/appine/ubuntu/` |
| 右侧栏与面板（五个固定 Java tab） | `app/src/main/java/com/appine/sidebar/` |
| 已生成模型配置管理 | `app/src/main/java/com/appine/sidebar/panels/OpenCodeConfigsPanel.java`、`OpenCodeProfile.java` |
| 技能管理 | `app/src/main/java/com/appine/sidebar/panels/SkillsPanel.java`、`app/src/main/java/com/appine/skills/` |
| 内置技能模板 | `app/src/main/assets/skills/`、`SkillTemplate.java` |
| 自定义快捷命令 | `app/src/main/java/com/appine/shortcuts/ShortcutStore.java` |
| OpenCode 模型配置面板 | `app/src/main/java/com/appine/sidebar/panels/OpenCodePanel.java`、`app/src/main/java/com/appine/opencode/` |
| 插件包格式、存储与安装 | `app/src/main/java/com/appine/plugin/`、`PluginInstallService.java`、`docs/PLUGIN_DEVELOPMENT.md` |
| SSH 客户端与服务端 | `app/src/main/java/com/appine/ssh/` |
| ADB、配对与设备访问 | `app/src/main/java/com/appine/adb/`、`app/src/main/java/com/appine/device/` |
| 存储挂载与环境变量 | `app/src/main/java/com/appine/storage/`、`app/src/main/java/com/appine/environment/` |
| GitHub 与 ZakoAI 集成 | `app/src/main/java/com/appine/github/`、`app/src/main/java/com/appine/zakoai/` |

## 模块

- `:app` — Android 应用、交互界面、Ubuntu rootfs 安装器、集成服务和侧栏。
- `:core` — PRoot Java API 与随应用打包的 ARM64 原生库。
- `:termux-terminal-emulator` — 终端模拟器视图及终端会话实现。

应用标识为 `com.appine`，最低 Android API 为 24，`compileSdk` 为 34，Java 源码兼容级别为 17；Gradle 配置仅打包 `arm64-v8a`。Ubuntu rootfs 通过网络从 Ubuntu 24.04 OCI 镜像安装，不是随 APK 提供的离线 Alpine 镜像。

## 关键文档

- [关键文件索引](docs/FILE_INDEX.md)
- [插件开发](docs/PLUGIN_DEVELOPMENT.md)

## 构建

构建 APK（需要 JDK 17 和 Android SDK API 34 / Build Tools 35）：

```sh
sh gradlew assembleDebug
sh gradlew assembleRelease
```

Release 签名通过本地 `keystore.properties` 配置；该文件不应提交到仓库。
