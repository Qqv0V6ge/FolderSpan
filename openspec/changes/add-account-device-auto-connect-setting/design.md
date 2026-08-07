## Context

参见 [proposal.md](./proposal.md) 的动机。服务端 Swagger 已提供 `userCreateAccountDeviceWebSocketTicket` 和 `userAccountDeviceWebSocket`，票据与当前账号、已注册设备及签名请求绑定，有效期 30 秒且只能成功消费一次；WebSocket 必须使用 `folderspan.account-devices.v1` 子协议。

客户端已有三块可复用能力：`SettingsUtils`/`SettingsState` 的跨平台设置持久化、`UserApiService` 与 `RequestSigningPlugin` 的账号设备签名请求，以及 `DeviceState`、`RawHttpDeviceRoutes` 和 WebRTC 控制器中的连接/授权决策。现有官方 WebRTC 网关也提供了由 `proMain` 向 `core` 安装能力提供者的模块边界先例。

账号登录与服务端 API 位于 `proMain`，设备连接和入站 HTTP/WebRTC 授权位于 `core`，设置页面位于 `app/shared`。因此连接生命周期和临时在线状态需要跨模块协作，同时不能让 `core` 反向依赖 `proMain`。

行为契约见 `specs/account-device-connectivity/spec.md` 和 `specs/manage-easy-file-share-settings/spec.md`。

## Goals / Non-Goals

**Goals:**

- 用一个本机总开关控制从票据申请到 WebSocket、自动连接和自动授权的完整生命周期。
- 将账号在线证明建模为短期、会话级、可立即撤销的信任输入，而不是永久设备策略。
- 让 HTTP 与 WebRTC 入站请求共享同一套账号设备身份判定和优先级规则。
- 在 Android、Desktop、iOS、JS 和 Wasm 共用业务状态机，并把平台差异限制在既有 Ktor 引擎能力内。
- 保持现有手动连接、LAN 发现和设备持久化策略兼容。

**Non-Goals:**

- 不修改服务端端点、签名算法、票据生命周期或 `folderspan.account-devices.v1` 消息协议。
- 不把此开关同步到账号，也不自动替用户在其他设备开启。
- 不因同账号而绕过永久拒绝、TLS/设备身份校验或现有角色权限计算。
- 不把临时账号在线状态写入设备表，也不把账号设备自动连接转换为永久 `AUTO_CONNECT`。
- 不在本变更中提供账号设备管理、踢下线或远程修改设备设置的 UI。

## Decisions

### 1. 使用默认关闭且仅本机持久化的单一总开关

新增一个布尔设置键，由 `SettingsUtils` 读取并由 `SettingsState` 暴露为状态流。缺省值为 `false`，不加入 Pro 设置同步白名单。设置页允许用户在未登录时预先修改；此时显示“登录后生效”，但资格门控仍保证零 API 调用。

选择单一总开关，是因为自动连接与自动授权依赖同一份在线证明，分别开关会产生“能连出但不能接入”等难以解释的组合。选择本机设置而非账号同步，是为了让每台设备独立表达是否愿意持续上线并接受自动授权。

备选方案是复用全局“自动授权”或设备级 `AUTO_CONNECT`。前者缺少账号在线和身份边界，后者会永久改变设备策略，均不满足短期可撤销的信任模型。

### 2. 用资格流驱动单实例连接状态机

在 `proMain` 增加账号设备连接协调器，组合观察“设置已开启”和“有效登录会话”。协调器内部只保留一个受控任务，并使用如下状态：

```text
Stopped -> WaitingForSession -> RequestingTicket -> Connecting -> Active
                                      ^                |            |
                                      +---- Backoff <---+------------+
```

关闭设置、退出登录或会话替换通过 `collectLatest`/结构化并发取消当前票据请求、连接和退避任务，并同步清空在线注册表。瞬时失败进入带抖动的指数退避，延迟设置上限；401/403、设备撤销和 426 协议错误进入阻断状态，直到会话、设备注册、设置或应用版本相关输入变化。

选择由资格流驱动而不是由设置页面直接调用，是为了覆盖应用冷启动、后台恢复、登录/退出和设置变化，并避免 Composable 重组创建重复连接。应用根生命周期只负责启动和释放协调器，不持有具体协议状态。

### 3. REST 票据请求复用签名客户端，WebSocket 使用一次性票据

`UserApiService` 增加 `POST /api/v1/user/devices/ws-tickets` 方法和最小响应模型，继续复用现有 `Authorization`、`X-Device-Key`、`X-App-Key`、`X-Timestamp`、`X-Nonce`、`X-Signature` 注入逻辑。WebSocket 客户端从同一 API 基址推导 `ws`/`wss` 地址，连接 `/api/v1/user/devices/ws?ticket=...`，并声明 `folderspan.account-devices.v1`。

每次升级都现场申请新票据。票据只存在于当前协程局部内存中，不进入设置、数据库、状态快照或日志；连接尝试结束即丢弃。WebSocket 不携带长期访问令牌或签名头，因此也兼容浏览器对升级请求自定义 Header 的限制。

备选方案是把 access token 放进 WebSocket 查询参数或直接复用 REST Authorization Header。前者增加日志泄露面，后者在浏览器平台不可移植，且都背离已经实现的服务端契约。

### 4. 在 core 定义会话级在线注册表，在 proMain 提供数据

`core` 增加 `AccountDevicePresenceRegistry` 抽象及不可变快照模型，记录：当前会话代次、是否权威、最后 revision，以及以注册设备 ID 为键的在线项。在线项仅保留自动决策必需字段，例如设备 ID、连接 ID、可用传输端点、能力和预期 TLS 指纹；不保存账号 token 或票据。

`proMain` WebSocket 客户端负责解析 `device.hello`/`session.ready`、`presence.snapshot`、`device.online`、`device.updated`、`device.offline`、`device.revoked` 和 `error` 消息，并原子更新注册表。快照整体替换；增量消息只接受连续的新 revision；旧 revision 丢弃，revision 断档立即将注册表标记为非权威并通过重新连接取得新快照。在新快照到达前，不允许账号信任产生新的自动决定。

采用注册表抽象而不是让 `core` 直接调用 `proMain`，可保持模块依赖单向，并让授权策略和测试使用可替换的内存实现。它沿用现有 `WebRtcOfficialGatewayProvider` 的能力注入方式，但注册表实例由依赖注入容器统一提供，避免全局可变对象在测试间泄漏。

### 5. 将自动连接作为在线事件的幂等副作用

连接协调器比较前后两个权威快照，只为新出现或传输信息实质变化的远端设备生成候选，并通过一个窄的自动连接命令接口交给 `DeviceState`。`DeviceState` 在执行前再次校验：不是本机、未被永久拒绝、未撤销、身份绑定匹配、当前未连接/未连接中。失败按设备 ID 单独退避；离线、撤销或连接成功清除该设备的待执行任务。

连接仍走现有 HTTP/WebRTC 建链实现，从而复用证书验证、连接状态和错误处理。账号在线只负责提供候选和临时资格，不写入设备记录中的永久连接策略。

备选方案是在收到每个 WebSocket 消息时直接调用具体连接函数。该方案容易重复连接，也把协议解析与 UI/设备状态强耦合，因此不采用。

### 6. HTTP 与 WebRTC 共享账号自动授权策略

在 `core` 建立纯函数式账号授权策略，输入包括总开关、注册表权威性、请求设备 ID、当前传输可验证身份以及本地永久策略，输出 `AUTO_APPROVE`、`DEFER_TO_EXISTING_FLOW` 或 `REJECT`。决策优先级固定为：

1. 永久拒绝、撤销或身份冲突：拒绝；
2. 开关开启、会话有效、注册表权威、设备在线且身份完全匹配：临时自动同意；
3. 其他情况：回到现有手动/自动授权流程。

HTTP 请求至少绑定注册设备 ID 与当前 TLS 证书指纹；WebRTC 请求绑定官方信令提供的注册设备身份及可验证的对等身份。两条链路都使用现有自动授权角色解析，不扩大目录或上传权限。自动同意只影响本次连接，不写永久允许记录；设备离线/撤销、设置关闭或会话结束会撤回尚未完成的决定，并终止由该临时信任建立且仍受其控制的连接。

选择集中策略，是为了避免 `RawHttpDeviceRoutes` 和 `DeviceState.resolveWebRtcConnectDecision` 随时间产生不同的安全边界。

### 7. 错误可观察，但不开启敏感日志或高频通知

协调器暴露精简状态：未启用、等待登录、连接中、在线、退避中、需要重新登录、设备已撤销、协议不兼容。设置页可显示非敏感状态或说明，但瞬时断线只更新状态，不反复弹出通知。

所有日志通过结构化错误类别记录，统一过滤 access token、签名、nonce 和 ticket。服务端 `429`/`503` 可读取合法的重试提示并仍受客户端最大退避限制。

## Risks / Trade-offs

- [服务端在线消息与客户端文档版本不一致] → 在握手阶段校验子协议和消息版本；未知可选字段忽略，未知必需消息或 revision 断档使注册表失去权威并停止自动信任。
- [设置开启导致所有同账号设备同时尝试连接] → 排除本机、按确定性设备 ID 排序并执行幂等连接检查；每设备使用独立的有界退避，避免重连风暴。
- [WebSocket 在线状态短暂滞后] → 自动同意必须同时校验当前传输身份；offline/revoked 立即撤销本地证明，连接断开时整体清空注册表。
- [账号凭据有效但本机设备注册失效] → 将 403/设备撤销视为阻断错误，不使用旧快照，不用无签名请求降级重试。
- [多平台 Ktor 引擎的 WebSocket 行为不同] → 协议层保持 commonMain，可注入传输接口；用 JVM 集成测试验证握手，并为各目标保留编译测试与最小连接冒烟测试。
- [本机开关不随账号同步可能令用户困惑] → 设置说明明确“每台设备单独开启”，并显示等待登录/已连接状态。

## Migration Plan

1. 先合入设置键、UI 和状态，但缺省值保持关闭，旧用户不会发起任何新请求。
2. 接入票据 API、WebSocket 客户端和注册表，在关闭状态及未登录状态下验证零调用。
3. 接入自动连接和共享授权策略，并通过伪造身份、撤销、永久拒绝及断线场景测试后发布。
4. 发布时无需服务端迁移；服务端端点已经存在，客户端仅在用户主动开启后使用。
5. 如需回滚，停止并移除协调器/UI 即可；已保存的未知布尔键可保留且不会被旧版本读取，也不会影响既有设备配置。
