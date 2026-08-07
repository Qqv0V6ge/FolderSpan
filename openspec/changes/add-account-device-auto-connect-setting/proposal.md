## Why

服务端已经提供账号设备 WebSocket 一次性票据和在线连接接口，但客户端目前既没有显式启用入口，也没有受控的连接生命周期。需要增加一个默认关闭的本机设置，让用户明确选择后才接入账号设备在线通道，并以同账号在线证明驱动自动连接和自动同意。

## What Changes

- 在文件共享设置中增加“同账号设备自动连接与授权”总开关；默认关闭、本机持久化，不纳入 Pro 配置同步。
- 仅当开关开启且存在有效登录会话时，调用 `userCreateAccountDeviceWebSocketTicket` 获取一次性票据，并通过 `userAccountDeviceWebSocket` 建立 `folderspan.account-devices.v1` 连接。
- 建立账号设备在线状态注册表，处理快照、上线、更新、下线、撤销和版本断档，并在连接关闭、退出登录或关闭设置时立即清空临时信任状态。
- 对在线且身份绑定匹配的同账号设备发起自动连接，并自动同意其入站连接请求；永久拒绝、设备撤销、身份不匹配和开关关闭始终阻止自动同意。
- 为票据申请、WebSocket 生命周期、重连退避、状态门控以及自动连接/授权规则增加测试和可观测错误状态。

## Capabilities

### New Capabilities

- `account-device-connectivity`: 定义账号设备 WebSocket 的可选启用、会话生命周期、在线状态维护，以及同账号设备自动连接和自动授权规则。

### Modified Capabilities

- `manage-easy-file-share-settings`: 增加默认关闭且仅保存在本机的“同账号设备自动连接与授权”设置及其生效条件说明。

## Impact

- 影响 `app/shared` 的文件共享设置 UI、设置状态和应用生命周期接入。
- 影响 `core` 的设置键、临时账号设备在线注册表、设备连接决策和入站授权决策。
- 影响 `proMain` 的 `UserApiService`、票据模型、账号设备 WebSocket 客户端及会话协调器。
- 复用服务端 Swagger `/home/webb/GolandProjects/file-manager/docs/swagger/user/swagger.yaml` 中现有的 `/api/v1/user/devices/ws-tickets` 与 `/api/v1/user/devices/ws` 契约，不要求新增或修改服务端接口。
- 不改变现有手动连接、手动同意、永久自动连接和局域网发现行为；功能未开启时不产生新增网络请求。
