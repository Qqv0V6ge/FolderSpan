# sync-pro-configuration-settings Specification

## Purpose
通过既有 Pro 设备设置服务同步设备、角色、网络、任务配置及本设备插件恢复快照，保持敏感凭据的加密形式，并在恢复或保存失败时保护本地配置与上一份有效远端内容。
## Requirements
### Requirement: Pro configuration snapshots use SettingApiService

系统 SHALL 通过 `SettingApiService` 同步设备、角色、网络、同步任务配置，以及当前设备的插件恢复快照。上述配置族 SHALL 复用既有远端设置接口，不要求新增通用备份接口；插件安装意愿采用逐插件设置记录，不新增任务执行接口。

#### Scenario: Upload configuration snapshot
- **WHEN** 已登录用户修改受支持的本机配置族
- **THEN** 系统通过 `SettingApiService` 保存对应远端设置项

#### Scenario: Pull configuration snapshots
- **WHEN** 已登录用户执行 Pro 设置同步
- **THEN** 系统通过 `SettingApiService` 读取远端设置项
- **AND** 在本机应用已识别的配置快照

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
