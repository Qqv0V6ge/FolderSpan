# 统一存储第二阶段兼容清单

## 基线与发布依据

本阶段以客户端提交 b2dfcd8bab686b1b27b2db6a083ed7ff5e52fece 及已归档的 `2026-11-01-add-unified-storage-mvp` 最终规格为基线。MVP 最终验收为 30/30；其真实 OAuth、刷新和撤销已有记录，不沿用设计前言中的历史未完成描述。

远端仓库不是浅克隆，2026-11-01 的本地 `git tag --list` 为空；`git ls-remote --tags origin` 因 GitHub 无可用凭据失败。CI 分别使用 App 发布和 `headless-v*` 的独立发布线。现有记录不足以确认这些对象是否已发布；不能从没有本地 tag 推断从未发布。

| 对象 | 发布证据 | 兼容判断 | 迁移判断 | 版本判断 |
| --- | --- | --- | --- | --- |
| 五类旧连接、云盘扩展配置 | 无可读取的相关发布 tag，发布状态未知 | 保持协议名称、字段编号与默认值 | 本阶段未改连接 SQL schema 和加密存储格式，不需要就本次字段改动迁移旧连接 | 不自动提升 App/Headless 发布版本 |
| 同步任务 | 同上 | 旧任务可读；过滤、冲突、调度与来源引用默认值保留 | 新增身份字段须追加并有默认值，不重排旧字段 | 发布版本待有依据时另行判断 |
| 文件任务检查点 | 同上 | 旧 v1–v3 可读，省略版本字段仍解释为 v3 | 本阶段追加可空会话引用；不改写已有检查点 | 会话检查点显式 v4，引用格式 v1；独立于应用发布版本 |

## 固定样本与验证范围

`core/src/commonTest/kotlin/com/folderspan/ui/state/main/UnifiedStorageCompatibilityTest.kt` 保存固定 Base64 ProtoBuf 样本，载荷依据 MVP 字段布局手工固定，不通过当前序列化器生成：

- FTP、SFTP、SMB、WebDav、S3 的连接传输契约；使用 fixture.invalid 和 fixture-only 占位数据，检查协议、端点、默认分隔符和默认扩展值。
- Network → Local 的旧同步任务；保留连接引用、默认冲突/调度/过滤行为与固定时间。
- 省略 schemaVersion 的旧检查点；读取为 v3，重新编码保持相同字节，上传会话引用默认 null。

连接的实际 SQL 行仍由 `NetworkState` 保存，password 和 extras 分别加密；上述传输契约样本不冒充完整 SQL 数据库迁移测试。旧扩展字段的固定样本另见 `CloudDriveExtrasSerializationTest`，其中保留移除 Microsoft 后其余 ProtoNumber 的兼容检查。

`TaskRuntimePersistenceStoreFileFormatTest` 验证未知版本在加载边界被拒绝且原文件保留，以及其他 taskKey 的检查点不能用于当前任务。既有恢复、队列、取消及残留清理测试继续作为回归，不把仅序列化通过当作传输恢复成功。

## 第二阶段边界

会话引用格式已经定义，但受保护的敏感会话存储、后端上传协议与进程重启恢复属于任务 3.1–3.4；此清单不将它们记为已实现。执行端绑定校验须在使用引用前完成，不能仅凭持久化模型推断账号或 Runtime 所有权。真实服务、移动端及 Apple 工具链结果单独记录，不由固定样本代替。
