# 验收记录

## 历史官方房间验收

- 后端开发机的隔离 MySQL 通过个人房间迁移与并发首登、成员审批代次、注销写入屏障验证。两个 WebRTC 实例和隔离 Redis 通过跨实例席位、复合设备身份、漏通知撤权、房间删除及旧信令协议拒绝验证。执行过变更 Go 模块的 `go vet ./...` 和 `go test ./... -race -cover`。
- 后台注销相关 PHPUnit 通过 38 项。私有客户端和 Pro 的 MockEngine 回归覆盖房主导出、当前成员配置、凭据原值、过期会话与网关检查。公开客户端完成公共模型、界面与协议资源同步，文档站完成类型检查、双语构建及 i18n 检查。
- 在专用后端开发机的 `/tmp/folderspan-roomlab-Ckzw7Pbu` 启动独立 MySQL、Redis、用户登录、WebRTC RPC、两个 WebRTC API 和 Traefik。网关仅监听 `127.0.0.1:18437`，经 SSH 转发和独立测试证书访问。三账号四设备用真实登录及签名请求通过 ForwardAuth，未登录请求返回 401。可在该目录查看脱敏的 `backend-signed-receipt.json` 和 `pause-expiry-receipt.json`。
- 从旧库数据开始迁移。测试账号的三个自建房间满额后仍取得唯一的个人房间，原自建房间 ID 保留，TURN 原值仅从房主详情和获批连接配置返回。待审、重复申请、未经授权的审批、协议 v1 拒绝、获批账号的两设备加入、全局满员、三个账号使用同一设备号的定向信令与撤权均通过实际 HTTPS/WSS。第三账号用同一房间标识另行申请，经房主批准并有空位后加入。
- 客户端补充 `OfficialWebRtcDeviceSessionJvmTest`，在真实 DTLS/SCTP DataChannel 上用相同设备号、不同账号的两个复合身份执行设备认证。另一账号首次出现时拿不到第一个账号的令牌或文件授权，且不会消费原批准。独立审批后，两端只能读取各自授权的文件，撤销其中一台的权限时另一台仍能读取。私有和公开客户端分别运行该用例、`OfficialWebRtcIdentityTest` 和 `DeviceSessionBootstrapAuthorizationRegistryTest`，各通过 10 项。定向转发和房间成员资格由前述真实网关回归覆盖。
- 本机 Fedora 的 Pro JVM 客户端通过同一个独立 TLS 网关，使用实际登录服务、请求签名插件和官方房间适配器完成登录、列房、读取房主详情、房间码编码与解码、Ktor WebSocket v2 入房。解码结果不含登录令牌或请求签名头。隔离测试命令为 `./gradlew --no-daemon :proMain:jvmTest --tests '*RoomlabGatewayNativeTest'`，测试源码通过临时 Gradle 初始化脚本注入。
- 本机 Fedora 的 JS 与 Wasm 开发制品通过 Chromium 156 和两个独立的 JVM Runtime 管理会话连接隔离网关。JS 房主用真实账号登录、进入历史自建房间并导出房间码。对页面复制的实际房间码解码，未发现登录令牌或签名字段。Wasm 使用另一账号真实登录，一次粘贴查到上次移除的状态，重新申请后进入待审。JS 房主批准请求返回 200，Wasm 刷新为已批准并通过受保护的 Runtime 桥入房。同账号另一个 JVM 客户端使用不同设备号登录，v2 入房响应同时列出已在线的 Wasm 设备。对应定向命令为 `./gradlew --no-daemon :proMain:jvmTest --tests '*RoomlabGatewaySecondDeviceTest'`，测试通过临时 Gradle 初始化脚本注入。
- JS 房主可切换自建房间与个人房间，个人房间只提供编辑。Wasm 成员主动退出后，自建房间从列表移除，重新导入显示已退出。重新申请并被拒绝后，申请状态显示房主拒绝，房主待办恢复空态。核对了两套语言资源与主要操作的可访问名称。联调发现关闭申请弹窗会取消官方列表刷新并留下进度指示，修正后在 Wasm 人为延迟列表请求，确认关窗后列表仍刷新成功。私有和公开客户端 `WebRtcRoomStateTest` 各通过 14 项，公开客户端共享 UI 编译通过。
- 演练在隔离网关暂停导出、申请和审批。存续的 WSS 和连接配置仍可用，个人房间仍受保护。随后使用隔离库的生命周期夹具设置冷静期截止，写入在冷静期被拒绝，截止后在线账号被清退。后台使用实际 WebRTC 域清理代码及 MySQL 事务清理七条记录，重复执行结果一致，其他房间与成员数据保留。迟到审批返回 `401 user.account_deletion.expired`。完整的真实申请、交接与后台清理见下两项。
- 在同一独立网关接入实际用户 API、用户 RPC 和九域协调服务，使用独立 MySQL、Redis、MongoDB 和 PostgreSQL。头像 OSS 的启动检查使用只读桶元数据夹具。已参与房间联调的测试成员用本人密码确认和签名请求提交注销，MySQL 记录了九域同代受理。默认冷静期的截止时间按原值保留，脱敏结果见 `deletion/gateway-apply-receipt.json`。
- 另建一个合成账号，通过隔离用户 RPC 的 Go overlay 仅把该账号的冷静期设为 18 秒。该账号实际登录、获批入房、经本人密码复核提交注销。九域确认受理，冷静期写入返回拒绝，到期从 WSS 清退。九域确认终止后，MySQL 进入 `pending_deletion` 并设置 `handoff_ready_at`，其他房主与其连接仍可用。脱敏结果见隔离环境的 `deletion/short-fixture/gateway-receipt.json`。验收结束后恢复原用户 RPC。
- 本机在 PHP 8.4 容器运行 FolderSpanAdmin 的实际后台执行类，以临时 SQLite 保存管理员和队列，使用本地对象存储夹具，并经 SSH 连接前述隔离数据库和 Redis。后台领取九域交接，执行 16 个 Laravel 队列作业，写入 11 条完成记录，申请进入 `completed`，账号生命周期进入 `deleted`。校验本人账号、本人房间及相关申请、本人在他人房间的成员关系均已移除，其他房主的房间及成员关系保留。脱敏结果为 `admin-receipt.json`。

## Pro 收口验收

- 本机 `/home/webb/FolderSpanProjects/FolderSpan` 使用 JDK 17 启动 Gradle Wrapper。`--no-daemon :core:jvmTest :proMain:jvmTest :app:shared:jvmTest` 的定向用例通过，共 131 项，覆盖官方房间、房间码、权限绑定、Runtime 桥、配置恢复、协议和工具箱。`-PincludeProMain=false :app:shared:jvmTest` 的普通版入口和工具箱用例 5 项通过。Pro 子模块为 `577d2e4`。
- 本机 `/home/webb/FolderSpanProjects/FolderSpanPublic` 提交 `67a03cf` 使用 `--no-daemon -PincludeProMain=false :core:jvmTest :app:shared:jvmTest` 通过 13 项定向测试，覆盖开源版工具箱、官方会话核心和引导协议。
- 后端开发机 `/home/ubuntu/worktrees/folder-span-direct-invites-webrtc` 提交 `4b48d8c6`。官方服务源码与 `96bdf2f6` 一致。WebRTC API 与 RPC 的 `go vet ./...`、`go test ./... -race -cover -p 2` 通过。隔离 Redis 验证跨实例容量、定向转发和漏通知撤权，房间包覆盖率 83.0%。隔离 MySQL 验证旧表迁移、账号审批、冷静期和注销屏障，模型包覆盖率 83.3%。注销规则登记校验通过。
- 文档站提交 `57e9385`。中英文 `npm run check:i18n` 通过，两套客户端的中英文软件协议段落与网页版一致。
- 发布标签 `v1.1.2` 已有本地房间表。此次保留该表中的历史记录，退出在客户端管理和同步的流程。
- 本轮验证范围为本机 JVM、后端隔离服务和双语文档。真机复验及正式环境发布尚未执行。

## 房间人数与申请通知验收

- 后端开发机部署 WebRTC API `dccb5a92` 和 RPC `a7f0a3a1`，沿用测试服务器 443。WebRTC API、RPC 的 Go 竞态测试及账号注销登记校验通过。通过实际签名请求验证非房主无法看到成员统计，同一代申请仅产生一条通知。
- 本机使用 JDK 17 通过 `--no-daemon :app:androidApp:assembleDebug` 和三个定向 JVM 测试类，共 22 项，覆盖房间统计映射、通知 API 和通知跳转。
- 本机 Android 模拟器通过测试服务器 443 完成账号登录、申请、批准和通知跳转。批准一人后，房间列表显示 1 条待审批和 1 位成员。最新 APK 的通知连接连续保持 41 秒后，收到新申请对应的 Android 系统提醒，已打开的房间列表自动更新为 3 条待审批和 1 位成员。深色模式与 1.35 倍字体下可见列表统计和审批操作。
- 本机 Android 模拟器通过测试服务器 443 验证顶栏多选、全选、取消全选和系统返回键退出多选。批量批准两条申请、拒绝两条申请、取消一次移除确认后批量移除两名成员，房间列表更新为 0 条待审批和 0 位成员。Android 调试包构建和 3 项 JVM 定向用例通过，其中批量回归用例验证部分失败后继续处理及逐条携带各自申请代次。
