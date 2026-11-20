## REMOVED Requirements

### Requirement: Multi-entry WebRTC room configuration

**Reason:** 跨网管理统一使用 Pro 官方房间目录。
**Migration:** 在 Pro 版登录并选择个人房间，或创建、导入官方房间。旧本地房间停止读取和同步。

### Requirement: WebRTC test entry in Settings

**Reason:** 官方房间管理和连接测试统一进入 Pro 跨网管理。
**Migration:** 在官方房间编辑页测试连接。

### Requirement: Multi-peer controls on the WebRTC test page

**Reason:** 各设备的连接操作已移入 Pro 官方房间的设备列表。
**Migration:** 加入房间后打开房间设备列表。

## ADDED Requirements

### Requirement: 跨网管理仅提供 Pro 官方房间

客户端 SHALL 在 Pro 版提供官方房间列表、详情、设备列表及成员操作。账号和房间资格以官方服务为准。客户端 SHALL 停止创建、修改、上传和恢复旧本地房间。

#### Scenario: 普通版导航

- **WHEN** 用户使用普通版或公开版的工具箱、抽屉和页面设置
- **THEN** 三处均无跨网房间入口

#### Scenario: Pro 版导航与恢复

- **WHEN** Pro 用户打开跨网管理
- **THEN** 未登录时可进入登录流程，已登录时可操作有权访问的官方房间
- **AND** 界面和提示使用「房间」「个人房间」「房间分享码」等称呼
- **AND** 旧配置快照里的房间条目不进入目录，也不阻塞其他配置恢复

#### Scenario: 在官方房间中操作多个设备

- **WHEN** 用户加入有多个设备在线的房间
- **THEN** 设备列表按设备显示会话状态，用户可分别连接或断开单台设备
