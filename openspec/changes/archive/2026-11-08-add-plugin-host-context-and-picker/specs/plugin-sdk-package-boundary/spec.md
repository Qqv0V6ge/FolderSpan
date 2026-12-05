## MODIFIED Requirements

### Requirement: 构建输入与需求一致

工具 SHALL 从实际构建模块图和安装的 SDK 元数据生成运行时模块需求，并 SHALL 验证每个受管 SDK import 都有唯一对应 ABI。作者手写的多余需求、缺失需求、SDK 元数据冲突和最终 bundle 中残留的 SDK 实现 SHALL 使构建失败。

工具 SHALL 从实际用于编译的 SDK 注册表 sdkVersion 生成必填 buildSdkVersion，不接受作者配置覆盖；CLI、浏览器构建、开发包及正式包 SHALL 采用相同规则。SDK 包版本、注册表及编译依赖不一致时 SHALL 拒绝构建。该版本 SHALL 只记录构建来源，不替代既有 API/模块 ABI 校验。

#### Scenario: 清单与实际 import 不一致
- **WHEN** 最终模块图使用 Graphics，但生成清单缺少 Graphics ABI，或清单声明未使用的未知模块
- **THEN** 构建失败并定位到 import 或配置来源，不生成正式包

#### Scenario: 工程版本与实际 SDK 不一致
- **WHEN** 工程选择 SDK A，但实际编译依赖及注册表来自 B
- **THEN** 构建拒绝并定位不一致来源，不生成声称使用 A 的 B 版本产物

#### Scenario: 新包完整生成
- **WHEN** 同一源码分别经过配套 CLI 和 Studio 构建
- **THEN** 两者均从各自实际且配套的 SDK 元数据记录 buildSdkVersion，正式签名覆盖该字段，SDK 实现仍不进入业务 bundle
