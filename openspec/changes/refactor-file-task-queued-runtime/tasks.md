## 1. Implementation
- [x] 1.1 新建队列型 runtime 协议，替换 `manifest/checkpoint` 持久化与测试替身。
- [x] 1.2 重写 `TaskState` 的任务恢复、继续能力判断、取消/完成清理逻辑。
- [x] 1.3 将 `FileState` 的复制、移动、删除目录任务改为 queue 扫描和按头执行。
- [x] 1.4 更新任务相关 UI，展示扫描/执行阶段、队列信息和恢复状态。
- [x] 1.5 补充或更新 runtime/恢复相关测试，并完成 OpenSpec 与 Gradle 验证。
- [x] 1.6 移除文件任务的“重试失败项”入口与专用执行流程，失败恢复统一为“继续任务”。
