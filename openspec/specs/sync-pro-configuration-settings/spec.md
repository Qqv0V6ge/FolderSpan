# sync-pro-configuration-settings Specification

## Purpose
TBD - created by archiving change sync-device-role-network-sync-settings. Update Purpose after archive.
## Requirements
### Requirement: Pro configuration snapshots use SettingApiService

The system SHALL synchronize device, role, network, and sync task configuration through `SettingApiService`.
The system SHALL NOT require new remote API endpoints for these configuration families.

#### Scenario: Upload configuration snapshot
- **WHEN** a supported local configuration family changes while the user is signed in
- **THEN** the system saves the corresponding remote setting entry through `SettingApiService`

#### Scenario: Pull configuration snapshots
- **WHEN** Pro settings synchronization runs for a signed-in user
- **THEN** the system lists remote setting entries through `SettingApiService`
- **AND** applies recognized configuration snapshots locally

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
