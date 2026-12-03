# Appine 插件开发说明

本文面向插件作者，描述 `.appplugin` 的包结构、清单字段、安装/卸载生命周期、运行环境，以及踩过的坑。
文档内容与 `app/src/main/java/com/appine/plugin/` 的实现一致。

参考实现：仓库内 `tools/plugins/`，把 Android 全栈套件拆成了 8 个真实插件（JDK / SDK / NDK / Rust / Flutter / 逆向 / Node.js / Node 原生工具链），可以直接对照。

---

## 一、包结构

一个插件就是一个 ZIP，扩展名 `.appplugin`：

```text
hello-tool-1.0.0.appplugin
├── manifest.json          # 必须；建议放在 ZIP 第一个条目（导入预览只读到它就停）
└── payload/               # 插件内容，约定目录
    ├── scripts/
    │   ├── install.sh
    │   ├── uninstall.sh
    │   └── verify.sh
    ├── archives/          # 可选，离线归档
    └── files/             # 可选，已经解压好的文件
```

约束（安装时强制检查）：

| 项 | 限制 |
| --- | --- |
| 顶层条目 | 只允许 `manifest.json` 和 `payload/` |
| 路径 | 不允许绝对路径、`..`、反斜杠、冒号 |
| 重名条目 | 不允许 |
| 条目数 | ≤ 20001 |
| 解压后总大小 | ≤ 8 GB |
| `manifest.json` | ≤ 1 MB |

---

## 二、manifest.json

最小可用示例：

```json
{
  "schemaVersion": 1,
  "id": "hello-tool",
  "name": "Hello 工具",
  "description": "演示插件：提供一个 hello 命令",
  "version": "1.0.0",
  "architectures": ["arm64"],
  "launchType": "command",
  "installSteps": ["/bin/sh \"$APPINE_PLUGIN_PAYLOAD/scripts/install.sh\""],
  "uninstallSteps": ["/bin/sh \"$APPINE_PLUGIN_PAYLOAD/scripts/uninstall.sh\""],
  "verifyCommand": "/bin/sh \"$APPINE_PLUGIN_PAYLOAD/scripts/verify.sh\"",
  "launchCommand": "hello --version",
  "commandLinks": ["hello"],
  "environment": { "HELLO_HOME": "{tools}" },
  "pathEntries": ["{tools}/bin"],
  "permissions": ["WORKSPACE_READ", "WORKSPACE_WRITE"]
}
```

### 字段说明

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `schemaVersion` | 是 | 固定 `1` |
| `id` | 是 | `[a-z0-9][a-z0-9-]{1,63}`，全局唯一，决定安装目录 |
| `name` | 是 | 显示名，≤100 字符 |
| `description` | 否 | 导入预览里显示 |
| `version` | 是 | 字母数字与 `._+-`；同版本不能重复安装 |
| `architectures` | 是 | 必须包含 `arm64`（`aarch64` 也认），否则拒绝 |
| `launchType` | 否 | `command` / `pty` / `one_shot`，默认 `command` |
| `installSteps` | 是 | 顺序执行的 shell 命令，≤128 条 |
| `uninstallSteps` | 否 | 卸载前执行，≤128 条 |
| `verifyCommand` | 否 | 安装后校验，退出码非 0 视为失败 |
| `launchCommand` | 否 | 目前只记录在状态里，UI 暂不执行 |
| `commandLinks` | 否 | 要暴露到 `/app/bin` 的命令名，≤64 个 |
| `environment` | 否 | 注入的环境变量，值支持占位符 |
| `pathEntries` | 否 | 追加到 PATH 前面的目录，≤64 个 |
| `permissions` | 否 | 预留字段，目前不参与权限控制 |

未知字段会被忽略，可以放自己的元数据。

---

## 三、生命周期

```text
选择 .appplugin
   ↓  只读取 manifest.json，显示名称/版本/描述
确认安装
   ↓  解压到 staging，校验包结构
   ↓  迁移到 /app/plugins/<id>/versions/<version>/
   ↓  依次执行 installSteps（沙箱内、root、单步 6 小时超时）
   ↓  执行 verifyCommand（60 秒超时）
   ↓  在 /app/bin 生成命令入口
   ↓  写 state.json，安装完成
```

### 安装过程的路径

| 宿主（App 私有目录） | 沙箱内 |
| --- | --- |
| `files/plugins/<id>/versions/<version>` | `/app/plugins/<id>/versions/<version>` |
| 同上 `/payload` | `$APPINE_PLUGIN_PAYLOAD` |
| 同上 `/tools` | `$APPINE_PLUGIN_TOOLS` |
| `files/plugins/<id>/data` | `$APPINE_PLUGIN_DATA` |
| `files/bin` | `/app/bin` |
| `files/workspace` | `/app/workspace` |

`/app` 就是应用私有目录的 bind，然后 `payload/`、`tools/`、`data/` 都是约定目录，插件自己决定怎么用。

### 注入的环境变量

| 变量 | 值 |
| --- | --- |
| `APPINE_PLUGIN_ID` | 插件 id |
| `APPINE_PLUGIN_DIR` | `/app/plugins/<id>/versions/<version>` |
| `APPINE_PLUGIN_TOOLS` | `…/tools` |
| `APPINE_PLUGIN_PAYLOAD` | `…/payload` |
| `APPINE_PLUGIN_DATA` | `/app/plugins/<id>/data` |
| `APPINE_BIN` | `/app/bin` |
| `APPINE_WORKSPACE` | `/app/workspace` |
| `PATH` | `pathEntries` + 基础 PATH |

基础 PATH：

```text
/app/bin:/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/system/bin
```

`environment` 与 `pathEntries` 里可用的占位符：

```text
{id} {version} {tools} {payload} {data} {bin} {workspace}
```

安装成功后，Appine 还会把同样的 PATH/环境变量写到
`/etc/profile.d/50-appine-<id>.sh`，所以 **SSH 登录 shell 也能直接使用插件命令**；
卸载时该文件会自动删除。注意 `ssh host "<命令>"` 这种非登录会话不会读取它，
这是 Unix 的常规行为。

### 安装日志与进度

脚本的 stdout/stderr 会逐行进入插件日志。以 `[APPINE_PROGRESS:` 开头的行会被解析成进度：

```sh
printf '[APPINE_PROGRESS:45] 正在解压 NDK\n'
```

格式必须是：

```text
[APPINE_PROGRESS:<0-100>] 说明
```

### 命令入口

`commandLinks` 里的每个命令，**安装完成时必须存在于** `{tools}/bin/<命令>`，否则安装失败：

```text
命令入口不存在：tools/bin/hello
```

通过校验后，Appine 会在 `/app/bin/<命令>` 写一个包装脚本：

```sh
#!/bin/sh
exec "/app/plugins/<id>/versions/<version>/tools/bin/<命令>" "$@"
# appine-plugin:<id>
```

因此：

- `{tools}/bin/<命令>` 可以是 ELF，也可以是脚本（必须有可执行位）
- `/app/bin` 里同名命令如果被别的程序占用会直接报错
- 命令名只允许 `[A-Za-z0-9][A-Za-z0-9._+-]{0,63}`

### 卸载

1. 执行 `uninstallSteps`（单步 5 分钟超时，失败只记日志）
2. 删除 `/app/bin` 里属于本插件的包装脚本
3. 删除 `versions/` 整个目录（含所有历史版本）
4. 数据目录 `/app/plugins/<id>/data` 默认保留，用户可在确认框里选“同时删除数据”

`state.json` 会记录 `installed`、`error`、`installedAt`、`commands` 等信息，安装失败时保留错误。

### 版本

- 同版本无法重复导入：`该版本已安装，请递增版本号后再导入`
- 升级 = 递增 `version` 后再导入，安装成功后旧版本目录会被自动清理
- 安装成功后会清理该插件的旧版本目录，只保留当前版本
- 需要全部清理时，卸载会删除整个 `versions/`
- 失败后可以用同版本重试（会先清掉半成品目录）

---

## 四、沙箱环境事实

插件脚本运行在 Appine 的 Ubuntu 24.04 PRoot 里：

- 假 root（uid/gid 0），工作目录 `/root`
- `/app` = 应用私有目录；`/system`、`/proc`、`/dev`、`/sys` 从 Android 映射
- `TERM=xterm-256color`，`LANG/LC_ALL=C.UTF-8`
- 默认 shell 是 dash（`/bin/sh`），交互终端是 bash
- **glibc 环境**：只接受 ARM64 + glibc 的二进制
- 运行时会安装 `unzip` / `zip`，并在安装脚本里强制检查；`git`、`file` 等没有
- 用户存储按“存储挂载”配置映射

---

## 五、踩过的坑（务必看）

### 1. 不要打包 bionic / Termux 的二进制

Termux 的 `adb` 解释器是 `/system/bin/linker64`，依赖 `libprotobuf.so`、`libc++_shared.so` 等，在 Ubuntu 里直接报：

```text
CANNOT LINK EXECUTABLE adb: library "libprotobuf.so" not found
```

它还会因为位于 `{tools}/bin` 而**遮蔽**系统自带的同名命令。
优先用 glibc 版本，或者直接调用运行时已有的工具（Appine 的 Ubuntu 运行时自带 `adb`、`curl`、`openssh`）。

### 2. PATH 会遮蔽系统命令

插件 PATH 位于最前面。任何与系统同名的命令（`adb`、`python3`、`node`）都会覆盖系统版本。
不确定时先 `command -v xxx` 看实际解析到哪。

### 3. 先建目录再写文件

我们第一版 NDK 包就栽在这：

```text
cp: cannot create regular file '…/tools/bin/ninja': No such file or directory
```

安装脚本开头统一：

```sh
mkdir -p "$APPINE_PLUGIN_TOOLS/bin"
```

### 4. `unzip` 可以依赖，但权限要留意

Appine 的 Ubuntu 运行时装了 `unzip` / `zip`，运行环境安装脚本会强制检查（缺了直接失败），所以插件里直接用没问题：

```sh
unzip -q -o "$APPINE_PLUGIN_PAYLOAD/archives/tools.zip" -d "$TOOLS/tools"
```

两点注意：

- `unzip` 会按 ZIP 里的 Unix 属性恢复权限；用 `jar` 或 Windows 打的包通常没有这些属性，解出来是 644，需要 `chmod`
- 如果插件要跑在非 Appine 的 rootfs 上，`unzip` 不一定存在；这种情况用 tar，或者打包阶段就解压好放进 `payload/files/`

### 5. ZIP 解出来的文件可能没有可执行位

- `jar xf`：不保留 Unix 权限，一律按默认权限落地
- `unzip`：会按 ZIP 里的 Unix 属性恢复，但 Windows 或 `jar` 打的包通常没有属性，解出来还是 644

所以解压完统一补一句最稳：

```sh
chmod 755 "$BIN/xxx"
```

`tar` 会保留，所以工具链优先用 tar.gz。

### 6. 安装要幂等

同一版本失败后可以重试，脚本会被再跑一遍：

```sh
[ -x "$JDK/bin/java" ] && return 0
```

### 7. 装完删归档

`payload/archives` 在安装后就没用了，删掉能省一半磁盘：

```sh
rm -rf "$APPINE_PLUGIN_PAYLOAD/archives"
```

### 8. 多个插件不要抢同一个环境变量

所有已启用插件的 `environment` 会合并。两个插件都设 `JAVA_HOME` 时，谁生效取决于加载顺序。
做法：只在“主 JDK 插件”里设全局 `JAVA_HOME`，其他插件的包装脚本里局部指定：

```sh
#!/bin/sh
JAVA_HOME="$APPINE_PLUGIN_TOOLS/jdk"; export JAVA_HOME
exec "$APPINE_PLUGIN_TOOLS/gradle/bin/gradle" "$@"
```

### 9. 不要把路径写死成 `/opt` 或 `/app/plugins/<id>`

用 `$APPINE_PLUGIN_TOOLS` / `{tools}`，否则升级、换版本目录都会失效。

### 10. 校验脚本不要用 ELF 断言去检查包装脚本

`is_aarch64_elf` 只能用于真实二进制；包装脚本会被误判：

```text
[APPINE] 校验失败: adb 不是 ARM64 ELF
```

---

## 六、完整示例

`payload/scripts/install.sh`：

```sh
#!/bin/sh
set -eu

PAYLOAD="${APPINE_PLUGIN_PAYLOAD:?}"
TOOLS="${APPINE_PLUGIN_TOOLS:?}"
BIN="$TOOLS/bin"

mkdir -p "$BIN"
printf '[APPINE_PROGRESS:20] 拷贝程序\n'
cp "$PAYLOAD/files/hello" "$BIN/hello"
chmod 755 "$BIN/hello"

printf '[APPINE_PROGRESS:80] 清理归档\n'
rm -rf "$PAYLOAD/archives"
printf '[APPINE_PROGRESS:100] 完成\n'
```

`payload/scripts/verify.sh`：

```sh
#!/bin/sh
set -eu
"${APPINE_PLUGIN_TOOLS}/bin/hello" --version >/dev/null 2>&1 || {
    echo "hello 无法运行" >&2
    exit 7
}
echo "hello 校验通过"
```

`payload/scripts/uninstall.sh`：

```sh
#!/bin/sh
set -eu
# 版本目录和命令入口由 Appine 清理，这里只处理 /root 等外部残留
rm -f /root/.hello.conf 2>/dev/null || true
```

打包：

```sh
cd hello-tool
zip -r hello-tool-1.0.0.appplugin manifest.json payload
```

> 如果用脚本生成 ZIP：`manifest.json` 建议放在第一个条目（导入预览只读到它就停），且 deflate 必须是 **raw deflate**（`zlib.compressobj(9, zlib.DEFLATED, -15)`）；直接用 `zlib.compress` 会得到带 zlib 头的流，`unzip` 报 `invalid compressed data to inflate`。

---

## 七、调试与排错

- 插件中心 → 插件 → **日志**：`install.log`，包含每条命令、输出、退出码
- 安装失败时窗口会显示 `[APPINE] 错误: …`
- 终端里手动验证：

```sh
command -v hello
hello --version
echo $APPINE_PLUGIN_TOOLS   # 普通终端里为空，插件环境只在启动时注入
```

常见错误对照：

| 报错 | 原因 |
| --- | --- |
| `插件包只允许 manifest.json 与 payload/` | 顶层多了文件 |
| `插件包包含不安全路径` | 有绝对路径或 `..` |
| `插件包缺少 manifest.json` | 清单没放在 ZIP 根目录 |
| `非法插件 ID` / `非法命令入口` | 命名不符合正则 |
| `插件必须支持 ARM64` | `architectures` 没写 arm64 |
| `该版本已安装，请递增版本号后再导入` | 同版本重复安装 |
| `命令入口不存在：tools/bin/x` | 安装后没在 `{tools}/bin` 生成 |
| `/app/bin/x 已被其他程序占用` | 命令名与已有文件冲突 |
| `安装步骤失败` / `插件验证失败` | 脚本退出码非 0，看日志最后一行 |
| `invalid compressed data to inflate` | 自己生成 ZIP 时用了 zlib 容器而不是 raw deflate |

---

## 八、参考实现

`tools/plugins/` 是一套真实可用的拆分示例：

- `build_packages.py`：从大归档生成 6 个独立包（原始条目拷贝、清单生成、结构自检）
- `scripts/lib.sh`：ELF/AArch64 断言、tar/zip 解压、日志与进度
- `scripts/install.sh`：按 `APPINE_COMPONENT` 分发的六个组件安装函数
- `scripts/verify.sh` / `uninstall.sh`：按组件校验与清理

适合参考的点：

- 组件分包：一个 manifest 一个 `environment` 组件名，脚本共用
- 每包装自己的 JDK，包装脚本局部设 `JAVA_HOME`，互不干扰
- 归档装完即删，命令全部落在 `{tools}/bin`
- 共享配置（`/root/.gradle`、`/root/.cargo`）只在需要时写，卸载时按标记清理
