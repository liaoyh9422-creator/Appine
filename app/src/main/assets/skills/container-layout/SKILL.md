---
name: "容器目录规范"
description: "当需要决定文件放哪、创建目录、清理空间或判断某路径能不能删时使用；先确认分区与寿命，再动手。"
---
# 容器目录规范

这是一个 PRoot Ubuntu 沙箱，假 root，没有 systemd 和 Docker。放文件前先判断它属于哪个区。

## 分区

| 区 | 路径 | 寿命 |
| --- | --- | --- |
| 系统 | `/` | 重装 Ubuntu 即重置 |
| 持久 | `/app` | 重装系统保留，清应用数据才丢 |
| 临时 | `/tmp` | 随时可删，但不会自动清空 |
| 外部 | `/sdcard/Download`、`/sdcard/Documents` | 属于手机，最持久 |

`/app` 就是安卓应用私有目录，`/tmp` 实际是 `/app/tmp` 的另一种叫法。

## 该放哪

- 项目源码：`/app/workspace/<项目名>`，一个项目一个目录，不放第二份副本
- 临时文件：`/tmp/opencode/<本次会话>/`，结束就删
- 插件数据：只能用 `$APPINE_PLUGIN_DATA`
- 配置：留给 `~/.config`、`~/.cache`、`~/.local`
- 构建产物：留在项目目录内，由 `.gitignore` 兜底

`/app/workspace` 不存在时先 `mkdir -p /app/workspace`。

不要把项目放 `/root`：它属于系统区，重装 Ubuntu 会一起删除。

## 不要碰

- `/app/ubuntu-rootfs`、`/app/plugins/<id>/versions`：删了工具链和系统就没了
- `~/.config/opencode`：模型与技能配置
- `/sdcard` 下的用户文件
- 不要尝试 `sudo`、systemd、Docker，这里都没有

## 判断方法

看到一个文件，能回答三个问题就可以动手：属于哪个区、什么时候会被清掉、删了能不能恢复。答不上来就先问用户。
