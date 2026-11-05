# 同步缺陷修复验收

## 结果

模型、失败项持久化、修改时间、Ignore、计划执行、有限并发、重试与停滞、执行设备、接管、MCP 和 Pro 快照均已实现。复验额外覆盖单文件源已删除的重试跳过，以及多目标运行跨文件共享修改时间读回结果。

## 自动化验证

- 核心定向回归：111 项，0 失败，3 项外部服务测试跳过，包含 12000 失败条目、10000 保存上限、2000 未保存计数及全量重试回退。
- 共享界面完整 JVM 测试：479 项，0 失败。
- Pro 完整 JVM 测试：346 项，0 失败。
- 使用 `--no-daemon`、in-process 编译策略、最大两个 Gradle worker；构建前后源码哈希一致，构建进程树全部退出。命令与退出证据见 `evidence/jvm-verification.json`。

全量核心检查曾运行 1984 项；HTTP 外部服务未配置、未修改的 `StorageDestinationDialog` 两个依赖注入位置触发既有结构检查。该轮另有一项一秒截止时间的检查点测试受并行编译负载影响；它在复验中通过。设备连接测试的异常对象比较已修正为异常类型和消息比较。上述既有问题未扩展为本次生产改动。

## 真实 SFTP 与桌面界面

将任务清单的桌面操作场景固化为 `SyncSftpAcceptanceTest`，使用真实嵌入式 SFTP 服务、临时目录、真实共享状态与 Compose 桌面界面，点击两个任务的运行按钮各两次，并进入详情核对分类、字节数和速度。

首次运行两个方向分别复制 1 MiB 和 2 MiB 的一个文件；再次运行各复制 0、无变化 2、失败 0，两端文件内容与修改时间一致。验收由自动化 UI 操作执行，未声称人工点击或外部 SFTP 服务器验收。

- [范围与限制](tasks.md)
- [范围与限制](tasks.md)
- [范围与限制](tasks.md)
- [范围与限制](tasks.md)

## 平台编译

Android、JS、Wasm 的共享界面与依赖模块均在最终边界修复后编译通过；源码哈希未变，所有构建进程已退出。命令和退出证据见 `evidence/platform-verification.json`。

iOS 在独立 macOS 临时目录验证普通版 core/shared 的 iosArm64 与 iosSimulatorArm64 四个目标通过，40 个生产文件哈希一致，所有构建子进程退出。见 `evidence/ios-verification-before-final-boundary-fixes.json`。该证据早于最后两处共用执行边界修复；恢复任务后 SSH 再次在握手阶段关闭，当前树的最终 iOS 复验尚未完成，不将它标为当前树已通过。原生 FTP/SFTP/NSDate 实现没有在这两处修复中改变。

未验证 iOS 实机运行及 iOS FTP/SFTP/SMB 的真实修改时间读回；不把 JVM 的协议测试作为 iOS 实机结论。
