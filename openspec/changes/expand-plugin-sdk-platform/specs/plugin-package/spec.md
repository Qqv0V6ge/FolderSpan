# Spec Delta

## ADDED Requirements

### Requirement: 签名贡献与入口完整性

清单 contributes SHALL 在保留 toolboxPages、fileActions 的基础上容纳 commands、targets、providers、subscriptions、services 与 dependencies。入口、后台资格、输入输出、触发来源、接收方、资源范围和版本要求必须受签名覆盖。拒绝重复或未知类型、非法条件、缺失引用、未覆盖入口和不匹配模块。

#### Scenario: 篡改后台声明
- **WHEN** 正式包签名后有人把菜单命令改成允许后台
- **THEN** 安装与重新打开均拒绝，未运行作者代码。

#### Scenario: 无页面扩展
- **WHEN** 已签名包只有有效提供器和命令入口
- **THEN** 不因缺少工具箱页面而拒绝，按实际能力校验并注册。

### Requirement: 注册与升级的一致性

安装、启用和升级 SHALL 以完整有效包一次切换全部贡献，新增权限、接收方、后台或范围扩大须重新确认。取消或失败保留旧版，不能覆盖期间的撤权或卸载。停用和卸载立即撤下所有贡献、监听和服务。

#### Scenario: 升级被拒绝
- **WHEN** 候选版本新增跨插件服务，用户拒绝
- **THEN** 旧版入口与偏好可用，新增服务不可发现，旧后台授权不可转给新包。
