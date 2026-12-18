## MODIFIED Requirements

### Requirement: Messaging is bidirectional across supported device transports
系统 SHALL 在 TLS Session 和 QUIC 两种已连接设备传输上提供相同的双向文本消息行为。接收方看到的发送设备身份 SHALL 来自已经认证的会话对端，而不是来自消息负载中可由发送方任意填写的身份字段。

#### Scenario: TLS Session peer sends in either direction
- **WHEN** 两台设备通过已认证 TLS Session 保持连接
- **THEN** 会话发起方和会话接收方都可以向对方发送消息

#### Scenario: WebRTC peer sends in either direction
- **WHEN** 两台设备通过已认证的 QUIC 设备连接保持连接
- **THEN** 任一对端都可以向另一端发送消息
- **AND** 用户可观察行为与 TLS Session 消息一致

#### Scenario: Sender identity conflicts with the session
- **WHEN** 消息元数据声明的发送设备身份与已认证会话对端不一致
- **THEN** 接收方拒绝该消息或使用会话对端身份覆盖不可信声明
- **AND** 不把消息归属到其他设备

### Requirement: Message history remains available offline
发送方和接收方 SHALL 在各自本地持久化完整消息正文、对端设备 ID、方向、发送时间、接收时间、送达状态和未读状态。历史 SHALL 按设备身份聚合而不依赖当前会话或传输类型，并在设备离线和应用重启后继续可读，直至用户在本机删除。消息历史 MUST NOT 自动加入账号配置同步或充当其他设备的离线中继队列。

#### Scenario: User views history while peer is offline
- **WHEN** 对端设备断开后用户打开该设备的消息界面
- **THEN** 系统从本地存储显示此前完整收发的消息
- **AND** 发送控件保持禁用

#### Scenario: Application restarts
- **WHEN** 应用进程退出并重新启动
- **THEN** 系统恢复本地持久化的消息历史、送达状态和未读状态

#### Scenario: Connection transport changes
- **WHEN** 同一设备先通过 TLS Session、后通过 QUIC 或相反方式连接
- **THEN** 系统在同一设备消息历史中显示两种传输期间的消息
- **AND** 不因传输类型变化创建重复的设备对话

#### Scenario: User deletes local conversation history
- **WHEN** 用户确认删除某设备的本地消息历史
- **THEN** 系统从本机删除该设备的消息正文、状态和未读计数
- **AND** 不向对端发送远程删除命令

#### Scenario: Account configuration sync runs
- **WHEN** 系统同步账号配置或设备可信列表
- **THEN** 消息正文和消息历史不会被上传为账号配置
