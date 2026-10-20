## MODIFIED Requirements

### Requirement: 插件包格式与清单

正式插件包 SHALL 使用唯一 v1 格式，扩展名为 `.fsplugin`；`none` 为完整 ZIP，默认 `embedded-key` 和 `external-key` 为 `FSPKG001` AES-256-GCM 认证封套。清单 MUST 记录实际 `encryption.mode` 并与封套核对。加密模式 MUST 在整包认证完成后才解析 ZIP；外部密钥包 MUST 先选择 `.fsplugin-key` 文件。根目录 MUST 包含 `manifest.json` 和 `signature.json`，全部正式模式 MUST 验证 ECDSA P-256/SHA-256 发布者签名。同一包 SHALL 支持跨设备安装。自带密钥可被持包者提取，不提供针对持包者的代码保密。安装仍需确认来源与权限。

清单字段：
- 必填：`manifestVersion`（当前为 1）、`id`、`name`、`version`、`apiVersion`、`runtimeModules`、`main`、`encryption`。
- 可选：`description`、`icon`、`permissions`、`files`、`network`、`contributes`、`i18n`。

字段规则：
- `id` MUST 为小写反向域名格式，匹配 `^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_-]*)+$`，长度不超过 128。
- `version` MUST 为 semver 2.0。
- `main` MUST 指向包内的 `.js` 或 `.mjs` 模块。
- `runtimeModules` MUST 记录构建实际使用的宿主管理模块及精确 ABI；模块名和 ABI MUST 来自宿主有限集合，且该字段 MUST 被正式签名覆盖。
- `name` 与 `description` MUST 为字符串，不接受本地化对象；`name` MUST 非空白，`description` 可以省略或留空。它们 SHALL 保留为宿主本地化展示的最终兜底原文。
- `i18n` MUST 为仅含可选 `defaultLocale` 的对象；默认值为 `en`，标签 MUST 符合插件语言目录规则。存在 `i18n` 或语言文件时默认字典 MUST 存在；全部语言文件 MUST 通过 `plugin-i18n` 字典与预算校验，并受正式包签名覆盖。
- `icon` MUST 是宿主内置图标集中的名称；名称未知时显示默认图标。

出现以下任一情况，系统 SHALL 拒绝该插件包并向用户显示具体原因：清单缺失、不是合法 JSON、缺少必填字段、字段格式非法、`apiVersion` 高于宿主支持的版本，或 `runtimeModules` 含未知模块、非法 ABI 或当前宿主缺失的精确 ABI，或 i18n 配置/语言资源非法。语言资源校验 MUST 在安装确认、写入和作者代码执行前完成；从存储重新打开时 MUST 保持同等有效性检查。

#### Scenario: 合法插件包通过校验
- **WHEN** 用户选择一个模式核对和整包校验成功且包含合法 `manifest.json` 和入口模块的 `.fsplugin` 文件
- **THEN** 系统从已认证的内存内容解析出插件 id、名称、版本、权限与贡献点，并进入安装确认

#### Scenario: 未认证的正式包
- **WHEN** 用户选择错误密钥的包或认证失败的封套
- **THEN** 系统拒绝安装，不解析清单、不申请权限或执行其中的代码

#### Scenario: 缺少入口模块
- **WHEN** 清单 `main` 指向的文件在包内不存在
- **THEN** 系统拒绝安装，并提示入口文件缺失

#### Scenario: 名称或描述使用本地化对象
- **WHEN** 清单 `name` 或 `description` 使用以语言为键的对象
- **THEN** 系统拒绝安装，开发工具也拒绝构建该配置

#### Scenario: 不支持的 API 版本
- **WHEN** 清单 `apiVersion` 大于宿主支持的最高版本
- **THEN** 系统拒绝安装，并提示需要更新应用

#### Scenario: 不支持的运行时模块
- **WHEN** 清单要求当前宿主未提供的受管模块 ABI
- **THEN** 系统在权限确认和作者代码执行前拒绝安装，并提示升级应用或使用兼容 SDK 重建

#### Scenario: 自定义默认语言
- **WHEN** 清单声明 `i18n: { defaultLocale: "zh-Hans" }`，包含对应有效字典
- **THEN** 包校验接受该配置，并以中文作为翻译缺失时的默认字典，不修改清单名称或描述

#### Scenario: 没有语言资源的插件
- **WHEN** 插件未声明 i18n 且包内没有语言文件
- **THEN** 清单按原有规则通过校验，宿主使用原始字符串

#### Scenario: 非法语言资源拒绝安装
- **WHEN** 签名有效但语言文件包含非法 JSON 或缺少默认字典
- **THEN** 安装在确认、持久化和作者代码执行前失败，已安装插件和用户数据保持原状
