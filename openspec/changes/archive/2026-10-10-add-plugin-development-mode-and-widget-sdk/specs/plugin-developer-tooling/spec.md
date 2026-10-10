## Purpose

定义独立于 FolderSpan Kotlin 仓库的插件开发工具，让第三方作者通过创建项目、启动开发和正式构建三个入口完成开发，并自动处理清单生成、页面装配、源码编译、诊断和宿主日志，减少重复配置和手工操作。

## ADDED Requirements

### Requirement: 一次创建即可开始

工具 SHALL 提供 `folderspan create <directory>` 创建命令，生成可安装依赖的 TypeScript 项目、SDK 依赖、编辑器类型配置、默认计数页面、单一插件配置及 `npm run dev` / `npm run build` 脚本。默认模板 SHALL 不需要 FolderSpan 源码仓库、Gradle、Android SDK 或 Flutter。完成依赖安装后，开发者 SHALL 能直接启动开发，不需要另写渲染桥接和构建脚本。目标目录非空时 SHALL 不覆盖既有文件。

#### Scenario: 创建新项目
- **WHEN** 开发者在空目录目标执行创建命令并安装依赖
- **THEN** 编辑器可提示 Widget API，开发命令可启动默认页面项目

#### Scenario: 保护既有目录
- **WHEN** 创建命令的目标目录已有文件
- **THEN** 工具明确拒绝覆盖并保留原文件

### Requirement: 单一配置来源

插件 id、名称、正式版本、权限范围、页面 id/标题/入口和文件动作元数据 SHALL 在项目配置中各声明一次。工具 SHALL 从该配置生成最终 `manifest.json`、页面和动作装配代码，开发者 SHALL 不需要同时维护清单贡献点和手写注册列表。构建 SHALL 校验重复 id、缺失入口、不支持的权限、非法资源路径和相互矛盾的元数据，并定位到配置或入口文件。页面 SHALL 使用默认导出的 SDK Widget 类，作者源码 SHALL 不直接导入底层 folderspan 桥接模块或提交 JSON 页面。

#### Scenario: 新增页面
- **WHEN** 开发者添加默认导出的 Widget 文件并在项目配置中声明页面
- **THEN** 下一成功构建自动生成清单贡献点和页面装配，showInToolbox 为 true 或未填写时宿主出现新入口

#### Scenario: 配置入口不存在
- **WHEN** 页面配置引用不存在的源码文件
- **THEN** 构建失败并显示对应配置项，不发布不完整构建

### Requirement: 页面工具箱可见性配置

每个 pages 项 SHALL 支持布尔配置 showInToolbox，未填写时默认 true。false 的页面 SHALL 仍参与同一插件的 Widget 注册、包构建和内部导航，只从正式及开发工具箱入口列表中隐藏。开发配对、手动默认打开及页面移除后的默认入口 SHALL 选择第一个可见页面；全部隐藏时 SHALL 不自动打开内部页面。非布尔配置 SHALL 被构建拒绝。

#### Scenario: 主页面显示而详情页隐藏
- **WHEN** 同一插件的 main 页面可见、details 页面配置 showInToolbox 为 false
- **THEN** 工具箱只显示 main 入口，main 仍可 push details 并接收返回结果，两个页面共享同一插件身份和安装包

#### Scenario: 第一个声明页面为内部页面
- **WHEN** 隐藏页面声明在可见页面之前，或全部页面隐藏
- **THEN** 默认入口跳过隐藏页面，全部隐藏时不自动打开内部页面

### Requirement: 单命令持续开发

`npm run dev` SHALL 在同一进程中完成首次构建、开发端点启动、宿主连接引导、源码/配置/资源监听和后续增量构建。首次配对后 SHALL 自动连接已选择的宿主并打开默认页面；同一开发会话中修改文件只需保存。并发保存 SHALL 合并或按顺序处理，仅发布与当前源码一致且完整通过检查的构建。终端退出 SHALL 关闭监听和开发端点，不遗留开发子进程。

#### Scenario: 保存页面文件
- **WHEN** 已建立开发会话的开发者修改页面文件并保存
- **THEN** 工具自动检查并发布新构建，宿主更新页面，无需额外命令

#### Scenario: 编译期间再次保存
- **WHEN** 一个构建尚未结束时，开发者继续修改并保存
- **THEN** 旧结果不覆盖新源码对应的成功结果，工具最终发布最新完整构建

### Requirement: 严格编译与运行环境一致性

开发和正式构建 SHALL 对 TypeScript 做严格类型检查，并将受管 `@folderspan/sdk` 模块及其子路径保留为宿主 external，只把插件业务代码和允许的普通第三方依赖打包为宿主可执行的源码 ES 模块。构建 SHALL 从实际模块图生成签名 `runtimeModules` 精确 ABI 需求，并拒绝最终 bundle 中残留的 SDK 实现或 Compose 生成绑定。插件代码的类型环境 SHALL 不默认包含 DOM 或 Node 宿主 API；构建 SHALL 拒绝未打包的非受管依赖、Node 内建模块和已知不受支持的动态模块路径。构建不能把浏览器预览或 Node 执行成功当作真实插件引擎验证。

#### Scenario: 类型错误阻止发布
- **WHEN** 开发者向要求布尔值的组件属性传入不合法类型
- **THEN** 类型检查显示源码位置并阻止该构建发布

#### Scenario: 引用 Node 内建模块
- **WHEN** 页面尝试导入 Node 的文件系统模块
- **THEN** 工具提示插件环境不支持该模块，不生成看似成功但无法运行的包

#### Scenario: 使用宿主 SDK 与普通第三方依赖
- **WHEN** 页面同时导入 `@folderspan/sdk` 和一个允许的纯 JavaScript 第三方依赖
- **THEN** 构建保留宿主 SDK import、记录对应 ABI，并只把第三方依赖打进业务 bundle

### Requirement: 开发宿主能力握手

开发配对和每次成功构建发布前，工具 SHALL 获取目标宿主支持的插件 API 与运行时模块 ABI，并与本地 SDK 编译元数据比较。不兼容构建 SHALL NOT 替换宿主中的上一成功 revision，终端和宿主开发界面 SHALL 显示缺失模块、所需 ABI 及升级宿主或切换 SDK 的处理建议。

#### Scenario: 本地 SDK 新于宿主
- **WHEN** 作者升级本地 SDK 后保存源码，而已配对宿主缺少构建要求的模块 ABI
- **THEN** 工具不发布该 revision，宿主继续运行上一成功版本并显示兼容诊断

### Requirement: 源码诊断与日志

开发构建 SHALL 生成用于定位原始 TypeScript 的源码映射。终端和宿主开发界面 SHALL 展示编译、启动、构建、事件和异步错误的原始文件及可获得的行列位置；组件相关错误 SHALL 同时显示页面或组件路径。宿主控制台日志 SHALL 连续转发到开发终端，并标明项目与构建；日志展示 SHALL 有界，配对凭据 SHALL 不出现在日志或发布包中。

#### Scenario: 按钮回调抛错
- **WHEN** TypeScript 页面中的按钮回调抛出异常
- **THEN** 终端及开发界面显示原始源码位置和对应页面，而不只显示打包后的 main.js

#### Scenario: 日志持续输出
- **WHEN** 插件调用 console.info 并经历一次成功刷新
- **THEN** 开发终端持续显示刷新前后的日志并标记相应构建

### Requirement: 重载与重启控制

开发终端 SHALL 提供重载、热重启和查看连接状态的简单操作，宿主开发界面 SHALL 提供等效操作。默认保存动作 SHALL 选择状态恢复式重载；需要重启时 SHALL 显示清楚原因。开发者 SHALL 不需要结束开发进程或重新安装才能重试当前构建。

#### Scenario: 从终端热重启
- **WHEN** 开发者在持续开发终端触发热重启
- **THEN** 已连接宿主按最新成功构建重启临时页面状态，监听进程继续运行

### Requirement: 一条命令生成正式包

`npm run build` SHALL 使用相同项目配置及源码，生成三种模式之一的正式 `.fsplugin`：明文 ZIP `none`、默认自带密钥 `embedded-key`、外部密钥 `external-key`。配置 SHALL 支持 `encryption: { mode, keyFile? }`，CLI `--encryption`、`--key` SHALL 覆盖配置；`keygen` SHALL 独占生成随机 32 字节密钥文件。两种加密模式 SHALL 完整 AES-256-GCM 加密并认证封套元数据，清单 SHALL 记录实际模式，密钥路径和外部密钥文件 SHALL NOT 入包。开发构建 SHALL 固定明文 ZIP 且不读取正式密钥。正式版本 SHALL 使用配置 SemVer，失败 SHALL 保留原输出。

#### Scenario: 正式打包后安装
- **WHEN** 一个成功开发过的项目执行正式构建并从文件安装产物
- **THEN** 撤销该项目的开发配对后，Widget 页面仍通过正式安装独立运行，安装沿用原有同意和版本规则

#### Scenario: 构建失败保护产物
- **WHEN** 正式构建在编译或资源校验阶段失败
- **THEN** 命令返回失败，不将半成品标记为可安装的最新包

### Requirement: 正式签名工具与私钥隔离

工具版本 SHALL 为 0.1.0，SDK 与业务 API SHALL 保持现有版本。sign-keygen SHALL 独占创建 0600 的 .fsplugin-signing-key，保存独立格式、算法、SPKI 公钥与 PKCS#8 私钥，读取 SHALL 校验公私钥匹配。正式三种模式 SHALL 先签名再打包/加密；signing.keyFile SHALL 提供配置，--signing-key SHALL 优先并映射 buildProject 的 signingKey 参数。缺少密钥 SHALL 失败，不生成新作者身份；开发模式 SHALL 不要求签名私钥。

项目模板 SHALL 提供签名配置与生成步骤；私钥的配置路径、CLI 路径、专用后缀及已知格式 SHALL 排除输入、资源、源码映射和分发模板。正式示例 Gradle 入口 SHALL 使用 folderspan.pluginSigningKey；测试 SHALL 在进程内生成临时签名密钥，不提交私钥。

#### Scenario: 没有签名密钥
- **WHEN** 作者直接构建正式包但未配置或提供有效签名私钥
- **THEN** 构建失败并保留已有产物，开发配对仍可运行
