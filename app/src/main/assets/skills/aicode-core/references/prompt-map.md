# AiCode 提示词映射

本技能包参考 AiCode 的内置提示词整理，并按 OpenCode 的技能机制改写为精简版，不逐字复制原文。

| AiCode 源文件 | 内容 | 本包中的位置 |
|---|---|---|
| `00-identity.md` | 身份、职责、官方文档 | `aicode-core` |
| `10-communication.md` | 输出、进度、代码引用、收尾 | `aicode-core` |
| `15-project-rules.md` | 项目规则与冲突优先级 | `aicode-core` |
| `20-coding-discipline.md` | 最小改动、先核实、遵循既有约定 | `aicode-core` |
| `30-comments.md` | 注释只在“为什么”不显而易见时写 | `aicode-core` |
| `40-approach.md` | 自主执行、子代理、待办、自验、如实汇报 | `aicode-core` |
| `50-safety.md` | 不可逆操作、共享状态、环境安装、注入防护、凭据 | `aicode-core` |
| `60-tools-and-paths.md` | 工具选择、文件编辑、路径、子代理 | `aicode-core`、`aicode-subagent` |
| `70-skills-and-mcp.md` | 技能、MCP、插件技能、安装规则 | `aicode-core` |
| `99-runtime-context.md` | 技能/子代理/记忆/项目规则/时间占位符 | `aicode-core` 的运行上下文部分 |
| `agent/auto-mode.md` | AUTO 模式约束 | 未单独成技能；OpenCode 有自身模式机制 |
| `agent/plan-mode.md` | PLAN 只读规划与退出流程 | `aicode-plan` |
| `agent/goal.md` | 长期目标、完成审计、受阻审计 | `aicode-goal` |
| `agent/init.md` | 创建或更新 AGENTS.md | `aicode-init` |
| `agent/commit-generator.md` | Conventional Commits 提交信息 | `aicode-commit` |
| `agent/compact-summary.md` | 上下文压缩摘要 | 未单独成技能；属于内部流程 |
| `agent/title-generator.md` | 会话标题生成 | 未单独成技能；属于内部流程 |
| `agent/subagent-base.md` | 子代理运行基线 | `aicode-subagent` |
| `agent/subagent-context.md` | 子代理身份与上下文 | `aicode-subagent` |

## 为什么不全部做成技能

- `auto-mode` 和 `plan-mode` 与 OpenCode 自身模式机制重叠，直接注册可能造成规则冲突。
- `compact-summary` 和 `title-generator` 是内部生成任务，不应出现在模型的可用技能清单里。
- 技能是按需加载的说明，不替代 OpenCode 的系统提示词；需要全局生效的规则应放在 `AGENTS.md` 或 OpenCode 配置中。
