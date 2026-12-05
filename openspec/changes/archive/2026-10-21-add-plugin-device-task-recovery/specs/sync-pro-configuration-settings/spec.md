# Spec Delta

## MODIFIED Requirements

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
