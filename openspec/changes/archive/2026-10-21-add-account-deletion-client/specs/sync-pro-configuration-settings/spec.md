# Spec Delta

## MODIFIED Requirements

### Requirement: Pro configuration snapshots use SettingApiService

系统 SHALL 通过既有 `SettingApiService` 同步设备、角色、网络及同步任务配置，不为这些配置新增远端 API。主动上传 SHALL 以原账号有效登录且生命周期允许写入为前提；preparing、cooling_off、withdrawing 或到期时暂停上传并保留原账号的本地修改。受限后的恢复 SHALL 取得当前身份的权威 active 确认并重新校验权限，不能仅因重新登录、网络恢复或刷新令牌而续传；允许的只读拉取仍遵守服务端权限。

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
