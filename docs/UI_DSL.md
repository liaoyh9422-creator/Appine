# Appine 侧栏 UI DSL 规范 v1

Java 只提供底层零件，界面怎么拼、怎么摆、显示什么、点了做什么，全部写在 JSON 里。
改文件即生效，不需要重新编译。

---

## 1. 文件与入口

tab 配置里用 `panel: "ui"` 指向一个 UI 文件：

```json
// files/tabs/tab1.json
{
  "label": "我的面板",
  "panel": "ui",
  "params": { "file": "ui/home.json" }
}
```

- 文件放在 `files/ui/` 下，只能放应用私有目录
- 也支持内联：`"params": { "ui": { ... } }`，适合很小的面板
- 修改后 300ms 内自动重建，不需要切后台

---

## 2. 文档结构

```json
{
  "version": 1,
  "refresh": 1000,
  "vars": { "count": 0 },
  "root": { "type": "column", "children": [] }
}
```

| 字段 | 含义 |
| --- | --- |
| `version` | 固定 1，以后升级靠它兼容 |
| `refresh` | 数据绑定刷新间隔 500–60000 毫秒，默认 1000 |
| `vars` | 初始变量，`set` 动作可改 |
| `root` | 根节点 |

---

## 3. 布局模型

两种，可以嵌套混用：

**弹性布局（默认）**

```json
{ "type": "row", "gap": 8, "padding": 12, "align": "center", "children": [] }
```

- `row`：水平排列；`column`：垂直排列；`stack`：层叠
- `flex: 1` 占剩余空间（相当于 weight）
- `width` / `height`：固定 dp、`match`、`wrap`；百分比在 v1.1 支持，v1 用 `flex` 代替
- `gap`、`padding`、`margin`
- `align`：`start` / `center` / `end` / `stretch`
- `justify`：主轴分布 `start` / `center` / `end` / `space-between`

**绝对布局**

```json
{ "type": "stack", "children": [
  { "type": "text", "text": "A", "position": "absolute", "x": 10, "y": 20 },
  { "type": "text", "text": "B", "position": "absolute", "x": 10, "y": 60, "width": 120 }
]}
```

- 只有放在 `stack` 里的节点能用 `position: "absolute"`
- `x` `y` `width` `height` 单位 dp

---

## 4. 控件清单 v1

| type | 用途 | 主要属性 |
| --- | --- | --- |
| `column` | 纵向容器 | `gap` `padding` `align` `justify` `children` |
| `row` | 横向容器 | 同上 |
| `stack` | 层叠容器 | `children`，子节点可用绝对定位 |
| `text` | 文本 | `text` `size` `color` `weight` `lines` `selectable` |
| `button` | 按钮 | `text` `onClick` `color` `background` `radius` `height` |
| `progress` | 进度条 | `value` `max` `color` `height` |
| `output` | 命令输出 | `command` `interval` `monospace` `maxLines` |
| `spacer` | 占位 | `height` 或 `flex` |

> `divider` / `spacer` 不要写 `wrap`：它们是裸 View，`wrap_content` 会占满剩余空间。1.0.40 起即使省略 `height` 也会按 1dp/0dp 固定。
| `divider` | 分隔线 | `color` `height`（默认 1dp） |

v1 不做：输入框、列表、图片、图表。这些是 v1.1/v2，避免第一版就陷进状态和滚动。

### 已实现（1.0.38）

| 项 | 状态 |
| --- | --- |
| column / row / stack | ✅ |
| text / button / progress / output / divider / spacer | ✅ |
| `{{metric:*}}` / `{{var:*}}` / `{{file:*}}` / `{{session:count}}` | ✅ |
| run / daemon / toast / set / copy / open / refresh | ✅ |
| 结构变化重建、数据变化只更新 | ✅ |
| 文件监听热重载（300ms 防抖） | ✅ |
| 百分比宽高、exec、输入框/列表/图片/图表 | ⏳ v1.1 |

示例文件：`docs/examples/ui-monitor.json`，可直接放到 `files/ui/monitor.json` 使用。

---

## 5. 数据绑定

字符串里用 `{{...}}` 插值，每次刷新重新求值：

| 写法 | 结果 |
| --- | --- |
| `{{metric:cpu}}` | 应用 CPU 百分比 |
| `{{metric:pss}}` | 应用 PSS（自动格式化） |
| `{{metric:sysmem}}` | 系统可用/总量 |
| `{{metric:storage}}` | /data 可用/总量 |
| `{{metric:network}}` | 本应用速率 |
| `{{metric:uptime}}` | 设备/进程时长 |
| `{{metric:threads}}` / `{{metric:fds}}` / `{{metric:sessions}}` | 对应数值 |
| `{{var:name}}` | 变量 |
| `{{file:path}}` | 文件前 200 字节，单行化 |
| `{{session:count}}` | 会话数 |

- 求值失败保留上一次的值，首次失败显示 `—`
- 命令**不**允许出现在绑定里，只在 `output` 节点和动作里执行
- `progress.value` 也接受绑定：`"value": "{{metric:cpu}}"`

---

## 6. 动作

`onClick` 是动作数组，按顺序执行：

```json
"onClick": [
  { "action": "run",   "command": "df -h /" },
  { "action": "toast", "text": "已发送" },
  { "action": "set",   "var": "count", "value": "1" }
]
```

| action | 参数 | 行为 |
| --- | --- | --- |
| `run` | `command` | 发送到当前终端会话，没有会话时自动新建 |
| `daemon` | `command` | 在沙箱后台执行，shell 退出后子进程继续存活，适合启动服务 |
| `exec` | `command` `var` | 在沙箱执行，输出写入变量（v1.1） |
| `toast` | `text` | 短提示 |
| `set` | `var` `value` | 写变量（支持 `{{var:x}}` 自增写法 v1.1） |
| `open` | `url` | 用系统浏览器打开 |
| `copy` | `text` | 复制到剪贴板 |
| `refresh` | 无 | 立即刷新绑定 |

动作失败只 toast 提示，不影响其他动作。

---

## 7. 样式

颜色用 token，避免写死色值：

| token | 含义 |
| --- | --- |
| `text` | 主文字 |
| `dim` | 次要文字 |
| `accent` | 蓝色强调 |
| `green` / `red` / `yellow` | 状态色 |
| `bg` / `surface` / `border` | 背景/表面/边框 |

- 也接受 `#RRGGBB`
- `size` 单位 sp，默认 12
- `weight`：`normal` / `bold` / `mono`
- `radius` 默认 8dp
- 不写样式就用主题默认值

---

## 8. 限制与校验

| 项 | 限制 | 超限处理 |
| --- | --- | --- |
| 文件大小 | ≤ 256 KB | 拒绝加载，保留上一版 |
| 节点数 | ≤ 200 | 超出部分忽略 |
| 嵌套深度 | ≤ 12 | 超出部分忽略 |
| 文本长度 | ≤ 4000 字 | 截断 |
| 命令长度 | ≤ 300 字 | 截断 |
| 刷新间隔 | 500–60000 ms | 夹到范围内 |
| 未知 type | — | 显示占位块，不崩溃 |
| 非法属性 | — | 用默认值 |

文件整体解析失败时**保留上一次成功的界面**，不清空。

---

## 9. 热重载语义

```text
监听 files/ui/ 与 files/tabs/
  → 文件变化，300ms 防抖
  → 重新解析
  → 结构变化：重建整棵视图树
  → 只有绑定/文本变化：不重建，只更新值
```

- 重建时滚动位置尽量保留（按节点 `id`）
- 变量 `vars` 在重建时保留同名的值
- 命令输出节点重建后立即执行一次

---

## 10. 示例：用 DSL 重写系统监控

`files/ui/monitor.json`：

```json
{
  "version": 1,
  "refresh": 1000,
  "root": {
    "type": "column",
    "padding": 14,
    "gap": 10,
    "children": [
      { "type": "text", "text": "应用内存", "size": 10, "color": "dim", "weight": "bold" },
      { "type": "text", "text": "PSS {{metric:pss}} · 堆 {{metric:heap}}", "size": 12 },
      { "type": "progress", "value": "{{metric:heap_used}}", "max": 100, "height": 8 },

      { "type": "text", "text": "处理器", "size": 10, "color": "dim", "weight": "bold" },
      { "type": "row", "gap": 8, "align": "center", "children": [
        { "type": "text", "text": "{{metric:cpu}}", "size": 12, "flex": 1 },
        { "type": "text", "text": "{{metric:threads}} 线程 · {{metric:fds}} fd", "size": 11, "color": "dim" }
      ]},

      { "type": "text", "text": "系统内存", "size": 10, "color": "dim", "weight": "bold" },
      { "type": "text", "text": "{{metric:sysmem}}", "size": 12 },
      { "type": "progress", "value": "{{metric:sysmem_used}}", "max": 100, "height": 8 },

      { "type": "text", "text": "存储", "size": 10, "color": "dim", "weight": "bold" },
      { "type": "text", "text": "{{metric:storage}}", "size": 12 },
      { "type": "progress", "value": "{{metric:storage_used}}", "max": 100, "height": 8 },

      { "type": "text", "text": "网络", "size": 10, "color": "dim", "weight": "bold" },
      { "type": "text", "text": "{{metric:network}}", "size": 12 },

      { "type": "text", "text": "运行", "size": 10, "color": "dim", "weight": "bold" },
      { "type": "text", "text": "{{metric:uptime}}", "size": 12 },

      { "type": "row", "gap": 8, "children": [
        { "type": "button", "text": "刷新", "height": 40, "flex": 1, "onClick": [
          { "action": "refresh" },
          { "action": "toast", "text": "已刷新" }
        ]},
        { "type": "button", "text": "磁盘详情", "height": 40, "flex": 1, "onClick": [
          { "action": "run", "command": "df -h /" }
        ]}
      ]},

      { "type": "text", "text": "命令输出", "size": 10, "color": "dim", "weight": "bold" },
      { "type": "output", "command": "free -h | sed -n 2p", "interval": 5000 }
    ]
  }
}
```

---

## 11. Java 侧零件清单

| 零件 | 暴露方式 |
| --- | --- |
| 命令执行（沙箱） | `output.command`、`exec` |
| 终端写入 | `run` |
| 系统指标 | `{{metric:*}}` |
| 文件读取 | `{{file:path}}` |
| 变量 | `vars`、`set`、`{{var:*}}` |
| 剪贴板 | `copy` |
| 打开链接 | `open` |
| 提示 | `toast` |
| 会话数 | `{{session:count}}` |

v1.1 再加：`exec` 结果绑定、输入框、列表、图片、HTTP。

---

## 12. 兼容策略

- `version` 只增不减；解析器遇到高版本拒绝加载并保留旧界面
- 新增控件/属性不影响旧文档
- 废弃属性标记后至少保留两个版本
- 文件加载失败永远回退到上一次成功的树

---

## 13. 明确不做的事

- 不做通用脚本语言（不嵌 JS/Lua），逻辑靠动作和变量
- 不做每帧重建的立即模式，数据刷新与视图重建分离
- 不允许 JSON 定义新的 Java 行为，只能调用白名单动作
- 不允许访问私有目录以外的配置
