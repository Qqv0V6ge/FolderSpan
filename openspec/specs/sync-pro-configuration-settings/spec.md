# sync-pro-configuration-settings Specification

## Purpose
通过既有 Pro 设备设置服务同步设备、角色、网络、任务配置及本设备插件恢复快照，保持敏感凭据的加密形式，并在恢复或保存失败时保护本地配置与上一份有效远端内容。
## Requirements
### Requirement: Pro configuration snapshots use SettingApiService

系统 SHALL 通过既有 `SettingApiService` 同步设备、角色、网络、同步任务配置及当前设备插件恢复快照，复用既有远端设置接口，不新增通用备份或任务执行接口；插件安装意愿继续采用逐插件设置记录。主动上传 SHALL 以原账号有效登录且生命周期允许写入为前提；preparing、cooling_off、withdrawing 或到期时暂停上传并保留原账号的本地修改。受限后的恢复 SHALL 取得当前身份的权威 active 确认并重新校验权限，不能仅因重新登录、网络恢复或刷新令牌而续传；允许的只读拉取仍遵守服务端权限。

#### Scenario: Upload configuration snapshot
- **WHEN** 支持的本地配置变化且原账号已登录、生命周期已确认可写
- **THEN** 系统通过 `SettingApiService` 保存对应远端设置记录

#### Scenario: Pull configuration snapshots
- **WHEN** 已登录用户运行 Pro 设置同步且服务端允许读取
- **THEN** 系统通过 `SettingApiService` 列出远端设置
- **AND** 将识别的配置快照应用到本地，不因此绕过主动上传限制

#### Scenario: 冷静期内的离线积压
- **WHEN** 账号存在离线修改，在连接恢复前已确认进入冷静期
- **THEN** 积压内容与原 UUID 保留，上传保持暂停，界面区分本地已修改和云端未同步

#### Scenario: 撤回确认后续传
- **WHEN** 同一账号完成显式撤回并取得权威 active，待同步内容与权限仍有效
- **THEN** 按原内容和原有幂等身份恢复同步，不创建重复设置或重算注销截止

#### Scenario: 相同邮箱重新注册
- **WHEN** 旧账号失效后用相同邮箱登录不同 UUID
- **THEN** 不将旧账号的待同步配置自动续传给新 UUID，保留已有混合数据与恢复保护

#### Scenario: 恢复当前设备插件快照
- **WHEN** 用户通过现有历史配置入口恢复本设备配置，且远端有已确认的插件快照
- **THEN** 系统将插件快照交给插件恢复适配，不重建账号或设备备份选择流程，也不向其他设备广播安装

#### Scenario: 插件备份失败不覆盖有效快照
- **WHEN** 当前插件快照超过现有设置额度或远端保存失败
- **THEN** 系统保留本机待保存内容及上一份有效远端快照，不报告备份成功，其他配置族仍按原行为同步

### Requirement: Sensitive credentials use local encrypted storage values remotely

The system SHALL serialize locally encrypted sensitive credential fields into remote setting values without decrypting and re-encrypting them for sync.
Remote setting values SHALL NOT contain plaintext passwords, private keys, session tokens, secret access keys, or temporary device tokens.

#### Scenario: Network drive with password is uploaded
- **WHEN** a persisted network drive contains a locally encrypted password
- **THEN** the remote snapshot contains the stored encrypted credential value
- **AND** the plaintext password is absent from the serialized remote setting value

#### Scenario: Network drive snapshot is applied
- **WHEN** a pulled snapshot item contains encrypted credential fields
- **THEN** the system stores those encrypted credential fields locally without decrypting them in the sync layer

### Requirement: Runtime-only data remains local

The system SHALL exclude active socket state, temporary tokens, sync run history, failed sync items, and logs from remote configuration snapshots.

#### Scenario: Sync task snapshot is uploaded
- **WHEN** sync task definitions are uploaded
- **THEN** sync run history and per-item failure records are not included

#### Scenario: Device configuration snapshot is uploaded
- **WHEN** device configuration is uploaded
- **THEN** temporary connection tokens are not included

### Requirement: Snapshot application refreshes local state

The system SHALL refresh affected in-memory state after applying a remote configuration snapshot.

#### Scenario: Network snapshot is applied
- **WHEN** remote persisted network drives are applied locally
- **THEN** the network management state reflects the applied drives

#### Scenario: Role snapshot is applied
- **WHEN** remote roles and permissions are applied locally
- **THEN** role and permission screens reflect the applied data

### Requirement: 同步任务快照包含执行设备
同步任务快照 SHALL 包含每个任务的执行设备及其名称。应用快照后，系统 SHALL 按快照中记录的执行设备决定由哪台设备运行任务；当前设备不是执行设备时，SHALL NOT 运行该任务。

#### Scenario: 在另一台设备上应用快照
- **GIVEN** 电脑 A 的同步任务快照中有两个由电脑 A 执行的任务
- **WHEN** 手机 B 拉取并应用电脑 A 的配置
- **THEN** 手机 B SHALL 显示这两个任务由电脑 A 执行
- **AND** 手机 B SHALL NOT 运行这两个任务

### Requirement: 应用同步任务快照时保留本机运行数据
应用同步任务快照时，快照中仍存在、编号和执行设备都与本机记录相同的任务，系统 SHALL 保留其本机运行记录、最近运行时间、最近结果和进行中的运行。快照中不再存在的任务，以及编号相同但执行设备不同的任务，系统 SHALL 删除其本机运行记录；这些任务正在本机排队或运行时，系统 SHALL 取消该运行。

#### Scenario: 恢复后运行记录仍在
- **GIVEN** 本机任务 T 有 10 条运行记录，最近结果为成功
- **WHEN** 应用的快照中仍包含任务 T，且执行设备不变
- **THEN** 任务 T 的 10 条运行记录和最近结果 SHALL 保持不变

#### Scenario: 运行中的任务不受影响
- **GIVEN** 任务 T 正在本机运行
- **WHEN** 应用的快照中仍包含任务 T，且执行设备不变
- **THEN** 该运行 SHALL 继续，任务 SHALL 仍显示为运行中
- **AND** 运行结束后 SHALL 照常记录结果

#### Scenario: 快照删除了正在运行的任务
- **GIVEN** 任务 T 正在本机运行
- **WHEN** 应用的快照中不再包含任务 T
- **THEN** 系统 SHALL 取消该运行，并删除任务 T 的本机运行记录

#### Scenario: 同一编号换成了另一台设备的任务
- **WHEN** 快照中的任务与本机任务编号相同，但执行设备不同
- **THEN** 系统 SHALL 删除本机该编号任务原有的运行记录，SHALL NOT 将其显示为快照中任务的记录

### Requirement: 应用同步任务快照后恢复定时
应用同步任务快照后，由当前设备执行的已启用定时任务，本机已有下次运行时间且定时设置没有变化的，系统 SHALL 保留；其余的 SHALL 从应用快照的时刻起按任务的间隔计算。由其他设备执行的任务 SHALL 没有下次运行时间。

#### Scenario: 恢复后按计划运行
- **GIVEN** 快照中有一个由当前设备执行、每 60 分钟运行一次的已启用任务，本机没有它的下次运行时间
- **WHEN** 快照在 10:00 应用
- **THEN** 该任务的下次运行时间 SHALL 为 11:00，无需用户编辑或手动运行

#### Scenario: 保留本机已有的计划
- **GIVEN** 本机任务 T 的下次运行时间为 10:30
- **WHEN** 10:00 应用的快照中仍包含任务 T，且执行设备和间隔不变
- **THEN** 任务 T 的下次运行时间 SHALL 仍为 10:30

#### Scenario: 其他设备的任务不排定时
- **WHEN** 应用的快照中有由其他设备执行的定时任务
- **THEN** 这些任务在当前设备上 SHALL 没有下次运行时间

### Requirement: 同步任务快照包含模式、触发和条件设置
同步任务快照 SHALL 包含任务的模式、冲突处理方式、回收目录开关和保留天数、删除阈值、包含规则、定时方式及其时间或间隔、事件触发开关、运行条件和通知设置。应用快照后，这些设置 SHALL 与快照一致。

选中云盘文件安全替换后的当前对象引用 SHALL 随任务配置保存，原始选择 SHALL 继续用于定义身份。当前引用 SHALL 仅在本任务落位核验成功后更新，并先于本机基线接受与恢复记录清除持久化；更换原始选择后旧绑定 SHALL 失效。配置 SHALL NOT 因此包含内容摘要、同步基线或恢复状态。

#### Scenario: 在另一台设备上看到相同的设置
- **GIVEN** 电脑 A 上有一个每天 02:00 运行、保留两份冲突版本的双向任务
- **WHEN** 手机 B 拉取并应用电脑 A 的配置
- **THEN** 手机 B 上该任务的模式、定时和冲突处理方式 SHALL 与电脑 A 相同

#### Scenario: 接管已安全替换的选中文件
- **GIVEN** 电脑 A 的备份组已安全替换选中云盘文件，旧对象 ID 已移入回收目录
- **WHEN** 手机 B 应用配置并按执行设备规则接管任务
- **THEN** 任务 SHALL 定位核验后的当前对象，SHALL NOT 读取回收目录中的旧对象或采用无关同名对象
- **AND** 手机 B SHALL 重新生成本机基线及预览确认，SHALL NOT 继承电脑 A 的本机恢复状态

### Requirement: 同步基线和回收记录保留在本机
同步基线、回收目录记录、覆盖恢复记录、待确认的删除和预览确认状态 SHALL 只保存在本机，SHALL NOT 包含在配置快照中。应用快照时，任务的模式、源端、目标端、路径或执行设备与本机记录不同的，系统 SHALL 清空该任务的本机基线、待确认的删除和预览确认状态。未处理的覆盖恢复记录 SHALL 保留，直到完成恢复或由用户处理。设备实时反馈、动态并发、退避和即时速度 SHALL 作为会话运行态，SHALL NOT 包含在快照中。

#### Scenario: 上传快照不含基线
- **WHEN** 系统上传同步任务快照
- **THEN** 快照中 SHALL NOT 包含任何任务的同步基线、回收记录或待确认的删除

#### Scenario: 快照修改了任务路径
- **GIVEN** 本机镜像任务 T 已有基线
- **WHEN** 应用的快照中任务 T 的目标路径已改变
- **THEN** 系统 SHALL 清空任务 T 的本机基线，下一次运行需要先预览确认

#### Scenario: 快照没有修改任务
- **GIVEN** 本机镜像任务 T 已有基线
- **WHEN** 应用的快照中任务 T 的模式、端点、路径和执行设备都没有变化
- **THEN** 任务 T 的本机基线 SHALL 保持不变

#### Scenario: 不同步设备调速状态
- **GIVEN** 本机任务正因设备繁忙而降低实际并发
- **WHEN** 系统上传或应用配置快照
- **THEN** 快照 SHALL 不包含或恢复该设备反馈、动态并发和退避计时，当前运行 SHALL 继续根据本机会话的有效反馈调整
