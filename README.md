# Appine

Android 上的终端 + Ubuntu 沙箱，右侧栏由 JSON 配置，不需要 root。

> Appine is an Android terminal with a configurable sidebar and a PRoot-based Ubuntu sandbox.

---

## 功能

- **终端**：多会话、本地 Ubuntu 24.04 rootfs、终端字号与配色
- **沙箱**：PRoot 免 root 运行 Linux；`apt`、SSH、Git、开发工具链
- **右侧栏**：3 个固定 tab，名字、面板、内容全部由 `files/tabs/tabN.json` 决定
- **UI DSL v1**：`files/ui/*.json` 描述界面，支持 text / button / progress / output / divider / spacer、flex / stack、绑定与动作
- **插件中心**：JDK、Android SDK、NDK、Rust、Flutter、逆向、Node.js、Node 原生工具链
- **其他**：SSH 服务端/客户端、存储挂载、环境变量、图标切换
- 沙箱时区自动跟随设备

## 下载

最新 APK 见 [Releases](https://github.com/liaoyh9422-creator/Appine/releases/latest)。

## 构建

需要 JDK 17、Android SDK（compileSdk 34、build-tools 35）。

```sh
sh gradlew assembleRelease
```

仓库**不包含签名密钥**。如果要发布自己的版本：

```sh
cp keystore.properties.example keystore.properties
# 填入自己的 storePassword / keyAlias / keyPassword
```

没有 `keystore.properties` 时仍可构建未签名 release。

## 侧栏配置

配置只读写应用私有目录：

```text
/data/data/com.appine/files/tabs/tab1.json
/data/data/com.appine/files/tabs/tab2.json
/data/data/com.appine/files/tabs/tab3.json
/data/data/com.appine/files/ui/*.json
```

- Tab 配置规范：`docs/TAB_HOT_RELOAD.md`
- UI DSL 规范：`docs/UI_DSL.md`
- 插件开发：`docs/PLUGIN_DEVELOPMENT.md`
- 插件打包脚本在 `tools/plugins/`；`debs/` 与大体积归档未入库。

默认配置来自 `app/src/main/assets/defaults/`，首次启动复制到私有目录。修改后约 300ms 热重载。

## 仓库结构

```text
app/                       Android 应用与侧栏/面板
core/                      PRoot 引擎
termux-terminal-emulator/  终端视图模块
docs/                      配置、DSL、插件、避坑文档
tools/                     校验脚本与插件打包脚本
```

## 相关文档

- 引擎原始文档：`README.engine.md`、`README.zh-CN.md`、`README.ja-JP.md`
- 架构与避坑：`docs/ARCHITECTURE.md`、`docs/SPEC_AND_PITFALLS.md`

## License

MIT，见 [LICENSE](LICENSE)。
