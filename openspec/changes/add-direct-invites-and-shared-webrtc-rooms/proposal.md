# Pro 官方跨网房间

## Why

跨网设备统一使用已登录账号的官方房间。房间提供设备发现与信令，目标设备继续决定连接和文件访问权限。

## What Changes

- **BREAKING** 跨网管理迁入 `proMain`，普通版和开源版移除工具箱、侧边栏和页面设置入口。
- 官方服务为每个有效账号提供一个本人设备使用的个人房间。用户可创建官方房间、导出房间码、提交入房申请和管理成员。
- 官方房间以服务端配置为准。旧本地房间退出使用，相应配置快照停止上传和恢复。
- 移除匿名设备邀请、临时 ID、信令地址设置及自托管握手服务。设备证书、会话认证、目录权限及官方 TURN 配置继续参与连接。

## Capabilities

- `official-webrtc-rooms` 规定个人房间、房间码、账号级审批、跨实例信令与撤权。
- `view-webrtc-settings` 和 `drawer-webrtc-server-connections` 限定 Pro 界面和房间操作。
- `connect-browser-device-webrtc` 和 `webrtc-ice-connectivity` 约束浏览器会话与传输路径。

## Impact

`FolderSpan/proMain` 负责官方目录、房间界面和账号适配。客户端和开源仓库共用设备传输层。后端保留 MySQL 成员资格和 Redis 在线协调，按仓库分别交付和验收。
