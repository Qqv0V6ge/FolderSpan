## ADDED Requirements

### Requirement: Pro 官方房间在抽屉中的入口

Pro 客户端 SHALL 在用户开启跨网设备侧边栏后显示官方房间区。该区提供管理入口，并在登录后显示当前房间、可加入房间与各自的连接状态。

#### Scenario: Show official rooms

- **WHEN** 已登录用户展开跨网设备区
- **THEN** 显示当前账号的官方房间及设备连接操作

#### Scenario: No Pro room section

- **WHEN** 用户使用普通版或公开版
- **THEN** 抽屉不显示跨网房间区

### Requirement: 官方房间校验与成员可见性

加入官方房间前 MUST 取得当前账号有权使用的连接配置。在线设备列表只显示服务端允许当前设备发现的成员设备。

#### Scenario: Membership changes

- **WHEN** 当前账号的成员资格被撤销
- **THEN** 房间连接结束，设备列表和文件会话随连接关闭

## REMOVED Requirements

### Requirement: WebRTC room section in the app drawer

**Reason:** 房间发现和连接统一到 Pro 官方服务。
**Migration:** 使用官方房间和当前账号。

### Requirement: Drawer room validation and member visibility

**Reason:** 房间发现和连接统一到 Pro 官方服务。
**Migration:** 使用官方房间和当前账号。
