## 1. 设置与界面

- [x] 1.1 在 `SettingsUtils` 中新增默认值为 `false` 的账号设备自动连接设置键和读写方法，并明确排除在 Pro 设置同步白名单之外
- [x] 1.2 在 `SettingsState` 中暴露设置状态流和即时持久化方法，覆盖首次读取、运行时更新及重新加载
- [x] 1.3 在文件共享设置页面增加“同账号设备自动连接与授权”开关、每设备独立开启说明、等待登录及连接状态文案，并补齐所有受支持语言资源
- [x] 1.4 增加设置默认关闭、重启恢复、未登录可预设及 Pro 同步不覆盖该值的单元测试

## 2. 票据 API 与协议模型

- [x] 2.1 为 `UserApiService` 增加 `userCreateAccountDeviceWebSocketTicket` 请求及票据响应模型，复用现有账号令牌和设备签名插件
- [x] 2.2 定义 `folderspan.account-devices.v1` 的客户端发送和服务端事件模型，覆盖 hello、ready、presence snapshot、online、updated、offline、revoked 与 error
- [x] 2.3 增加协议序列化测试，验证必需字段、未知可选字段兼容、错误消息以及不会把 token、签名或 ticket 写入模型日志

## 3. 在线注册表与授权策略

- [x] 3.1 在 `core` 增加会话级账号设备在线模型、不可变快照和可注入的 `AccountDevicePresenceRegistry`
- [x] 3.2 实现快照替换、连续 revision 增量、旧事件丢弃、revision 断档失权威以及会话结束清空逻辑
- [x] 3.3 实现 HTTP 与 WebRTC 共用的账号设备授权策略，固定永久拒绝/撤销、身份匹配、回退现有流程的决策优先级
- [x] 3.4 为注册表和授权策略增加单元测试，覆盖本机排除、离线/撤销、身份不匹配、永久拒绝和非权威状态

## 4. WebSocket 客户端与资格生命周期

- [x] 4.1 在 `proMain` 实现账号设备 WebSocket 客户端：每次连接先申请新票据，再以 `folderspan.account-devices.v1` 子协议连接正式端点
- [x] 4.2 实现单实例连接协调器，组合观察本机开关与有效登录会话，并支持 Stopped、WaitingForSession、RequestingTicket、Connecting、Active、Backoff 和阻断错误状态
- [x] 4.3 实现取消与重连规则：关闭设置、退出/切换账号时立即取消并清空；瞬时错误使用带抖动的有界指数退避；认证、撤销和协议错误停止同凭据重试
- [x] 4.4 将协调器及注册表接入依赖注入和应用根生命周期，确保重组、前后台切换和重复初始化不会创建第二条连接
- [x] 4.5 增加生命周期单元测试，明确验证默认关闭、未登录和关闭后的零 API 调用，以及登录、启用、断线重连和退出登录路径

## 5. 自动连接与自动授权接入

- [x] 5.1 从权威在线快照生成幂等的自动连接候选，按设备去重并为失败设备维护独立的有界退避
- [x] 5.2 将候选接入 `DeviceState` 的既有 HTTP/WebRTC 连接流程，在执行前复核本机、永久拒绝、连接中状态、注册设备 ID 和 TLS/对等身份
- [x] 5.3 在 `RawHttpDeviceRoutes` 的入站连接决策中接入共享账号授权策略，复用既有角色解析且不写入永久允许或 `AUTO_CONNECT`
- [x] 5.4 在 WebRTC 入站连接决策中接入同一授权策略，并要求官方信令身份与在线注册表匹配
- [x] 5.5 在 offline、revoked、连接断开、设置关闭和会话结束时取消待处理的自动动作，并终止仍依赖临时账号信任的会话

## 6. 验证与文档

- [x] 6.1 增加模拟服务端集成测试，验证签名票据请求、30 秒/单次票据语义、新连接不复用票据和 WebSocket 子协议
- [x] 6.2 增加 HTTP 与 WebRTC 自动授权集成测试，覆盖合法同账号设备、伪造设备 ID、错误 TLS 指纹、永久拒绝、撤销及注册表断档
- [x] 6.3 验证功能关闭时现有手动连接、手动同意、LAN 发现和永久设备策略行为不变
- [x] 6.4 运行 `:core:jvmTest`、`:app:shared:jvmTest`、相关 `proMain` 测试及 Android/Desktop/JS/Wasm 编译检查，并修复跨平台 WebSocket 差异
- [x] 6.5 按最终实现更新账号设备 WebSocket 文档和 Markdown 索引，记录开关默认值、每设备独立启用、错误状态和安全身份绑定
