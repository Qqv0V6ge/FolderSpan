## Purpose

定义由 FolderSpan 宿主统一分发、按 ABI 代次解析并在隔离 QuickJS 实例中按需加载的可信插件 SDK 模块，使共享 Widget、Material 3、Compose Graphics 与 Charts 运行时不再由每个插件重复携带。

## ADDED Requirements

### Requirement: 可信宿主 SDK 模块注册表

宿主 SHALL 为每个支持的插件 API 与模块 ABI 代次提供不可由插件包覆盖的可信模块注册表。注册表 SHALL 至少支持 Widget 生命周期、Material 3、Compose Graphics、Charts 及其依赖模块，并 SHALL 为模块提供稳定规范名、依赖闭包和可诊断来源标识。

#### Scenario: 插件加载声明过的 SDK 模块
- **WHEN** 兼容插件导入其签名清单声明的 `@folderspan/sdk` 或受管子路径
- **THEN** Native 与 Web 宿主均从对应 ABI 的可信注册表加载模块，而不是从插件包读取同名文件

#### Scenario: 插件尝试覆盖宿主模块
- **WHEN** 插件包包含与宿主 SDK 规范名相同或试图映射该名称的模块
- **THEN** 宿主忽略或拒绝该覆盖，实际执行的 SDK 模块仍来自可信注册表

### Requirement: 模块来源与解析边界

宿主 SHALL 区分插件包模块、可信 SDK 模块和底层宿主桥接三个来源。插件业务模块 SHALL 只能导入包内相对模块及清单声明的可信 SDK 模块；底层 `folderspan` 桥接 SHALL 只允许可信 SDK 模块导入。绝对路径、网络 URL、未知 bare import、越界相对路径和未声明宿主模块 SHALL 被拒绝。

#### Scenario: 业务代码直接导入底层桥接
- **WHEN** 插件入口或包内业务模块直接导入 `folderspan`
- **THEN** 模块解析在执行该模块前失败，并说明业务代码必须使用公开 SDK 模块

#### Scenario: SDK 模块访问底层桥接
- **WHEN** 可信 SDK 模块导入当前 API 代次的 `folderspan` 桥接
- **THEN** 宿主允许解析，并继续在每次实际能力调用时执行权限、认证和资源限额检查

### Requirement: 按需模块闭包

宿主 SHALL 只加载插件实际声明并导入的 SDK 模块及其依赖闭包。基础 Widget 插件 SHALL NOT 因启动而初始化 Graphics、Charts 或完整 Compose 声明全集；导入具体 Compose 子路径 SHALL NOT 隐式加载无关包的生成绑定。

#### Scenario: 基础计数插件启动
- **WHEN** 插件仅使用 Widget 生命周期和基础 Material 3 组件
- **THEN** 宿主启动该插件时不加载 Compose Graphics、Charts 或完整 Compose API 目录

#### Scenario: 插件导入 DrawScope 子路径
- **WHEN** 插件导入 Compose Graphics 的 DrawScope 模块
- **THEN** 宿主只加载 DrawScope 所需分片及其传递依赖，不加载文字、动画或其他无关声明分片

### Requirement: 跨平台同一模块契约

同一应用版本中的 Android、Desktop、iOS、Web JS 和 Web Wasm 宿主 SHALL 对相同 API 与 ABI 代次提供相同公开模块图、导出和运行时语义。Web SHALL 在插件专用 Worker 中加载 SDK 模块，不在页面主线程执行插件 SDK 或作者代码。

#### Scenario: 相同插件跨平台运行
- **WHEN** 一个插件在多个受支持平台上声明相同的运行时模块需求
- **THEN** 每个平台解析到相同公开导出与 ABI 代次，平台差异仅存在于宿主能力实现和明确报告的不可用能力

### Requirement: 实例隔离与共享源码存储

宿主 MAY 在应用或 Worker 级别缓存可信 SDK 源码，但每个插件 SHALL 在独立 QuickJS 实例中拥有独立模块实例、全局状态和资源所有权。一个插件修改 SDK 导出的可变对象、崩溃或关闭 SHALL NOT 影响其他插件实例。

#### Scenario: 两个插件使用同一 SDK 模块
- **WHEN** 插件 A 与插件 B 同时导入相同 ABI 的 Widget SDK
- **THEN** 宿主可复用只读源码缓存，但两者的模块状态、回调、页面和资源所有权相互隔离
