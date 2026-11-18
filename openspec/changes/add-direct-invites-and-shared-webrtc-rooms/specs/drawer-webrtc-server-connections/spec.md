# 抽屉中的跨网设备与房间

## MODIFIED Requirements

### Requirement: WebRTC room section in the app drawer

抽屉的跨网入口 SHALL 展示当前账号可加入的个人、自己创建及已获批的官方房间，支持进入、离开、切换和查看房间状态。独立的点对点邀请及已连接设备 SHALL 通过「其他」入口访问，具有与房间分开的连接生命周期。

#### Scenario: Join a saved room entry from the drawer

- **WHEN** 用户从抽屉选择一个有权加入的官方房间
- **THEN** 可直接加入并查看房间名称、来源及连接状态，详情可核对 Room ID 和官方服务地址

#### Scenario: Switch to another saved room entry

- **WHEN** 用户选择另一个有权加入的官方房间
- **THEN** 客户端离开先前的房间、清理属于它的设备会话和列表，并标记新的活动房间
- **AND** 与官方房间无关的直连会话继续按自己的生命周期工作

#### Scenario: Leave the active room entry

- **WHEN** 用户断开活动房间
- **THEN** 该房间的在线列表清空，用户账号的成员资格保留；退出成员关系使用单独的操作

### Requirement: Drawer room validation and member visibility

客户端 SHALL 校验官方入口与房间 ID，并根据服务器确认的成员状态显示当前活动房间的在线设备。房间索引只描述官方房间，单次粘贴直连无需索引或房间成员清单。

#### Scenario: Invalid room ID in saved entries

- **WHEN** 官方房间标识无效，或服务端已删除该房间
- **THEN** 显示不可加入或已失效状态，不从缓存恢复设备列表

#### Scenario: Mismatched multi-entry pairing

- **WHEN** 本地存储中仍有旧外部信令地址和房间值
- **THEN** 抽屉只使用新房间索引和本次直连邀请码建立连接，旧值不参与配对或发起网络请求

#### Scenario: Room peers update

- **WHEN** 已获准的设备加入活动房间，其他设备加入、退出或被清退
- **THEN** 列表更新对应账号和设备的状态；待批账号收不到这份列表，也收不到变更事件

#### Scenario: No other devices in the room

- **WHEN** 已成功加入但房间没有其他在线设备
- **THEN** 显示空状态，并与正在审核、未加入、设备尚未授权等状态区分
