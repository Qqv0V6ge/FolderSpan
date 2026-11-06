# CLI Agent TUI 实现说明

交互和执行约束以 [设计](design.md)、[TUI 规范](specs/plugin-cli-agent-tui/spec.md) 和 [CLI 规范](specs/plugin-cli-agent/spec.md) 为准；完成范围保留在 [任务清单](tasks.md)。

`plugin/tooling/src/agent/` 中的应用服务连接普通 CLI 与 TUI；终端、呈现器和视图处理输入、滚动、按需导航和返回层级。凭据按连接隔离，钥匙串不可用时明确提示且不写明文。

累计用量与额度门槛已移除。模型容量、单次输出限制、取消、权限、工程和账号身份、持久化及循环保护继续生效。原请求结果未知时保留身份并禁止重发；缺少用量回执不等于结果未知，不阻止已完成请求继续工具读取或下一轮。

回归入口在 `plugin/tooling/test/`：`agent-tui-*.test.mjs`、`agent-terminal.test.mjs`、`agent-process.test.mjs`、`agent-requests.test.mjs` 及相关应用服务测试。默认参数、双协议、长回答逐行可达、双尺寸 PTY、停止恢复、冲突保护和终端退出是核心验证范围。

本地适配器、播种画面及 loopback PTY 的结果不代表真实付费供应商、Studio 或原生宿主验收；外部环境跳过项和实体输入法行为需要对应环境单独验证。历史测试数量不作为当前源码通过证明。
