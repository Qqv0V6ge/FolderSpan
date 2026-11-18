# 验收记录

记录日期为 2026-11-18。所有账号、邀请码及文件夹具均使用测试数据，记录仅保留脱敏结果。

## 直连邀请

| 设备与入口 | 已观察到的结果 | 待验证项 |
| --- | --- | --- |
| 本机 Fedora，Temurin/Corretto 17，JVM 设备会话 | `:core:jvmTest` 中的 `DirectInviteFileTransferJvmTest` 通过 IPv4、IPv6、同次应答重试和双邀请并行。读取已授权文件并比对 SHA-256，拒绝越权路径，两端连接退出后清空。另通过迟到候选丢弃的控制器用例。 | 独立原生进程与移动端配对。 |
| Mac mini arm64，隔离源码副本 `FolderSpan-direct-verify.jviqJs` | `DirectInviteFileTransferJvmTest` 四例通过。 | 独立桌面端与其他平台的配对。 |
| Windows 10 x86_64，隔离副本 `FolderSpan-direct-verify-517b8e36/direct-jvm` | Gradle 配置遇到本机原生内存不足。使用在 macOS 编译的测试类和同版本的 Windows 原生 JAR，在 Windows 的 Temurin 17 执行 JUnit，四例通过。 | Windows 本机构建及独立桌面端配对。 |
| Fedora，Android 15 独立模拟器 `emulator-5556` | `:app:androidApp:assembleDebug` 构建并安装。Android 发码经本机端口转发给 JS。无可用媒体路径时，JS 在 TLS 和应答完成后明确提示 ICE 失败。配置局域网 STUN 后，一次粘贴完成设备会话认证。JS 本地统计选中 UDP `srflx ↔ srflx`，接收的 49 字节合成文件与源文件 SHA-256 一致。 | Android 作为接收方，Wasm 与 Android 配对。 |
| Mac mini arm64，iOS 27.2 隔离模拟器 | `:core:compileKotlinIosSimulatorArm64` 以及 `xcodebuild -workspace app/iosApp/iosApp.xcworkspace -scheme iosApp` 成功，安装后 `simctl launch` 返回运行进程。随后 SSH 在密钥交换前关闭，模拟器交互未执行。 | iOS 发码、接收、认证与文件校验。 |
| Fedora，Chrome 中的 Wasm A 和 JS B，各自的 FolderSpanHeadless | `12040` 回环设备入口完成一次粘贴、设备会话认证、选中 UDP `host ↔ host`。两端应用日志确认同一合成文件的 49 字节读流结束。重载签发页后，对端 PeerConnection 关闭，旧监听端口释放。 | 浏览器与原生端的正向双角色配对，合成文件哈希及目标切换验收。 |

浏览器文件打开初次失败，原因是文件列表回传对端原始标识。将 WebRTC 文件元数据绑定到当前已认证会话后，私有与公开客户端的 JVM 回归通过，浏览器重新读出了合成文件。公开客户端使用 `-PincludeProMain=false` 独立验证。

实际断开触发的 `RTCErrorEvent` 会被当前 WebRTC 依赖误转成 `ErrorEvent`，导致 Wasm 崩溃。修复后，本机重新构建 Wasm 开发版，并在两仓通过 JS 与 Wasm 编译。最新 Wasm 制品已再次进入跨网管理，错误事件和文件哈希的完整复验仍待完成。

## 官方房间

- 后端开发机的隔离 MySQL 通过个人房间迁移与并发首登、成员审批代次、注销写入屏障验证。两个 WebRTC 实例和隔离 Redis 通过跨实例席位、复合设备身份、漏通知撤权、房间删除及旧信令协议拒绝验证。执行过变更 Go 模块的 `go vet ./...` 和 `go test ./... -race -cover`。
- 后台注销相关 PHPUnit 通过 38 项。私有客户端和 Pro 的 MockEngine 回归覆盖房主导出、当前成员配置、凭据原值、过期会话与网关检查。公开客户端完成公共模型、界面与协议资源同步，文档站完成类型检查、双语构建及 i18n 检查。
- 开发机现有网关与新版变更工作树独立。新版官方网关下的三账号真实登录、同账号多设备、文件权限隔离、注销及暂停入口演练仍待验收。
