# 右侧栏 Tab 配置规范（tabN.json 决定一切）

名字、面板类型、面板内容都由 `files/tabN.json` 决定，改文件即可生效，不需要重新编译。

---

## 1. 模型

```text
tab1.json ─┐
tab2.json ─┼─▶ TabSpec { label, panel, params } ─▶ Panel 实例 ─▶ 抽屉内容区
tab3.json ─┘
```

- `label`：按钮文案（4–6 字）
- `panel`：用哪种面板（白名单）
- `params`：该面板的参数（内容）

三者都在同一个文件里，改任何一个都会在回到前台时生效。

---

## 2. 文件与默认值

```text
/data/data/com.appine/files/tabs/tab1.json   终端里是 /app/tabs/tab1.json
/data/data/com.appine/files/tabs/tab2.json
/data/data/com.appine/files/tabs/tab3.json
```

只读应用私有目录。默认内容放在 `assets/defaults/tabs/tab1..3.json` 和 `assets/defaults/ui/*.json`，首次启动复制到私有目录：

```json
// tab1.json（同时生成 files/ui/monitor.json）
{"label": "系统监控", "panel": "ui", "params": {"file": "ui/monitor.json"}}
```

```json
// tab2.json（同时生成 files/ui/shortcuts.json）
{"label": "快捷指令", "panel": "ui", "params": {"file": "ui/shortcuts.json"}}
```

```json
// tab3.json
{"label": "使用说明", "panel": "text", "params": {"text": "在 tab3.json 里改这段文字。"}}
```

---

## 3. 字段

| 字段 | 必填 | 规则 |
| --- | --- | --- |
| `label` | 是 | 4–6 个字符，不允许空白；非法回退该 slot 默认值 |
| `panel` | 否 | `monitor` / `command` / `text` / `script` / `ui` / `empty`；缺省按 slot 默认；未知值按 `empty` |
| `params` | 否 | 面板参数对象，≤ 8 KB；按面板类型解释 |

未知字段忽略，可以写备注。

---

## 4. 面板类型

### `monitor` 系统监控

面板里的**显示哪些指标、每块的标题、顺序、刷新间隔**也由 `params` 决定：

```json
{
  "label": "系统监控",
  "panel": "monitor",
  "params": {
    "interval": 1000,
    "metrics": [
      {"id": "pss", "name": "应用内存"},
      {"id": "cpu", "name": "应用 CPU"},
      {"id": "sysmem", "name": "系统内存"},
      {"id": "storage", "name": "存储", "bar": true},
      {"id": "network", "name": "网络"},
      {"id": "uptime", "name": "运行"}
    ]
  }
}
```

支持的指标 id：

| id | 默认名字 | 内容 | 支持进度条 |
| --- | --- | --- | --- |
| `pss` | 应用内存 | PSS + Java 堆 | ✅ |
| `heap` | 堆内存 | Java 堆已用/上限 | ✅ |
| `cpu` | 应用 CPU | CPU% + 线程 + fd | — |
| `threads` | 线程 | 当前线程数 | — |
| `fds` | 文件描述符 | 当前 fd 数 | — |
| `sysmem` | 系统内存 | 可用/总量 | ✅ |
| `storage` | 存储 /data | 可用/总量 | ✅ |
| `network` | 网络（本应用） | 速率 + 累计 | — |
| `uptime` | 运行 | 设备/进程时长 | — |
| `sessions` | 会话 | 终端会话数 | — |

规则：

- `metrics` 缺省时用默认 6 项；数组顺序就是显示顺序
- `name` 1–16 字，超长或为空用默认名
- `bar: false` 可以关掉该块的进度条
- `interval` 500–5000 毫秒，默认 1000
- 未知 id 直接跳过；全部无效时回退默认
- 数值本身由代码采集，JSON 只控制显示哪些、叫什么、什么顺序

### `command` 执行命令

```json
{"label": "命令面板", "panel": "command", "params": {"command": "ls -la"}}
```

- `params.command`：要执行的命令，≤ 500 字符，为空则该 tab 变成 `empty`
- 面板显示命令全文，点「运行」才发送到当前终端会话
- 不会自动执行；命令内容对用户可见、可选中复制

### `text` 显示文字

```json
{"label": "使用说明", "panel": "text", "params": {"text": "第一行\n第二行"}}
```

- `params.text`：≤ 8000 字符，支持 `\n` 换行
- 内容可滚动、可选中复制
- 适合放备忘、命令速查、项目说明

### `script` 定时命令

```json
{"label": "自定义", "panel": "script", "params": {
  "interval": 3000,
  "rows": [
    {"name": "负载", "command": "cat /proc/loadavg"},
    {"name": "温度", "command": "cat /sys/class/thermal/thermal_zone0/temp"}
  ]}}
```

- `params.interval`：1000–30000 毫秒，默认 3000
- `params.rows`：最多 8 行；`name` 为空或超过 16 字时自动命名；`command` ≤ 300 字，空行跳过
- 命令在 Ubuntu 沙箱执行，面板显示期间按 interval 自动执行
- 与 `command` 面板不同：`script` 会定时运行，`command` 只在点击时运行

### `ui` JSON 界面

```json
{"label": "快捷指令", "panel": "ui", "params": {"file": "ui/shortcuts.json"}}
```

- `params.file`：`files/` 下的相对路径，通常放在 `files/ui/`，禁止绝对路径和 `..`
- 也可以内联：`"params": {"ui": { ... }}`，受 `params` 整体 8KB 上限限制
- 布局、控件、绑定、动作见 `docs/UI_DSL.md`
- UI 文件 ≤ 256KB；解析失败时首次显示红字错误，热重载失败保留上一版

### `empty` 占位

```json
{"label": "备用入口", "panel": "empty"}
```

显示该 tab 的名字和一段配置提示。

---

## 5. 生效语义

```text
files/tabs/ 由 FileObserver 监听
  → 文件变化，300ms 防抖
  → 逐个比较 tab1/2/3
  → label 变化：只改按钮文案
  → panel / params 变化：销毁该 slot 的旧面板，按新配置重建
  → 其他 slot 不受影响，终端会话不受影响
```

回到前台（onResume）时也会再对比一次 mtime 作为兜底。

| 改动 | 结果 |
| --- | --- |
| 只改 `label` | 按钮文字变，面板不动 |
| 改 `panel` | 该 slot 面板重建 |
| 改 `params`（命令/文字/指标） | 该 slot 面板重建，内容更新 |
| 改 `panel: ui` 指向的 UI 文件 | 面板按新结构重建（见 UI_DSL.md） |
| 改 tab2，切回 | 只有第二个 tab 变化 |

侧栏打开期间改文件也会刷新，不需要切后台。

## 6. 校验与回退

| 情况 | 结果 |
| --- | --- |
| 名字 3 字 / 7 字 / 含空格 | 回退该 slot 默认名 |
| `panel` 未知 | 按 `empty` 显示 |
| `panel: command` 但命令为空 | 按 `empty` 显示 |
| 命令超过 500 字 | 截断后使用 |
| 文字超过 8000 字 | 截断后使用 |
| `panel: script` 但 `rows` 为空 | 面板显示配置提示 |
| `script` 的 `command` 超过 300 字 / 超过 8 行 | 命令截断，只取前 8 行 |
| `ui` 缺少 `file`/`ui` | 面板显示红字错误 |
| `ui` 文件不存在 / 超过 256KB / JSON 错误 | 首次显示红字错误，热重载保留上一版 |
| `params` 超过 8 KB | 丢弃参数，按默认参数 |
| JSON 语法错误 | 保留上一次有效配置 |
| 文件不存在 | 生成默认文件 |
| 文件超过 64 KB | 只读前 64 KB，通常按非法处理 |

名字非法不影响面板；面板非法不影响名字——两个字段独立回退。

---

## 7. 安全约定

- 只读应用私有目录，`/sdcard` 不参与
- `panel` 是白名单，配置文件不能加载任意代码
- `command` 只在用户点击「运行」时发送；`script` 会按 interval 自动执行，配置时注意命令内容
- `ui` 只描述界面，命令只能出现在 `output` 和动作白名单里，不执行任意代码
- 面板不直接持有 `TerminalService`，统一走 `Host`（`runInTerminal` / `toast` / `sessionCount`）
- 插件/备份不包含这些文件，卸载重装会回到默认

---

## 8. 调试与验收

终端里直接看：

```sh
cat /app/tabs/tab1.json
```

批量检查：

```sh
sh tools/check-tabs.sh
```

输出示例：

```text
tab1.json  ok      系统监控 (4 字)  panel=ui  file=ui/monitor.json (2.1 KB)
tab2.json  ok      快捷指令 (4 字)  panel=ui  file=ui/shortcuts.json (5.0 KB)
tab3.json  bad     工具 (2 字)  panel=text  → 回退 使用说明
```

验收清单：

- [ ] 三个按钮显示三个文件里的 label
- [ ] 只改 tab2，只有第二个按钮变
- [ ] 把 tab2 的 panel 改成 `text`，切回后第二个 tab 变成文字面板
- [ ] 改 `params.text`，切回后内容更新
- [ ] 把 panel 写成未知值，显示 empty 提示
- [ ] 把 tab2 改成 `panel: "ui"` 指向 `ui/shortcuts.json`，显示快捷指令面板
- [ ] 改 UI 文件内容，300ms 内生效
- [ ] 名字 3 字 → 回退默认，面板仍正常
- [ ] 切换 tab 不重建终端、不丢输入
- [ ] 左右抽屉互斥，返回键先关右栏

---

## 9. 新增面板类型（代码）

配置层认 6 种类型；加新类型属于代码改动（并同步 `tools/check-tabs.sh`）：

```text
1. sidebar/panels/ 下实现 RightSidebar.Panel
2. SidebarConfig 白名单加常量
3. RightSidebar.createPanel 的 switch 加分支
4. 本文档第 4 节补参数说明
5. tools/check-tabs.sh 加校验
```

面板实现约定：

- `onCreateView` 只建视图，耗时操作开线程
- `onShow` 启动刷新，`onHide` 停止
- 不读 `tabN.json`，参数由外壳传入
- 异常自己捕获，不能影响其他 tab

---

## 10. 当前覆盖范围

| 能力 | 状态 |
| --- | --- |
| 名字热重载 | ✅ |
| 面板类型切换（6 种） | ✅ |
| 面板参数热重载 | ✅ |
| 新增 tab 数量 | ❌ 固定 3 个 |
| 面板代码热更 | ❌ 需要重新编译安装 |
| 打开侧栏时即时刷新 | ✅ 300ms 防抖 |
