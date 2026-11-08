## Purpose

定义插件开发工具、npm SDK 与正式 `.fsplugin` 的职责边界，使作者继续获得完整类型与开发体验，同时保证共享宿主 SDK 不进入插件包，构建结果可验证且与目标宿主兼容。

## Requirements

### Requirement: 宿主 SDK 外部化构建

开发和正式构建 SHALL 对 TypeScript 做严格检查，并 SHALL 将受管 `@folderspan/sdk` 模块及其子路径保留为宿主外部模块。构建 SHALL 继续打包插件业务代码和允许的第三方依赖，SHALL NOT 把宿主 SDK 实现、Compose 生成绑定或宿主参考目录复制进 `main.js`。

#### Scenario: 构建普通 Widget 插件
- **WHEN** 作者从 `@folderspan/sdk` 导入 Widget 与 Material 3 组件
- **THEN** 构建后的业务模块保留可信宿主模块引用，包内不包含 SDK 实现源码

#### Scenario: 使用普通第三方纯 JavaScript 依赖
- **WHEN** 插件使用一个符合插件环境限制且未由宿主管理的第三方依赖
- **THEN** 工具将该依赖打入插件业务 bundle，并继续拒绝 Node、DOM 和不支持的动态模块路径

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

### Requirement: 开发宿主能力握手

开发配对和每次成功构建发布前，工具 SHALL 获取目标宿主支持的插件 API 与运行时模块 ABI，并与本地 SDK 构建元数据比较。不兼容构建 SHALL 保留宿主中的上一成功版本，且 SHALL 在终端和宿主开发界面显示可操作诊断。

#### Scenario: 本地 SDK 新于宿主
- **WHEN** 作者升级本地 SDK 后保存源码，而已配对宿主缺少所需 ABI
- **THEN** 工具不发布该构建，宿主继续运行上一成功版本，并提示升级宿主或切换兼容 SDK

### Requirement: npm SDK 与宿主运行时同源

`@folderspan/sdk` npm 包 SHALL 提供作者类型、编译元数据和必要测试支持；宿主模块 SHALL 从同一受版本控制的 SDK 源和生成基线构建。构建链 SHALL 能证明 npm 公开导出、声明 ABI 与宿主注册模块一致，不能以独立手写镜像维持两套接口。

#### Scenario: SDK 导出发生漂移
- **WHEN** npm 类型导出、构建元数据与宿主模块公开导出不一致
- **THEN** SDK 或应用构建失败，不能发布无法在真实宿主执行的工具包或应用

### Requirement: 插件包内容与体积边界

正式 `.fsplugin` SHALL 只包含清单、插件业务模块、插件专属资源和签名，不得包含 `node_modules`、宿主 SDK 实现或完整开发参考目录。默认创建的无自有大资源插件压缩包 SHALL 不超过 64 KiB；正式 `sdk-showcase` 在移除宿主参考目录后 SHALL 不超过 192 KiB。体积检查 SHALL 报告主要文件和模块来源。

#### Scenario: 默认计数插件超出预算
- **WHEN** 默认模板在没有自有大资源时构建结果超过 64 KiB
- **THEN** 构建或验收失败并列出导致增长的包内文件及模块来源

#### Scenario: showcase 引入完整参考索引
- **WHEN** 正式 showcase 再次把完整 Compose API 目录打入包并超过 192 KiB
- **THEN** 体积验收失败，要求将参考数据移回宿主或文档资源

### Requirement: 源码映射与宿主模块诊断

开发构建 SHALL 保留插件业务源码映射；宿主 SDK 错误帧 SHALL 使用稳定的宿主模块来源名称和 ABI 标识，与插件源码帧明确区分。诊断 SHALL NOT 把宿主模块源码复制进插件包。

#### Scenario: SDK 内部抛出诊断
- **WHEN** 插件调用通过类型检查但触发 SDK 运行时保护错误
- **THEN** 终端显示插件调用位置、宿主模块规范名和 ABI 代次，且包内容仍不包含 SDK 源码
