## Context
插件需要一个面向“配置/设置”场景的轻量持久化能力。这个能力必须：

- 仅作用于当前插件
- 数据写入 `plugin/<pluginId>/data/`
- 支持并发调用下的一致性
- 不依赖插件自己定义文件格式

当前仓库已有主数据库，但它不适合承载“每个插件一份且物理位于插件 `data/` 目录”的存储。

## Goals / Non-Goals
- Goals:
  - 提供 typed preferences bridge API
  - 提供并发写入正确性
  - 提供崩溃后可恢复的持久化
  - 继续纳入插件 `data + cache` 配额
- Non-Goals:
  - 不提供通用 bytes KV
  - 不提供事务
  - 不提供 watch/observe
  - 不提供 list/json/对象嵌套类型

## Decisions
- Decision: 使用插件私有 append-only journal，而不是复用主数据库或引入独立 SQLite 数据库。
  - Why:
    - 数据物理位置必须稳定落在插件 `data/` 目录
    - Android/iOS/JVM 上独立数据库路径的驱动适配复杂度高
    - preferences 数据量小，append-only journal + 内存快照足够高效
- Decision: 读路径基于内存快照，写路径基于插件级 `Mutex` 串行化。
  - Why:
    - 读操作无须阻塞彼此
    - 写操作可保证顺序一致性和配额检查原子性
- Decision: journal 使用 length-prefixed ProtoBuf record。
  - Why:
    - 比 JSON 更紧凑
    - 可以在启动时忽略尾部残缺记录
    - 与现有桥接层已使用的 `kotlinx.serialization.protobuf` 保持一致
- Decision: 当 journal 膨胀到阈值后，重写为单条 `RESET_ALL` 记录。
  - Why:
    - 控制重放成本
    - 避免长时间运行后日志无限增长

## Risks / Trade-offs
- 重写 journal 时会产生临时文件，短时间内会增加额外磁盘占用。
  - Mitigation: 用现有配额检查按“峰值占用”校验；压缩仅在达到阈值时触发
- `long` 在 JS 侧仍然受 safe integer 限制。
  - Mitigation: JS 注入层仅接受/返回 safe integer，并将 long 通过字符串字段穿桥

## Migration Plan
- 新能力为增量能力，无需迁移已有插件数据
- 旧插件不调用 `window.fileManager.preferences` 时行为不变

## Open Questions
- 暂无
