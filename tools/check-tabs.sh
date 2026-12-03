#!/bin/sh
# Validate the three right-sidebar tab configs (label + panel + params).
#
# Usage:
#   sh tools/check-tabs.sh                    # default app-private dir
#   sh tools/check-tabs.sh /path/to/files/tabs
#
# Exit code: 0 all valid, 1 missing or invalid entries.

dir="${1:-/data/data/com.appine/files/tabs}"

exec python3 - "$dir" <<'PY'
import json
import os
import sys

DEFAULTS = [
    ("系统监控", "ui"),
    ("快捷指令", "ui"),
    ("使用说明", "text"),
]
PANELS = {"monitor", "command", "text", "script", "ui", "empty"}
MIN, MAX = 4, 6

SCRIPT_MAX_ROWS = 8
SCRIPT_MAX_COMMAND = 300
SCRIPT_MAX_NAME = 16
UI_MAX_FILE = 256 * 1024


def check_label(text):
    if not text:
        return False, "空"
    if any(ch.isspace() for ch in text):
        return False, "含空白"
    if len(text) < MIN or len(text) > MAX:
        return False, "%d 字" % len(text)
    return True, "%d 字" % len(text)


def check_script(params):
    rows = params.get("rows")
    if not isinstance(rows, list) or not rows:
        return False, "rows 为空"
    used = 0
    for row in rows:
        if not isinstance(row, dict):
            continue
        command = str(row.get("command") or "").strip()
        if not command:
            continue
        used += 1
        if len(command) > SCRIPT_MAX_COMMAND:
            return False, "command 超过 %d 字" % SCRIPT_MAX_COMMAND
        name = str(row.get("name") or "")
        if name and len(name) > SCRIPT_MAX_NAME:
            return False, "name 超过 %d 字" % SCRIPT_MAX_NAME
    if used == 0:
        return False, "没有可用 command"
    if used > SCRIPT_MAX_ROWS:
        return False, "超过 %d 行" % SCRIPT_MAX_ROWS
    return True, "%d 行" % used


def check_ui(params, files_root):
    path_value = params.get("file")
    if path_value is not None:
        if not isinstance(path_value, str) or not path_value.strip():
            return False, "file 为空"
        relative = path_value.strip()
        if relative.startswith("/") or ".." in relative.split("/"):
            return False, "file 不能越出 files/"
        if not relative.endswith(".json"):
            return False, "file 必须是 .json"
        path = os.path.join(files_root, relative)
        if not os.path.isfile(path):
            return False, "文件不存在: %s" % relative
        size = os.path.getsize(path)
        if size > UI_MAX_FILE:
            return False, "文件超过 256KB"
        try:
            with open(path, "rb") as handle:
                document = json.loads(handle.read().decode("utf-8"))
        except Exception as error:
            return False, "UI JSON 解析失败: %s" % error
        if not isinstance(document, dict):
            return False, "UI 根节点必须是对象"
        try:
            version = int(document.get("version", 1))
        except (TypeError, ValueError):
            return False, "version 非法"
        if version != 1:
            return False, "不支持的 UI DSL 版本"
        if not isinstance(document.get("root"), dict):
            return False, "UI 缺少 root"
        return True, "file=%s (%d B)" % (relative, size)

    inline = params.get("ui")
    if isinstance(inline, dict):
        if not isinstance(inline.get("root"), dict):
            return False, "内联 ui 缺少 root"
        return True, "内联 ui"
    return False, "缺少 file 或 ui"


def load(directory, index, files_root):
    default_label, default_panel = DEFAULTS[index]
    name = "tab%d.json" % (index + 1)
    path = os.path.join(directory, name)

    if not os.path.isfile(path):
        print("%-11s missing   → 回退 %s / %s" % (name, default_label, default_panel))
        return False
    try:
        raw = open(path, "rb").read(64 * 1024 + 1)
        if len(raw) > 64 * 1024:
            print("%-11s bad       文件超过 64KB" % name)
            return False
        text = raw.decode("utf-8").strip()
        if not text:
            print("%-11s bad       空文件" % name)
            return False
        if text.startswith("{"):
            root = json.loads(text)
            label = (root.get("label") or "").strip()
            panel = (root.get("panel") or default_panel).strip()
            params = root.get("params") or {}
            if not isinstance(params, dict):
                params = {}
        else:
            label = text.strip('"').splitlines()[0].strip()
            panel = default_panel
            params = {}
    except Exception as error:
        print("%-11s bad       %s" % (name, error))
        return False

    label_ok, detail = check_label(label)
    panel_ok = panel in PANELS
    extra_ok = True
    extra = ""

    if panel == "command":
        command = str(params.get("command") or "").strip()
        if not command:
            extra_ok = False
            extra = "  command 为空 → empty"
        elif len(command) > 500:
            extra_ok = False
            extra = "  command 超过 500 字"
        else:
            extra = '  command="%s"' % command
    elif panel == "text":
        body = params.get("text")
        if not isinstance(body, str):
            extra_ok = False
            extra = "  text 缺失"
        elif len(body) > 8000:
            extra_ok = False
            extra = "  text 超过 8000 字"
        else:
            extra = "  text %d 字" % len(body)
    elif panel == "script":
        extra_ok, extra = check_script(params)
        extra = "  " + extra
    elif panel == "ui":
        extra_ok, extra = check_ui(params, files_root)
        extra = "  " + extra
    elif panel not in PANELS:
        panel_ok = False

    good = label_ok and panel_ok and extra_ok
    label_out = label if label_ok else "%s → 回退 %s" % (label or "-", default_label)
    panel_out = panel if panel_ok else "%s（未知 → empty）" % panel
    print("%-11s %-7s %s (%s)  panel=%s%s"
          % (name, "ok" if good else "bad", label_out, detail, panel_out, extra))
    return good


def main(directory):
    directory = os.path.normpath(os.path.abspath(directory))
    files_root = os.path.dirname(directory)
    results = [load(directory, index, files_root) for index in range(3)]
    ok = all(results)
    print("")
    print("result: %s" % ("ok" if ok else "需要修复"))
    return 0 if ok else 1


sys.exit(main(sys.argv[1]))
PY
