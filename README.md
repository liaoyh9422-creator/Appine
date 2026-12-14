# Appine

**Appine 是一款 Android 终端应用，提供固定右侧栏和基于 PRoot 的 Ubuntu 24.04 沙箱。** 面向 ARM64 设备，无需 root 即可使用。

[项目文件索引](docs/FILE_INDEX.md) · [AI 与开发者导航](AI_INDEX.md)

## 功能

- **终端会话**：支持多个本地会话、终端字号与配色、剪贴板交互及虚拟控制键。
- **Ubuntu 沙箱**：从 OCI 镜像层安装 Ubuntu 24.04 ARM64 rootfs，通过 PRoot 运行 Linux 命令。首次安装需要网络连接。
- **固定右侧栏**：五个 tab 全部由 Java 面板实现：系统监控、快捷指令、模型配置、配置管理、技能管理。
- **OpenCode 模型配置**：检测/安装 OpenCode，配置自定义 Base URL、API Key 和模型。
- **插件中心**：可安装 JDK、Android SDK/NDK、Rust、Flutter、逆向工具、Node.js 工具链等。
- **连接与设备工具**：SSH 客户端/服务端、ADB 配对与连接、可选的 Shizuku 或 root 设备访问，以及存储挂载。
- **其他集成**：环境变量、GitHub、启动器图标切换和本地 ZakoAI API 中继。
- 沙箱时区跟随设备，并配置网络所需的证书。

## 下载

最新 APK 见 [GitHub Releases](https://github.com/liaoyh9422-creator/Appine/releases/latest)。

## 构建

需要 JDK 17 和 Android SDK（API 34、Build Tools 35）。项目已包含构建所需的 ARM64 原生库，当前配置不需要单独安装 NDK。

```sh
sh gradlew assembleDebug
sh gradlew assembleRelease
```

仓库不包含签名密钥。若需本地签名发布版本，将 `keystore.properties.example` 复制为 `keystore.properties` 并填写自己的密钥信息；没有该文件时，Release 产物为未签名 APK。构建产物位于 `app/build/outputs/apk/`。

## 右侧栏

右侧栏固定五个 tab，全部由 Java 面板实现：

- **系统监控**：`SystemMonitorPanel`
- **快捷指令**：`ShortcutsPanel`，内置常用命令，并支持用户添加自定义命令；自定义命令可选择发送后是否自动回车。
- **模型配置**：`OpenCodePanel`，只负责新建配置
- **配置管理**：`OpenCodeConfigsPanel`，编辑、启用/停用、设为生效、删除已生成配置
- **技能管理**：`SkillsPanel`，管理 `~/.config/opencode/skills` 下的 SKILL.md，支持新建、编辑、启用/停用、删除；内置 AiCode 提示词模板，按需手动安装

不再读取 `tabN.json`，也没有配置文件监听或热重载。修改 tab 需要改代码并重新构建。

## 仓库结构

```text
app/                       Android 应用、终端、Ubuntu 安装器、侧栏与集成
core/                      PRoot 引擎 API 与 ARM64 原生库
termux-terminal-emulator/  终端模拟器库模块
docs/                      架构、插件与设备文档
tools/                     图标与插件打包辅助工具
```

## 文档

- [项目文件索引](docs/FILE_INDEX.md)
- [插件开发](docs/PLUGIN_DEVELOPMENT.md)
- [MIT 许可证](LICENSE)
