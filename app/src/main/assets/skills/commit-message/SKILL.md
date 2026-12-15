---
name: "Git 提交信息"
description: "当需要根据 git diff 生成一行 Conventional Commits 提交信息时使用；只输出提交信息，不输出解释或 Markdown。"
---
# Git 提交信息

根据传入的 git diff 生成一行符合 Conventional Commits 规范的提交信息。

## 格式

```text
<type>(<scope>): <subject>
```

`scope` 可选。

## type

只使用以下类型：

```text
feat
fix
refactor
docs
style
chore
ci
build
perf
test
```

## 规则

- `subject` 用清晰简练的中文，句末不加句号。
- 提炼变更的核心目的，不简单罗列被修改的文件名。
- 输出必须且只有单行，控制在 50 字以内。
- 不输出 Markdown 引用标记。
- 不输出解释、前缀或多余文字。

## 示例

```text
fix(opencode): 修复模型配置 Key 未写入请求头
```

```text
feat(sidebar): 新增技能管理面板
```

只输出最终的提交信息。
