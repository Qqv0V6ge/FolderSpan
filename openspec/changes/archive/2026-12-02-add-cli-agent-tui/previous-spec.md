# plugin-cli-agent Specification

## Purpose

定义 FolderSpan 终端插件开发 Agent 的模型接入、SDK 资料、受约束源码修改、任务连续性和验收证据契约，让开发者能够安全恢复任务并核对交付结果，同时明确源码构建与浏览器预览、真实宿主及发布验证的边界。

## Requirements

### Requirement: CLI 提供真实插件开发 Agent

CLI SHALL 使用 Deep Agents 框架提供问答、规划、开发及页面、Action、多语言、修复、审查和发布准备工作流；问答、规划与审查 SHALL 拒绝源码修改。CLI SHALL 复用现有建项入口，不向模型暴露通用终端或依赖安装。

#### Scenario: 在规划模式描述新功能
- **WHEN** 用户运行 `folderspan agent "新增页面" --mode plan`
- **THEN** Agent 可以读取实际工程和 SDK，但不能修改工程文件或项目记忆

### Requirement: 模型接入保护凭据并验证完整协议

CLI SHALL 支持认证平台模型目录及自带 Anthropic Messages、OpenAI Responses 服务。平台 SHALL 沿用原始字节 HMAC 签名；自带 Key SHALL 仅供当前进程使用。流式工具参数、名称、终止及 EOF 未全部通过校验时 SHALL 不执行修改。预算、超时、取消及错误 SHALL 保留可恢复状态。

#### Scenario: 工具参数流截断
- **WHEN** 服务在工具参数或终止确认前断开
- **THEN** 工程保持原内容，CLI 报告中断，不把部分输出当作完成证据

### Requirement: 默认资料绑定工程实际 SDK

CLI SHALL 自动装载带来源及摘要的官方文档、示例、实际 SDK 声明和固定开发规则，提供有界只读检索。同版本 SDK 内容变动或资料损坏 SHALL 阻止自动开发，并保留旧记录。

#### Scenario: SDK 开发版本号相同但声明变化
- **WHEN** 当前工程声明摘要与资料要求不一致
- **THEN** CLI 明确要求更新匹配资料，不静默使用旧 API

### Requirement: 修改可恢复并保护人工内容

所有写入 SHALL 经过全批次校验、恢复保护、项目锁、Git 身份和文件基线核对。模型 SHALL 无法通过框架内置文件工具、子任务或越界路径绕过。每个修改 SHALL 有稳定身份及前后字节记录；恢复 SHALL 核对已应用操作，撤销 SHALL 保留无关改动并拒绝覆盖重叠人工编辑。

#### Scenario: 写入后进程被强制终止
- **WHEN** 源码已经应用但图还未完成，用户恢复原会话
- **THEN** CLI 从完整检查点和修改日志继续，已应用修改不重复执行

#### Scenario: 人工编辑与撤销重叠
- **WHEN** 任务修改的文件后来又被人工更改
- **THEN** 撤销报告冲突并保留当前文件和原始恢复来源

### Requirement: 历史归属和终端协作明确

会话、记忆、队列、事件和恢复数据 SHALL 按本地/账号、工程及 Git 状态隔离；用户 SHALL 能停止、恢复、纠偏、排队、查看差异、撤销及显式维护项目约定。模型切换 SHALL 不隐式改变历史归属，清理 SHALL 保护未确认操作。

#### Scenario: 第二个 CLI 同时运行
- **WHEN** 同一工程已有活动任务
- **THEN** 新进程无法取得写锁，失效旧持有者也不能继续写入或删除新持有者的锁

### Requirement: CLI 交付反映实际证据

开发任务 SHALL 检查当前版本的配置、多语言、类型及完整无签名开发构建，包含仅 Action 工程。报告 SHALL 显示真实变更、知识身份、模型、用量和 `completionScope`。宿主、预览、正式签名及发布 SHALL 使用原入口且在没有实际证据时标记待验证；Agent 依赖及任务资料 SHALL 不进入插件运行包。

#### Scenario: 无签名且没有配对宿主
- **WHEN** 生成源码通过完整开发构建
- **THEN** CLI 可报告源码开发阶段检查通过，但不能报告宿主、正式包或发布通过

### Requirement: 任务验收和证据归约与 Studio 一致

每个开发任务 SHALL 持久化目标修订、任务类型、需求来源、必需验收项和结构化证据。证据 SHALL 绑定任务身份、目标修订、源码 revision 和证据来源；旧 revision、失败、缺失或待复核证据 SHALL 不能满足验收。没有必需验收项的开发任务 SHALL 不能显示为完成。

#### Scenario: 构建证据过期
- **WHEN** 工程修改后仍保留旧 revision 的通过构建
- **THEN** 完成归约将任务标记为 incomplete，并要求当前 revision 重新验证

### Requirement: 连接和会话摘要不保存凭据

CLI SHALL 只支持 OpenAI Responses 和 Anthropic Messages。连接记录 SHALL 只包含模型配置、能力和 revision；Key、平台 token 和刷新 token SHALL 不进入连接、任务、检查点、摘要、日志或交付报告。上下文压缩 SHALL 保留任务契约、工具回合边界、已完成项、待处理项和证据引用。

#### Scenario: 连接 revision 变化
- **WHEN** 同一网关模型配置被修改后再次运行任务
- **THEN** 新请求使用新的连接快照，旧任务报告保留原连接 revision，不静默改写历史

### Requirement: 审查问题可追踪且不能由模型关闭

只读审查 SHALL 记录稳定问题身份、实际源码位置、before/after revision、影响和覆盖限制。源码或基线变化后旧问题 SHALL 进入待复核状态；模型输出 SHALL 不能直接将问题标记为已解决。

#### Scenario: 审查后源码改变
- **WHEN** 审查问题记录的源码 revision 与当前工程不同
- **THEN** 报告将问题标记为 needs-recheck，任务不能因旧审查结果而完成
