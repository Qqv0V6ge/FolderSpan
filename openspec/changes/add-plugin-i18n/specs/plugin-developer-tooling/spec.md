## MODIFIED Requirements

### Requirement: 一次创建即可开始

工具 SHALL 提供 `folderspan create <directory>` 创建命令，生成可安装依赖的 TypeScript 项目、SDK 依赖、编辑器类型配置、使用 `i18n.t` 的默认计数页面、`i18n/en.json` 与 `i18n/zh-Hans.json`、单一插件配置及 `npm run dev` / `npm run build` 脚本。默认模板 SHALL 不需要 FolderSpan 源码仓库、Gradle、Android SDK 或 Flutter。完成依赖安装后，开发者 SHALL 能直接启动开发，不需要另写渲染桥接和构建脚本。目标目录非空时 SHALL 不覆盖既有文件。

#### Scenario: 创建新项目
- **WHEN** 开发者在空目录目标执行创建命令并安装依赖
- **THEN** 编辑器可提示 Widget API，开发命令可启动默认页面项目

#### Scenario: 保护既有目录
- **WHEN** 创建命令的目标目录已有文件
- **THEN** 工具明确拒绝覆盖并保留原文件

#### Scenario: 模板具有双语能力
- **WHEN** 创建的项目安装依赖并完成构建
- **THEN** 两份有效语言字典自动入包，默认页面与宿主名称/标题可随应用语言切换

### Requirement: 单一配置来源

插件 id、名称、正式版本、权限范围、页面 id/标题/入口和文件动作元数据、可选 `i18n.defaultLocale` SHALL 在项目配置中各声明一次。工具 SHALL 从该配置生成最终 `manifest.json`、页面和动作装配代码，开发者 SHALL 不需要同时维护清单贡献点和手写注册列表。构建 SHALL 校验重复 id、缺失入口、不支持的权限、非法资源路径和相互矛盾的元数据，并定位到配置或入口文件。页面 SHALL 使用默认导出的 SDK Widget 类，作者源码 SHALL 不直接导入底层 folderspan 桥接模块或提交 JSON 页面。

#### Scenario: 新增页面
- **WHEN** 开发者添加默认导出的 Widget 文件并在项目配置中声明页面
- **THEN** 下一成功构建自动生成清单贡献点和页面装配，showInToolbox 为 true 或未填写时宿主出现新入口

#### Scenario: 配置入口不存在
- **WHEN** 页面配置引用不存在的源码文件
- **THEN** 构建失败并显示对应配置项，不发布不完整构建

#### Scenario: 默认语言配置生成清单
- **WHEN** 作者在项目配置中声明 `i18n.defaultLocale` 并提供对应字典
- **THEN** 构建将其写入清单，同时保留名称、描述和贡献点标题的兜底字符串

## ADDED Requirements

### Requirement: 自动打包与验证语言资源

开发和正式构建 SHALL 自动发现包根目录的 `i18n/` 文件，不要求作者重复配置 `assets`。显式 assets 包含同一语言文件时 SHALL 只打包一次。两种构建 SHALL 使用相同的配置、文件名、字典及预算校验规则；正式构建 SHALL 将实际语言文件纳入既有全部文件签名及三种包模式。

语言文件新增、修改或删除 SHALL 进入现有开发输入指纹和保存监听，成功后发布包含完整新字典的 revision；非法 JSON、默认字典缺失或构建期间输入变化 SHALL 不发布部分结果，也不覆盖上一成功构建。诊断 MUST 包含文件路径和具体原因。

#### Scenario: 不配置 assets 也携带语言
- **WHEN** 作者提供有效 i18n 目录而未在 assets 中列出它，并使用任一正式模式构建
- **THEN** 正式包携带全部语言文件，签名覆盖其真实内容，宿主可完成校验及本地化安装确认

#### Scenario: 重复资源只收集一次
- **WHEN** 配置 assets 同时包含 i18n 目录或其中的文件
- **THEN** 构建生成单份同路径内容，不产生重复 ZIP 条目

#### Scenario: 删除默认语言文件
- **WHEN** 开发会话中默认语言文件被删除后保存
- **THEN** 工具报告缺少默认字典，不发布 revision，宿主继续使用上一成功版本

#### Scenario: 正式语言文件被篡改
- **WHEN** 正式包中的语言 JSON 在签名后被替换
- **THEN** 宿主拒绝包签名，不显示未经认证的安装文案或执行作者代码
