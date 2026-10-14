## MODIFIED Requirements

### Requirement: 键值存储

授予 `storage` 后，插件 SHALL 能使用 `storage.get(key)`、`set(key, value)`、`remove(key)`、`keys()` 与 `clear()` 读写私有键值数据。

- 值 MUST 是可 JSON 序列化的数据。
- 单个值序列化后不超过 1 MiB，每个插件当前账号或匿名空间可见 KV 总量不超过 5 MiB，超出时 `set` 以 `resource_exhausted` 失败。
- 数据 SHALL 按插件和账号隔离，并在应用重启、插件升级与实例重启后保留；未登录使用独立匿名空间，首次登录迁移尚未归属账号的数据，后续账号切换不得共享其他账号内容。
- 所有正式安装插件 KV SHALL 默认自动双向同步同账号数据，不要求新增 SDK 方法、清单字段或 `network` 权限。开发项目和插件私有文件 SHALL 不参与 KV 同步。
- 完整同步记录超过服务器 64 KiB 上限的值 SHALL 仍可本地保存，不上传、不被云端旧值覆盖；本地容量与云端同步容量 SHALL 分别判断。
- `set`、`remove` 和 `clear` 的 Promise 完成 SHALL 表示本地修改已被接受，不代表磁盘提交或服务器上传已完成。网络或服务器额度失败 SHALL 不回滚已接受的本地修改、不使本地存储调用因网络失败而拒绝。
- `keys()` SHALL 只返回当前空间可见键，不包含内部账号、同步状态或删除标记。远端有效更新 SHALL 对运行中实例的后续存储调用可见，本机待处理修改 SHALL 不被覆盖。

#### Scenario: 数据跨重启保留
- **WHEN** 插件执行 `storage.set("count", 3)`，之后应用重启
- **THEN** 插件在同一账号或匿名空间再次调用 `storage.get("count")` 得到 `3`

#### Scenario: 超出配额
- **WHEN** 插件写入使当前空间可见 KV 总量超过 5 MiB 的数据
- **THEN** `set` 以 `resource_exhausted` 失败，已有数据不变

#### Scenario: 离线调用保持可用
- **WHEN** 网络不可用，插件写入一个满足本地容量的 JSON 值
- **THEN** 本地 Promise 完成且后续读取取得该值，服务器上传等待网络恢复

#### Scenario: 大值仅在本地保存
- **WHEN** 插件写入符合 1 MiB 单值及 5 MiB 空间容量、但完整同步记录超过 64 KiB 的值
- **THEN** 本地写入成功并可读，服务器旧值不会覆盖该值，也不会将本地成功声称为服务器同步成功

#### Scenario: 当前账号的可见键
- **WHEN** 用户从账号 A 切换到 B，B 也保存了该插件数据
- **THEN** `get`、`keys`、`remove` 和 `clear` 只作用于 B 的空间，不暴露 A 的数据或任何内部同步记录

#### Scenario: 远端更新对当前实例可见
- **WHEN** 宿主同步应用一个本机没有待处理修改的远端键，插件实例仍在运行
- **THEN** 实例下次存储调用读到更新，之后提交其他本地键不会把该更新覆盖为旧缓存
