# v2.1 插件平台验证记录

本机使用 `worktrees/expand-plugin-sdk-platform/`，分支均为 `feat/expand-plugin-sdk-platform`。以下提交是工作树起点。验证包含该目录的未提交改动。

| 仓库 | 起点 | 边界 |
| --- | --- | --- |
| FolderSpan | `3165a7203` | 插件管理、授权确认、文件入口和本变更 |
| FolderSpan/plugin | `79baab2` | 私有运行时、SDK、CLI 及测试 |
| FolderSpanPublic | `b459593` | 软件协议草案，未引入插件模块 |
| folderspan-plugin-studio | `62c7c21` | 编辑、装配、模拟、知识匹配 |
| folder-span-docs | `099a2b8` | 中英文参考和协议草案 |
| FolderSpanHeadless | `448f077` | P4 开发宿主 |
| FolderSpanHeadlessPublic | `7e62a2b` | P4 普通版契约与兼容性 |
| FolderSpanHeadlessPro | `a3113b4` | P4 私有执行器 |

## 2026-12-27 交付范围复核

本次核对本地工作树源码与已有验收结果，未重跑整套构建或实机测试。下文按日期保留各轮结果，当前进度以[任务清单](tasks.md)为准。

| 任务 | 已有证据 | 待完成或复验 |
| --- | --- | --- |
| 1.1、10.8 | `PluginHostApi` 对 `commands.invoke`、`providers.request` 检查 `services.call`，`PluginModule` 已绑定运行时。 | `plugin/sdk/extension-contract.mjs` 仍将这两项列为 `planned: true` 且权限数组为空。核对开放范围、声明及 Studio 和文档生成结果，复验 OCR、翻译与归档组合的跨跳授权。 |
| 3.2 | 内部委托与回执有定向测试，测试用内存操作记录。 | 主控合入后接入实际审批与持久记录，复验子命令、任务和服务中的委托传递与断线恢复。 |
| 7.3 | `HomeScreen` 按授权显示入口，`PluginGlobalSearchDialog` 已请求、分页并渲染结果。 | 使用真实第三方 Provider 复验目标平台上的展示、禁用、窗口尺寸和替代入口。 |
| 7.4 | 已能查询宿主版本、平台与运行模式。 | 主题为 `unknown`，字体缩放和磁盘为 `null`。`system.open` 契约要求 `system.info`，宿主却落入 `storage.local` 分支，系统服务桥接缺少对应处理。补齐后复验查询和跳转。 |
| 7.5、7.7 | 已接入设备操作和状态事件，Android 与 iOS 在支持时可移交系统面板。 | 实机复验断线与切换身份。系统移交只返回状态，还需核对扫码及照片选择结果、取消和临时数据释放。 |
| 8.1–8.3 | 已有同步兼容映射、分区和 JSON 事务逻辑。`PluginExtendedServicesTest` 使用内存存储。 | `PluginExtendedServices` 读取 `extensions/<id>/…`，正式 `AuthenticatedPluginBlobStore.owner` 只接受 `development/`、`packages/` 和 `data/`，路径校验不兼容。需用正式存储复验分区、凭据及数据库，并补齐分页、版本迁移和回滚验证。 |
| 10.2、10.3 | 已接入创建、改名、移动和删除，内存网关有分段写入测试，批次来源和同步检查点已有校验。 | 默认 `PluginProviderFileApiGateway` 对分段写入、提交、中止、空间查询及同步返回 `unsupported`。仍需能提供安全事务语义的平台完成正向验收。 |
| 10.9 | 双语文档已有 Provider 说明。使用 SDK 0.1.0 独立编译中英文 `tutorial-plugin/providers.md`，两种语言的第二段均通过。 | 首段从 `@folderspan/sdk` 导入 `providers`，两种语言均报 TS2305。复核 `@folderspan/sdk/extensions` 公开导出与示例参数，再独立编译并验证取消行为。 |

另复核了 12 月 26 日的签名 Provider 适配记录。当前 `PluginRuntimeProviderServiceAdapter` 已允许转发分享、下载、同步规则、认证和 AI 的部分操作。转发仍需匹配已安装的提供器，实际执行结果取决于所选实现及授权。

## 核对构建输入

SDK 和 CLI 的本地开发版本均为 0.1.0。不能仅凭包版本判定本次制品相符。文档站 `scripts/plugin-contract-reference.json` 和 Studio `scripts/extension-reference.json` 记录运行时、声明、扩展契约和双语参考的 SHA-256。使用文档站的 `npm run check:plugin-contract` 核对。Studio 用当前工作树打包的 SDK、CLI 与重新生成的浏览器运行时在隔离副本中验证。未发布新包，未替换正式依赖锁。

## 已验证的边界

- SDK 运行 `npm run build` 和 `npm test`。CLI 运行 `npm test`，包含安装包、开发构建、正式签名、无页面模板和篡改拒绝。
- 两端客户端运行 `./gradlew --no-daemon --offline --max-workers=1 :core:validateAppStringCatalogs :core:libresGenerateStrings`。双语软件协议仍为正式 1.2 版。涉及临时对象和许可的文本只作为待评审草案，未变更同意记录。
- 受并发构建的内存压力影响，JVM 采用 Kotlin 编译器、JUnit 和隔离复制的 v2.1 依赖缓存，重编本次插件源码、新生成的注册表、prelude 和所涉共享界面。完整 Gradle 测试和其他操作系统仍需独立验证。
- `PluginOnlineExecutionTest` 与 `PluginOnlineRuntimeJvmTest` 使用测试授权方和真实引擎。前台与受限实例使用同一租约，实例互不继承 JS 状态。单个退出不释放其余实例的许可，退款和授权中断停止所有绑定。未连接真实商城。
- `PluginFileAccessTest`、`PluginSafeDirectoryGatewayTest`、`PluginHandleDirectoryGatewayTest` 覆盖本机 Linux 文件和句柄模拟。检查批量审批、取消、过期引用、目录外枚举、同路径替换、符号链接、硬链接及独占创建。单次审批不保证多文件写入具有事务性。
- `PluginExtensionManifestTest`、`PluginExtensionIndexTest`、`PluginExtensionRuntimeJvmTest` 与 `PluginOperationQueryTest` 核对共用配置向量、安装回滚、受限调用、额度、撤权、能力查询和过期响应。
- `PluginDelegatedCommandTest` 由测试委托提供内存操作记录。验证签名命令、文件读取交集、网络与存储拒绝、并发和失联后的回执。当前没有生产 MCP 适配器，主控合入后仍须验证持久记录、工具发现、审批与断线恢复。
- 共享界面由 `PluginExtensionPermissionUiTest` 运行 Compose 组件。工作区登记的整应用入口为「工具箱 → 插件」，组件测试不覆盖该导航链。

## 本机结果

| 检查 | 结果 |
| --- | --- |
| SDK 与 CLI | 493 项和 79 项均通过 |
| 插件 JVM 定向测试、UI 树回归、Compose 组件 | 分别通过 107、16、8 项。检查普通文件菜单、单文件打开方式、工具栏、菜单数量上限、入口排序与隐藏、重复开窗聚焦 |
| 无插件构建边界 | 剔除插件依赖后独立编译首页、窗口契约和无插件接线通过，尚未打包 |
| 移动适配 | 使用 Android 37.1 接口做了目录适配器类型检查。未验证移动设备或 Apple 平台 |
| Studio | 配套隔离副本执行全套 npm test，2079 项通过。更新 P1 文档摘要后复验 62 项知识与契约测试，生产构建通过 |
| Studio 浏览器 | 最新副本运行 `npm run test:browser`，Chromium 和 Firefox 各通过 30 项，含 SDK 补全、Wasm 构建和签名下载。使用本地离线知识夹具和已有图形 Worker；未覆盖原生权限窗口、手机输入法和 Safari |
| 文档与 Studio 一致性 | 51 项公开操作、118 个中英文页面及重载签名通过核对 |
| 双语站点 | 类型检查、示例、MDX 和专项链接检查通过。4 GiB 堆上限首次重试失败。增至 6 GiB 后使用 `npm run build -- --no-minify` 成功生成中文站 510 个 HTML。英文站编译期间交换空间用量超过 40 GiB，内存保护中止构建。未得到完整英文产物，`check:i18n` 未通过 |

下列截图由本次代码中的 Compose 组件使用 `FolderSpanTheme` 和模拟数据渲染，用于核对用户确认的输出名称、位置和控件。没有安装示例中展示的图片处理插件。

| 视图 | 窄窗 | 宽窗 |
| --- | --- | --- |
| 一次性授权 | [390 × 844](screenshots/selection-390x844.png) | [768 × 900](screenshots/selection-768x900.png) |
| 入口与订阅设置 | [390 × 844](screenshots/preferences-390x844.png) | [768 × 900](screenshots/preferences-768x900.png) |

## 2026-12-23 本机增量验证

本节覆盖同一组工作树里的 P1 变更。上文是较早批次的结果。客户端预览使用 `-PreleaseVersion=2.1.0`。私有实现保留在 FolderSpan 和它的 plugin 工作树，未改动公开客户端和 Headless 的插件运行范围，未连接生产服务。

### 命令与页面

- 从共享界面的真实文件菜单触发 `file.openWith`。首次打开 Markdown 隐藏页，再选第二份文件，原桌面窗口收到一次新的聚焦请求。关闭后重新进入会建立新窗口。超出 64 KiB 时提示返回使用默认查看器。选择交付不再经过同步 KV。
- JVM QuickJS 用例验证 B 先于 A 返回、关闭时取消在途请求、迟到响应丢弃、快照及日志不含测试文件参数。SDK 追加了恢复后不重放旧请求、再次点击独立返回、同一请求重复开页和超限输入测试。
- `PluginApplicationEntryTest` 安装签名测试包，用 Compose 手动触发侧栏、设置、搜索和 Ctrl+Shift+2。默认未启用的快捷键无效，启用后可触发，隐藏后不再触发。两个插件争用同一快捷键时，持久化只保留最后一次明确选择。
- Web 的文件命令在原标签页内复用同一插件入口。普通页面使用独立标签页。被拦截时重新核对产物、权限代次和入口可见性，重试不派发文件命令。工作区已登记 `plugin.web-command-window` 和 `plugin.mobile-window`，未将路由登记算作浏览器或真机验收。

下列截图来自桌面 Compose 的真实签名 Markdown 包联调，使用测试文件和第一轮 `8b3b70d7…` 契约。

| 首次打开 | 同窗重新选择 | 大文件回退 |
| --- | --- | --- |
| [first.md](screenshots/markdown-initial.png) | [second.markdown](screenshots/markdown-reused.png) | [oversize.md](screenshots/markdown-large.png) |

Studio 在 Chromium 中运行签名示例的同一套源码。可查看 [320 像素宽的命令联调面板](screenshots/extension-workbench-320.png) 和 [两个目标名互换的预演结果](screenshots/batch-preview.png)。后者展示重名环，不执行改名。

### 处理能力和范围

| 操作 | 当前边界 |
| --- | --- |
| 文件属性与预览 | 用户手动选择提供器后才派发，复核目录授权和文件状态，限 5 秒。详情只允许 16 个带类型字段，预览仅支持有界纯文本。两者保留原生属性，任意交互 Widget 的嵌入尚未验收。 |
| 照片属性 | 真实 PNG 37 × 19 的中英文属性各读取 24 字节。元数据已变或撤权时拒绝继续。 |
| 批量改名 | 只开放 `fs.batch.plan`，仅需 `files.read`，在一个已授权目录内按原顺序报告最多 32 个普通文件的预演状态。所有目标平台统一返回 `canCommit: false`。没有批次提交方法，复核、竞态与残留处理属于 5.9。 |

### 配套与复查

`plugin/sdk/dist/extension-contract.json`、`plugin/tooling/package.json`、同级文档参考和 Studio 参考的扩展契约摘要一致，均为 `86e78c4f8a82baf6dff7860fb0d6bcf467612ed1544c9fbd701b8173e868bd26`。双语资料摘要为 `e345232035671a59b5b16141e4e744a4007a7f4751864e13ba9a5981aa95bf74`。操作目录共 54 项，其中 `commands.invoke` 与 `providers.request` 标为规划中。不能将目录计数当成所有平台已开放的操作数。

SDK 在本机运行 `npm run build` 和 `npm test`，退出码 0，499 项通过。CLI 测试在同一工作树的隔离副本运行，避免与 Gradle 同时重写夹具。示例的 `npm test` 合计 14 项通过。中文与英文示例均使用正常 SDK、CLI 和签名装配。工作区根的 `python3 test-routes/generate-page-maps.py` 与附带 `--check` 的复核均退出 0。

- CLI 同步 SDK、工具、三个独立示例、Showcase 和宿主共享夹具后，`npm test` 80 项通过。首次隔离副本缺少应用图标、Web 实现和 i18n 测试源，补齐后重新运行。默认 provider 模板在申请文件读取权限后显示中英文大小字段，取消返回空字段。
- JVM 使用匹配 SDK 和签名包，`PluginBatchRenameJvmTest` 通过真实 QuickJS 和磁盘验证冲突链、环、外部新建文件及撤权。预演没有创建或改写任何文件。另有 5 项公共测试验证大小写、保留名称、信息不足、权限和来源校验。真实 `PreviewProvider` 测试等待超时 5 秒后切换至同一插件的另一个提供器并成功取回结果。
- 普通版从当前源码创建只包含公共构建输入的本机副本，去除 plugin 与 proMain。执行 `./gradlew --offline --no-daemon --max-workers=1 -PreleaseVersion=2.1.0 -PincludeProMain=false :app:shared:compileKotlinJvm` 退出 0。确认产物有 `NoPluginIntegrationKt`，没有 `ui/screen/plugin` 下的类。未打安装包。
- Studio 用 Chromium 的真实 QuickJS 和模拟文件验证独立命令、同一菜单打开隐藏页、重复调用、取消和撤权。批量改名示例先报告可用与冲突，再把两个名称互换，结果均为循环。取消后文件快照不变。照片示例在 PNG 48 × 32、损坏图片与撤权三个场景得到预期结果。`npm run build`、`npm run test:simulation`、`npm run test:preview` 和小屏布局检查通过。预览覆盖 24 项，修正了渲染与显示阶段错误在 Studio 的分类。
- 文档执行 `npm run typecheck`、`npm run build`、`npm run check:i18n`、`npm run check:doc-anchors`、`npm run test:plugin-doc-links`、`npm run test:widget-previews`。调高本机 Node 堆限制后中英文产物均构建成功。对照 118 个双语参考页面，检查 395 篇文档、688 条界面文案及 40,080 处链接和锚点。浏览器验证 8 条登记路径，通过会话内代理将请求指向本轮静态制品。另在 360 × 540 预览中用 Tab 定位 Close，Enter 或空格关闭，验证退订、迟到返回和重新打开。该预览模拟宿主，桌面集成另用真实 QuickJS。

### 文件任务的授权回归

新安装生成本机随机安装标识，旧记录仍可读取。相同签名包卸载后重装，即使授权版本数值相同，原目录读取器也不能继续使用。插件通过 SDK 发起文件操作时，宿主记录当时的安装、产物、开发版本、授权版本及账号上下文。传输期间每次通过受限网关操作都重新核对这些条件，撤销再授权不会恢复原操作。宿主直接读取插件存储时，在仓库锁内为每次独立读取核对当前授权，允许完成正常升级和存储清理后查看新状态。

`PluginTransferTasksTest` 使用真实传输协调器与可控文件网关。5 项用例覆盖复制等待、冲突跳过、移动、取消正在读取的任务、拒绝回落到普通网关和源删除失败的汇总。`PluginFileApiTest` 3 项覆盖目录权限、切换账号、重装及重启。新任务的公开独立提交、任务句柄和恢复仍由 5.1 至 5.3 跟踪。

软件隐私政策的中英文注释草案补充了文件属性、预演和本机安装标识说明。再次执行 `npm run check:i18n`，并解析 MDX 后比较两种语言实际渲染的 HTML，均与补充前一致。没有变更已生效协议、同意版本或账号服务接收方。

### 桌面联调与复现

客户端在本机通过 SDK 注册表校验，执行 `./gradlew --offline --no-daemon --max-workers=1 -PreleaseVersion=2.1.0 -PincludeProMain=true :plugin:jvmTest :app:shared:jvmTest` 的定向测试。完整筛选参数与本机夹具路径位于本轮日志同目录的命令记录。新增的三个示例归档由 `plugin/tooling/test/fixtures.mjs` 按生产签名流程构建，Gradle 测试使用 `plugin/build/widget-fixtures`。独立回放可先运行 `:plugin:generateWidgetFixtures`，再运行以下测试。

| 测试类 | 验收 |
| --- | --- |
| `MarkdownPluginIntegrationTest` | 第一次打开、同窗复用、大文件回退、阻塞读取时关闭和重新进入。晚到的结果没有替换新页面。随后撤销 Markdown 权限，安装批量改名插件，选择两个文件，检查一项冲突和一项空闲，取消并逐个核对磁盘内容及文件总数。 |
| `PhotoPluginIntegrationTest` | 安装照片属性包，检查未授权时不显示，授权后按同一文件读取中英文信息。替换元数据或撤销权限后，旧请求无法读回文件。 |
| `PluginFileViewPanelTest` | 验证深色模式、两种实现切换、在途任务取消、撤权撤下结果、空信息、超时重试和关闭时键盘焦点返回。未覆盖系统读屏器。 |
| `PluginApplicationEntryTest` | 除了三个独立示例，测试工具从 Markdown 工程的临时副本构建专用签名包，验证导航、设置、搜索及快捷键按声明和用户设置触发。 |

### 只读预演和超时复核

最初的预演实现沿用了准备提交时需要的读写权限。确定各平台仅开放预演后，将声明、SDK、宿主与模拟环境一并收紧到只需 `files.read`。示例测试直接检查清单，不请求文件写入或网络权限。SDK 测试核对 `fs.batch.plan`、`fs.rename` 的独立权限和批次提交入口缺失。

重复执行 5 秒超时测试时发现无窗口的桌面进程可能销毁并重建 AWT 事件线程。纯数据提供器原先也会创建依赖原线程的图形宿主，导致后续请求偶发取消。QuickJS 现在仅在包声明了页面或图形模块时初始化图形桥。实际需要图形的模块继续执行线程归属检查。

首次拆分误将原生 Promise 作业钩子与图形桥一同跳过，导致持续执行的 Promise 链可能在退款状态到达前被判为启动崩溃。调整后，托管引擎保留原生作业管理，无图形宿主时不提供图形接口。以工作树源码在同一 JVM 测试类路径上独立编译复测，真实事件线程轮换 5/5、稳定 Canvas 3/3、在线许可中断 3/3 通过。测试使用模拟许可方，Promise 链的退款停止时间为 1981 至 1989 毫秒，许可方无回应时为 3981 至 3989 毫秒。未增加计时器保活旧线程，也未修改 250 毫秒绘制预算。

### 同批验收记录

- 最终只读契约对应的 CLI 80 项、SDK 499 项和示例 14 项均通过。对照权限数组后，在真实磁盘和 Studio 中分别验证仅授予读取权限时可以预演，单独改名返回 `permission_denied`。
- 只读版 Studio 定向单测 85/85、完整模拟、生产构建、24 项预览及 Chromium 的 4 项布局检查通过。前一版 `cd90440f…` 完整单测 2089/2089，Chromium 和 Firefox 各 30/30，两个浏览器的完整矩阵仅代表该版。
- 文档站压缩构建前一版成功。本轮压缩进程被终止后，使用 `npm run build -- --no-minify` 完成双语构建，未改变生产构建配置。重新打开 8 个登记页面，确认批量预演和开发教程都仅要求读取权限。

## 2026-12-23 嵌入界面与窗口操作

本机开发测试使用本页表中的独立工作树。JVM 在 `/tmp/folderspan-p1-inline.GWPLJpWJ/jvm` 构建，按相对路径复制受影响的模块、资源、SDK 及示例输入。使用 `-PreleaseVersion=2.1.0 -PincludeProMain=true`。Web 编译使用当前开发树和匹配的 SDK 快照。各项均含该次未提交修改。

- 4.5 的照片组件随签名包安装，在独立 QuickJS 实例渲染。测试覆盖私有存储和额外文件访问拒绝、禁用未声明页面、限制树深和控件数、撤权和关闭后释放、深色模式和焦点返回。桌面早期回归为 149 项插件测试和 18 项界面测试。日志为 `/tmp/folderspan-p1-inline.GWPLJpWJ/jvm2.log`。
- 文档预览用真实 SDK 渲染照片组件，见 `/tmp/folderspan-widget-docs.UWyQ2Jjg/P1-embedded.md`。隔离 Xvfb 中运行 GNOME Orca 和 Speech Dispatcher，中文、英文实测按钮、切换和 703 像素内容，退出码均为 0。命令、读屏文本与音轨见 `/tmp/folderspan-web-verify.vr8Zno3d/screen/Orca.md`。原生 Compose 已测键盘和辅助语义，未实测移动系统读屏器。
- 4.6 使用注册表 `a419a842`、声明 `27db10a1`、扩展 `b741ed6a` 与资料 `f8ebf061`。SDK 和 CLI 的 `npm test` 分别通过 501 和 80 项。签名测试页在桌面真实运行，通过 165 项插件测试与 20 项共享界面测试。重复点击、手势延后、跨窗、关窗、撤权及分享取消均有回归。对应 `system-sdk.log`、`system-cli.log`、`system-test.log` 和 `plugin-results-system-test`、`app-results-system-test`，均在上述 JVM 目录的上一级。
- JS、Wasm 编译与 Chromium 两项定向测试退出 0，日志见 `/tmp/folderspan-web-verify.vr8Zno3d/p46-final.log`、`p46-browser.log`。平台分享能力、真实浏览器对模拟分享面板的点击、Android API 37 编译和 iOS KLIB 类型检查见 `/tmp/folderspan-share.nMUHYSGe/P1-system-share.md`。没有向实际接收方发送内容。JVM 不支持系统分享，Android 仅支持文字交给系统，Web 及 iOS 按各自接口报告结果。Android 和 iOS 未做设备分享面板实测。
- Studio 在匹配的隔离副本执行 `npm test`，2099 项通过，见 `test-results/p1-window-WXJlmGsu/full46fixed.log`。教程签名、中英文站点与未生效软件协议草案检查见 `/tmp/folderspan-docs-share.iTqzRZDB/P1-4.6.md`。

## 2026-12-23 独立传输

5.1 对应注册表 `b39ec2e6`、声明 `b625ebfa`、扩展 `1f238e6a` 与资料 `fec559ed`。SDK 502 项、CLI 80 项均通过。首次定向 JVM 测试发现终态丢失运行计数，已改为读取最终报告。首次执行展示插件遇到 QuickJS 超时，按原预算重跑通过。Kotlin 增量编译无法解析 FileConflictPolicy，移开隔离目录中的共享界面增量缓存后重编译。插件 184 项和共享界面 20 项均通过。见 `/tmp/folderspan-p1-inline.GWPLJpWJ/` 的 `tasks-guard.log`、`tasks-shared.log`、`plugin-results-tasks-guard` 与 `app-results-tasks-guard`。第一个日志包含共享界面增量编译失败，第二次单独重编共享界面退出 0。

签名插件实测移动前展示来源、目标、冲突策略、关页继续与删除原件的说明。取消后零写入，通过后核对目标完整内容和原件移除。另用阻塞队列验证关页、终止等待及任务继续，确认时和排队时替换来源、未复制的新增目录项和重新授权不会误删数据。按平台可提供的标识和属性核对顶层项目，不能将此视为所有平台支持条件式原子文件改名。批量改名仍只提供预演。

Studio 的 `npm test` 通过 2105 项，见 `test-results/p1-transfer-final-QI9c0fI9/full51final.log`。真实模拟的确认与结果截图在 `test-results/p1-transfers-sim-MeDN20NG/test-results/simulation/`。Web 首轮编译成功，期间文件身份和目录保护有后续增量，完整复测以新一轮结果为准。

### 控制、检查点和分片任务

本机日志根目录为 `/tmp/folderspan-p1-inline.GWPLJpWJ`。各次 Gradle 验证均使用隔离副本与 `--offline --no-daemon --max-workers=1 -PreleaseVersion=2.1.0`。脚本和 XML 记录具体筛选项，以下均为定向回归。

| 阶段 | 本机命令与结果 | 证据 |
| --- | --- | --- |
| 5.2 | `:core:jvmTest` 12 项、`:plugin:jvmTest` 189 项、`:app:shared:jvmTest` 20 项通过。SDK 与 CLI 分别通过 502 和 80 项。 | `control-current.run`、`control-current.log`、`control-sdk.log`、`control-cli-recheck.log` |
| 5.3 | 同三模块 12、194、23 项通过。SDK 与 CLI 通过 502 和 80 项。 | `compute-current.run`、`compute-current.log`、`compute-sdk.log`、`compute-cli.log` |
| 5.3 Web | JS 和 Wasm 6 个编译目标通过，Chromium Headless 141 三项通过。 | `/tmp/folderspan-web-verify.vr8Zno3d/p53-check.log`、同目录 `p53/browser-report/index.html` |
| 无插件宿主 | 去除 plugin、proMain 后使用 `-PincludeProMain=false :app:shared:compileKotlinJvm`。重跑退出 0，检查存在 NoPluginIntegrationKt 且无插件界面实现。 | `no-plugin.log`、`no-plugin-recheck.log` |

5.2 首轮试验暴露引擎可能先于许可回调关闭的问题。现在关闭时也核对已停止原因，复测退款、换号和并发撤权。真实协调器验证取消等待在写操作退出、普通任务入口无法重启受限任务、失败回执区分源删除和未写入、检查点只可认领一次。重启验证通过序列化任务记录和重建调度器执行，未模拟系统断电。首次 CLI 隔离副本缺少应用图标，补齐同源输入后重新执行完整测试。

5.3 通过签名项目实际调用三片任务。每片全新 QuickJS，拒绝继承前台文件权限。任务菜单只交付引用、类型、状态和进度。另用可控的分片回调覆盖关页暂停、重建后确认、终止等待、进度倒退、32 次上报、128 片和 16 KiB 边界。检查点留在插件私有数据中，清理数据可以移除且业务数据备份不携带。Studio 5.2 与 5.3 分别通过 2109 和 2114 项单测，真实模拟截图在 `test-results/p1-controls-HiPUcB6i/test-results/simulation/` 和 `test-results/p1-compute-sim-AZkN2tYR/test-results/simulation/`。三份配套报告为 `/tmp/folderspan-docs-tasks.ehcHOWs2/P1-5.1.md`、`/tmp/folderspan-docs-task-actions.yahVmpog/P1-5.2.md` 和 `/tmp/folderspan-docs-compute.XULBguoU/P1-5.3.md`。

## 2026-12-23 文件流和检索

6.1 的 SDK、CLI 各通过 503、80 项。JVM 三模块 12、203、23 项通过，见日志根目录的 `stream-current.log`。实际读取 33,554,451 字节文件，单次返回的字节数峰值为 262,144，慢消费者暂停时另一个句柄仍可读取，撤权后句柄数归零。此处计量桥接数据量，没有把它当作整个进程内存峰值。Linux 上单独启动的 JVM 在匿名文件写入后强制退出，目标目录仍无残留。见 `/tmp/folderspan-web-verify.vr8Zno3d/p61/halt-check.log` 和 `/tmp/folderspan-docs-streams.MgEnmPPe/P2-6.1.md`。Studio 2122 项通过，见 `test-results/p2-streams-full-dWaFduqs/full61.log`。

6.2 的 SDK、CLI 各通过 504、80 项。JVM 三模块 12、210、23 项通过，见 `search-final-sdk.log`、`search-final-cli.log`、`search-current.log`。构造跨分块和分页的中文搜索词，验证无匹配空页可继续、查询参数不可篡改、授权变化立即拒绝、同尺寸和时间戳的替换不沿用旧进度。图像和音频提示仅读取至多 64 KiB 头部，文件扩展名不能证明其格式。6.1 首轮 Web 测试未提供运行时登录状态，触发既有敏感路径保护，后续用已认证的本地测试会话复测。

6.1 和 6.2 的 Web JS、Wasm 六个编译目标以及 Chromium 中的 4 项测试复测均退出 0。日志在 `/tmp/folderspan-web-verify.vr8Zno3d/p62-check.log` 和同目录的 `p62-browser.log`，报告为 `p62/browser-report/index.html`。Studio 2128 项单测与 Chromium 模拟通过，见 `test-results/p2-search-full-FWTCAOd3/full62.log` 和 `test-results/p2-search-browser-jg76q9Fw/test-results/simulation/streams.png`。文档双语与示例记录为 `/tmp/folderspan-docs-search.f0DJBqkB/P2-6.2.md`。

## 2026-12-23 批量操作

6.3 使用本机工作树的 SDK 和签名项目。契约摘要为 `8f7dbfb818f70b492d0ab1118a6934c709322a4762520e4e89851bf851137d98`。SDK 504 项、CLI 80 项和 JVM 核心 12 项、插件 215 项、共享界面 23 项均通过。命令和日志在 `/tmp/folderspan-p1-inline.GWPLJpWJ/batch-final-jvm.run`、`batch-final-jvm.log`、`batch-final-sdk.log`、`batch-final-cli.log`。覆盖 Linux 桌面签名项目在原窗口确认整批、来源替换、目标抢占、撤权、已完成一项后取消和重复提交。改名和删除都仅可预演。

Web 插件的 JS 浏览器测试 8 项及 Wasm 测试编译通过，报告在 `/tmp/folderspan-web-verify.vr8Zno3d/p63/browser-report/index.html`。文件范围包含 Web 页面内复制、移动、创建、缺少内容、跨空间拒绝和预演后替换。六项编译首轮的共享界面 Wasm 在编译时混入下一阶段对话框而失败，保留 `p63-check.log`，跟随 6.4 完整源码再验。

Studio 单测 2133 项、模拟、构建和 Chromium 短布局通过，日志在 `test-results/p2-batch-full-5uzcDWs6/full63.log`、`test-results/p2-batch-browser-XrZjtzDK/simulate63.log`、`test-results/p2-batch-build-q5bSY0Sx/build63.log`。批量确认截图在 `test-results/p2-batch-browser-XrZjtzDK/test-results/simulation/batch-review.png` 和同目录的 `batch-conflict.png`。中英文站点、16 个 CLI 工程、414 篇翻译、41,348 条链接及锚点和 1,002 个路由见 `/tmp/folderspan-docs-batch.giT20XcB/P2-6.3.md`。

## 2026-12-23 设备目录

6.4 使用本机 v2.1 的私有端、公开端和私有插件工作树的未提交源文件。私有端临时副本与工作树逐文件对照，源码无差异。执行命令与日志为 `/tmp/folderspan-p1-inline.GWPLJpWJ/peer-final.run`、`peer-final.log`，退出 0。JVM 核心 33 项、插件 234 项、共享界面 53 项全部通过。结果目录为同级 `core-results-peer-final`、`plugin-results-peer-final`、`shared-results-peer-final`，截图为 `ui-peer-final/device-owner.png`、`ui-peer-final/device-final.png`。首轮替换夹具会重复移动已移动过的文件，修成仅在第一段之后替换，验证第二次读取返回 conflict。最初的隔离副本复测脚本工作目录错误，已停止该次执行并从授权工作树重新按校验和同步，未将其作为验收。

设备会话测试覆盖本机分帧和模拟 WebRTC、身份变更、禁用及 48 KiB 边界。私有插件通过回环通道与真实 Linux 目录测试请求和两次批准、静态规则、焦点丢失、同名设备换连接、目录替换、逐段撤权和拒绝覆盖。没有连接第二台物理设备。公开端不注册插件处理器，普通配置 26 项、含 Pro 配套 41 项通过，About 仅在后者的源集内。日志为 `/tmp/folderspan-web-verify.vr8Zno3d/p64-public.log`、`p64-pro.log`。同目录的 `p64-check.log` 包含私有 JS、Wasm 六目标复验，退出 0，已覆盖 6.3 首轮未通过的共享界面 Wasm。

双语软件协议现行 1.2 的 37 段与两客户端逐段一致，新增说明仍为草案。见 `/tmp/folderspan-docs-devices.QAJVIauW/terms-sync.log`。Studio 保留静态来源模拟，缺少可信连接时拒绝动态设备访问。2136 项、浏览器交互、构建与 Chromium 短布局通过，见 `test-results/p2-device-full-htKoF3xn/full64.log`、`test-results/p2-device-browser-kO6QPP3w/simulate64.log`、`test-results/p2-device-build-HvppXkkI/build64.log`。

## 2026-12-26 分享与网络来源

6.5 在本机 `feat/expand-plugin-sdk-platform` 工作树完成了分享只读会话和受限 S3 目录。设备会话新增独立 ShareReadV1 通道，分享范围绑定当前 token、连接和同一分享范围对象。单文件分享不能列出相邻条目，目录只返回虚拟路径，旧客户端、仅下载连接、普通设备连接和缺少安全处理器均返回 `unsupported`。分享不会复用设备写入权限。

网络来源只开放宿主生成的不透明来源 ID。受限 S3 读取要求当前连接、精确前缀、HTTPS、未启用内容加密和强 ETag。范围读取使用 `If-Match` 与精确 `Content-Range` 复核。新建仅在标准 AWS S3 区域端点支持，使用 `If-None-Match: *`，拒绝覆盖和跳转。插件不接触账号、密钥、签名或真实连接字段。跨来源复制只允许单个远端普通文件导出到已授权的 Linux 本地新文件，超过 32 MiB、身份变化、撤权或冲突时停止并清理暂存，不允许移动或覆盖。

当前工作树定向 JVM 回归共 117 项通过。核心 65 项包含 `DeviceSessionProtocolTest` 15、`DeviceSessionFramesTest` 3、`DeviceSessionPermissionTransportJvmTest` 15、`RestrictedS3DirectoryTest` 6、`KtorS3NetworkClientTest` 17 和 `NetworkStateTest` 9。插件 38 项包含双端设备、分享、网络、目录授权、端点和文件流测试。共享界面 14 项包含目录确认、设备确认和软件同意测试。所有 XML 结果位于 `FolderSpan/{core,plugin,app/shared}/build/test-results/jvmTest/`，失败和错误均为 0。

公开版协议与传输回归 71 项通过，私有 Web JS/Wasm 六目标和浏览器回归退出 0。Studio 6.5 的 `npm test` 2140 项通过，模拟、构建和 Chromium 短布局通过，证据在 `folderspan-plugin-studio/test-results/p2-sources-full-yyy2jSOm/full65.log`、`p2-sources-browser-XmDj2md0/simulate65.log` 和 `p2-sources-build-O6ZBtfYw/build65.log`。文档站 6.5 双语 API、权限、来源和示例资料已落工作树，非压缩双语构建、链接与图表回归通过。压缩构建曾因内存中断，不能作为已通过证据。

## 2026-12-26 归档与完整性处理

6.6 已落入插件正式工作树。SDK 新增 `fs.processing` 的 `hash`、`archive.list`、`archive.read` 和 `archive.create`。处理入口接收插件已持有的内存字节，宿主不从未授权路径读取文件，也不创建未经审核的输出文件。ZIP 仅接受受限的 store/deflate 解析结果，限制输入 8 MiB、展开 16 MiB、128 个条目、16 层路径和 512 字节名称。绝对路径、`.`、`..`、反斜杠、空段、重复或特殊条目都会拒绝。显式空目录会保留在虚拟目录结果中。SHA-256 使用小写十六进制摘要。

SDK 构建和测试通过 504 项，CLI 测试通过 80 项。新增 JVM 回归 `PluginFileProcessingJvmTest` 2 项通过，覆盖空目录保留、中文内容、创建后读取、摘要、危险路径、超大展开预算和超大条目数量。结果 XML 位于 `FolderSpan/plugin/build/test-results/jvmTest/TEST-com.folderspan.plugin.PluginFileProcessingJvmTest.xml`。旧的插件包安装解析器保持原有 20 MiB、32 MiB 和 512 条目限制，没有改变安装语义。

本阶段提供内存归档处理和摘要校验，未开放自动把归档条目写回文件系统的提取任务。写入目标仍需通过现有文件流和批量任务单独确认。

## 仍需跨端验收

P1 至 P4 的后续项目按 `tasks.md` 逐条核对。普通版 Headless 和 Pro 的工作树已经分开，私有 Pro 目录由普通版忽略的本地链接提供。当前不包含 Rust 独立执行器，不把无页面客户端测试当作关闭全部 Web 页面后的宿主验收。

## 2026-12-26 编码与 PDF 处理

6.7 在当前 `feat/expand-plugin-sdk-platform` 工作树完成。`PluginFileProcessing` 提供有界文本编码检测与解码、PDF 头部和版本诊断、页数统计及受限文本提取。输入超过 4 MiB、未知编码或损坏 PDF 会返回明确错误，宿主不会读取未授权文件或写回原件。`PluginFileProcessingJvmTest` 2 项通过，结果位于 `plugin/build/test-results/jvmTest/TEST-com.folderspan.plugin.PluginFileProcessingJvmTest.xml`。


## 2026-12-26 API 与平台支持矩阵

6.10 补充了 SDK README 和插件文档站文件 API 的中英文处理说明与支持矩阵，覆盖文件流、搜索、元数据、设备目录、分享只读来源、受限 S3、归档、编码和 PDF 处理。文档明确区分真实宿主能力与 Studio/CLI 模拟，不把缺少安全实现的远端来源降级为普通文件网关。

本次文档引用了当前正式 SDK 的 fs.processing.hash、fs.processing.archive.list/read/create、fs.processing.text.detect/decode 和 fs.processing.document.pdf.info/text，并记录 ZIP 8 MiB、展开 16 MiB、128 条、16 层、名称 512 UTF-8 字节及处理输入 4 MiB 限制。未新增路由，沿用现有 tutorial-plugin/api/files 页面，因此无需临时修改页面地图。

验证使用工作树现有 6.5/6.6 JVM XML 结果和 SDK/CLI 契约摘要。当前文档只描述已落正式工作树的能力，未把 6.7–6.9 未完成的媒体转换能力写成可用功能。

## 2026-12-26 6.10 文档验证

补齐 SDK README 与文档站 files API 的中英文文件处理说明和平台支持矩阵，覆盖 local、Web、device、share、network、流、分页搜索、元数据、归档、摘要、编码和 PDF 处理。新增内容只引用当前 SDK 已落正式工作树的 processing API，并明确输入字节、ZIP 预算、撤权、unsupported 和模拟环境限制。

文档测试结果：test:plugin-contract 通过，test:plugin-doc-links 通过。check:i18n 在当前工作树因既有 zh-Hans 插件文档资源检查失败，报错为“缺少插件文档或预览资源 docs/tutorial-plugin”，该失败未由本次 API 页面追加造成，未将其伪报为通过。


## 2026-12-26 受限委托执行

3.2 当前只提供内部受限调用和回执。委托实例仅可读取本次明确选择的文件，插件原有的目录授权不会自动生效。Promise 和定时回调沿用委托范围。子命令、网络、缓存、任务和服务未取得本次委托授权时拒绝访问。`PluginDelegatedCommandTest` 复测 7 项，含目录 A 与 B、伪造身份、重放、撤权和结果不明，报告见工作区 `reports/expand-plugin-sdk-platform-20261227/mcp-restricted-areas.log`。外部 MCP 未注册，主控审批和持久操作记录接入前本项保持未完成。

## 2026-12-26 数据与网络分区

当时将 8.1–8.4、8.7 记为完成。12 月 27 日复核发现正式存储路径不兼容，8.1–8.3 已重开。`storage.sync.*` 兼容映射保留现有账号空间，`storagePartitions.local/cache` 使用插件独立分区，`credentials` 只接受加密 BlobStore，`database.transaction` 以单次 JSON 快照原子提交并限制 128 项。`net.fetch` 继续执行 HTTPS 白名单、重定向复核、响应上限和凭据隔离。`PluginExtendedServicesTest` 覆盖分区隔离、事务、路径不泄露和实时通道明确 `unsupported`。双语存储、网络和授权说明已同步到文档站。

## 2026-12-26 宿主环境信息

7.4 增加 `system.info()` 只读查询。返回宿主版本、平台、运行模式，并对主题、字体和磁盘信息明确返回 `unknown/null`，不暴露账号、路径或设备列表。非空参数和撤销权限均拒绝。`PluginHostContextTest.systemInfoReturnsKnownHostFactsAndExplicitProviderStates` 定向 JVM 测试退出 0。

## 2026-12-26 图片处理

6.8 增加 `fs.processing.image.process`，在内存输入上执行裁剪、缩放、90°倍数旋转、PNG/JPEG/WebP 转换和有界水印。输入和输出上限均为 16 MiB，像素预算为 4e7，水印和质量参数在宿主边界校验，源文件不会被写回。`PluginFileProcessingJvmTest` 4 项通过，覆盖非法格式和预算拒绝。JVM 图形注册表缺少可用编码器时，未把有效图像转换实测伪报为通过。

## 2026-12-26 音视频能力矩阵

6.9 提供 `fs.processing.media.info` 的有界格式识别，`cover`、`screenshot`、`transcode` 在未连接安全编解码器时返回 `unsupported`，播放沿用已有前台手势保护的 `ui.openVideoPreview`。HostApi 已补全权限映射，媒体格式检查限制头部读取和输入大小。`PluginFileProcessingJvmTest` 5 项通过，覆盖 WAV 识别、编解码器缺失和图像头部预算。没有把未连接平台的真实转码伪报为成功。

## 2026-12-26 Headless 能力协商

11.1 在 `FolderSpanHeadless` 与 `FolderSpanHeadlessPublic` 的 bootstrap、登录 host 信息和受保护 platform 路由加入 `pluginCapabilities`。普通版报告 `independentExecution=false` 和明确的 unsupported 列表，Pro 构建按 feature 协商后台租约、无 UI 和资源上限。两仓库 `cargo test --locked --all-targets --quiet` 均通过，普通版 90/93（3 ignored）与公开版 99/101（2 ignored）。

## 2026-12-26 Provider 与服务发现

10.7 增加 `PluginProviderDirectory`，按 Provider kind 列举安装快照、选择唯一默认提供器并通过 RuntimeManager 执行。Provider 选择绑定安装身份、包摘要和授权修订，结果经 JSON 输出边界校验。`validatePluginDependencyGraph` 在仓库加载和提交前拒绝必需服务依赖环，可选依赖不阻断安装。

## 2026-12-26 系统服务与窗口安全契约

SDK 新增 `systemServices`、`navigation.requestClose()`、`pageCloseRequest`、`deepLink` 和 `windowMessage` 的严格输入契约。相机、扫码、照片选择、设备动作、进度和触觉反馈在没有平台安全适配器时统一返回 `unsupported`，不会伪造系统成功。深链和关页请求携带 trusted/canPrevent 标志，窗口消息保留来源和页面身份。SDK 构建和 504 项 SDK 测试通过，真实原生系统面板仍未实测。

## 2026-12-26 跨模块验收状态

SDK `npm test` 504 项通过，CLI 定向扩展测试 9 项通过，插件 `:plugin:compileKotlinJvm` 通过，Headless 普通版与公开版 Rust 测试通过。客户端完整 `:core:jvmTest :app:shared:jvmTest` 已启动并完成编译，但 core 现有 WebRTC 原生测试在本机缺少可用 PeerConnectionFactory，28 项失败，未将 12.1 标记完成。失败集中在 `WebRtcController*`、`WebRtcNativeSession*` 和 `WebRtcIceNative*`，另有一项既有 `NetworkStateTest` 环境失败。未启动远程设备验收。

## 2026-12-26 Headless Pro admission boundary

`FolderSpanHeadless` 与 `FolderSpanHeadlessPublic` 增加 `/api/web-ui/platform/plugins/plan`、`/plan/confirm`、`/run` 和 `/logs` 的受限管理协议模型。计划只接受插件身份、包摘要、命令标识、虚拟选择引用和域名白名单，拒绝目录逃逸与原始本地路径。确认绑定会话主体、摘要和五分钟有效期，提交按主体与 `requestId` 幂等，状态持久写入 `plugin-runs.json`，日志只返回运行 id、状态和固定脱敏消息。普通版所有插件运行路由返回 `unsupported`。

当前 Pro feature 只提供 admission-only 边界，`pluginCapabilities.runnerReady=false`，不会执行插件作者代码，也不会声称已完成独立 QuickJS runner、在线付费租约、后台调度或真实文件产物。两仓库 `cargo test --locked --all-targets` 与 `--features pro` 通过，新增 admission 单元测试 2 项通过。

## 2026-12-26 实时网络与分片上传

8.5 增加受限 `wss://` WebSocket 和 SSE 句柄。每个插件最多两个会话，文本/二进制帧和 SSE 事件均限制 64 KiB，SSE 通过 `Last-Event-ID` 续读。授权修订或插件停止会关闭会话，错误不会自动重放。8.6 增加 `net.upload`，使用 `Content-Range`、单片 8 MiB 上限和可选 `If-Match`，HTTP 412 返回 `conflict`。

`PluginNetworkRealtimeJvmTest` 2 项通过。OAuth 仍由 fail-closed 适配器返回 `unsupported`，未把缺少系统授权回调的实现标记为完成。

## 2026-12-26 工作流持久化

9.4–9.5 增加插件隔离的 `automation` API 和 `PluginWorkflowStore`。规则写入前可预览触发器、条件、命令、接收者和审阅状态，启停与撤销都核对当前授权。持久记录保存修订、最近事件、步骤列表和检查点，事件队列限制因果深度 8、重复键和 128 项并发。`PluginWorkflowStoreTest` 定向 JVM 测试通过。事件真正来源仍由宿主服务调用 `publishPluginEvent`，未把未接入的平台文件监视器伪报为可用。

## 2026-12-26 跨插件受限调用

10.8 将 `commands.invoke` 与 `providers.request` 接到实际 `PluginRuntimeManager`。目标命令必须声明 `plugin` 触发器，Provider 必须匹配声明类型和安装身份，输入输出继续通过扩展载荷边界和 30 秒截止时间校验。调用方权限、目标插件授权和网络权限各自独立，未绑定运行时桥接时返回 `unsupported`。插件编译通过。

## 2026-12-26 Provider 双语说明

10.9 在文档站中英文 events API 资料补充 Provider 生命周期、版本/身份绑定、结果预算、取消和未知写入结果不自动换服务重试的规则，并同步 automation 事件与检查点说明。

## 2026-12-26 Headless 计划审批

11.3 的 Pro admission 管理层完成。`PluginRuns` 持久保存计划摘要、包摘要、命令、selection、网络范围、会话主体和五分钟有效期。确认绑定计划摘要，提交按主体与 requestId 幂等，主体、摘要、确认或过期变化都会拒绝。普通版路由统一返回 `unsupported`。新增 admission 单测 2 项通过。真实作者代码执行仍由后续 Pro runner 提供。

Headless admission 管理路由另增加单次停止与主体撤销。停止同一 runId 幂等，撤销会移除主体计划并把未完成 admission 标为 revoked，普通版仍拒绝所有独立执行路由。两仓库 Rust 测试现为普通版 92/95（3 ignored）、公开版 101/103（2 ignored）。

11.8 的本轮探针生成了两份 `upstream.lock.json`，记录 FolderSpan、开发宿主、公开宿主和私有 Pro 配套提交以及 cargo/SDK/tooling 验证命令。开发宿主 `cargo test --locked --all-targets` 为 93 passed、公开宿主为 102 passed、Pro feature 为 92 passed，`cargo fmt --check` 与 `git diff --check` 通过。私有 Pro 仓库当前是被开发宿主 feature 读取的私有模块仓库，没有独立 Cargo workspace，故以开发宿主的 Pro feature 测试和 admission 协议探针作为对应范围证据。独立 QuickJS runner 仍未开放，能力协商继续报告 `runnerReady=false`。

## 2026-12-26 Studio、文档和摘要同步

SDK、tooling、Studio 和文档站的扩展契约摘要已重新生成并对齐到 `c53d4613…`。文档契约检查覆盖 142 项公开操作和 292 个中英文页面，SDK 504/504、tooling 80/80、Studio 全量 2140 项（2123 passed、17 skipped）通过。Studio 定向回归覆盖旧数据升级失败回滚、旧标签页阻塞、开发包升级中断、版本/签名拒绝、权限撤销、真实文件任务和匹配制品恢复。文档链接与契约检查均通过。

## 2026-12-26 分片上传与 OAuth

8.6 增加 `net.upload` 的 Content-Range/If-Match 分片上传，单片 8 MiB，ETag 冲突返回 `conflict`，撤权和取消不会覆盖新对象。OAuth 增加短期 state、HTTPS 回调、插件身份和一次消费校验，返回不含令牌的 opaque account reference。第三方令牌交换仍由宿主凭据适配器负责，不把授权码或令牌落入插件存储。定向网络 JVM 测试与插件编译通过。

## 2026-12-26 追加网络、工作流与跨插件验证

SDK 504 项测试继续通过，CLI 扩展定向测试 6 项通过，插件编译和 `PluginWorkflowStoreTest`、`PluginOAuthServiceTest`、`PluginNetworkRealtimeJvmTest` 定向 JVM 测试通过。跨插件桥接已绑定 App 的 RuntimeManager，命令和 Provider 调用分别复验目标触发器、Provider kind、安装身份、授权修订、截止时间和 JSON 输出边界。OAuth state 只在短期内有效且一次消费，返回 opaque account reference，不保存第三方令牌。

## 2026-12-26 工具与 Studio 回归

Plugin Studio `npm test` 2140 项通过，其中 17 项跳过。Plugin tooling `npm test` 80 项通过。SDK `npm test` 504 项通过。文档站 `test:plugin-contract` 与 `test:plugin-doc-links` 通过。

## 2026-12-26 事件传输与页面焦点回归

`PluginRuntimeManager.publishPluginEvent` 现在将授权范围内的生命周期和文件事件通过 `pluginEvent` envelope 送入插件监听器。文件事件按目录规则和 `files.watch` 过滤，动态 watch 与 `events` 监听合并为每插件一次投递，并只附带不透明的 `watchIds`。插件安装、升级、启停和权限变化沿用已有仓库状态监视器。页面打开、关闭、隐藏和恢复分别产生 `page.shown`、`page.destroyed`、`page.hidden`、`page.restored`。

验证：`:plugin:compileKotlinJvm`、`:app:shared:compileKotlinJvm` 退出 0。`PluginAutomationTest` 与 `PluginProviderDirectoryTest` 按具体类运行通过。通配 `*PluginAutomationTest*` 会额外选中既有的顶层 Kotlin 测试类 `PluginAutomationTestKt`，在 JUnit 初始化阶段失败，未将该环境筛选失败计入功能测试结果。

## 2026-12-26 窗口、系统服务、事件与 Provider 增量

4.4 的 Android document flags、桌面窗口复用、Web 原标签页文件命令和应用入口回归已通过。`PluginApplicationEntryTest`、`PluginLazyWindowReuseTest` 与 `PluginExtensionPermissionUiTest` 定向共享界面测试退出 0。`PluginWindowRequestUiTest` 在本机 Skiko Compose 环境出现一次超时，未把该单项计入通过。

系统服务增加了可选的 `PluginSystemServiceAdapter`。进度通知支持最多三个受限按钮，点击会回到插件的 `notificationClick` 入站事件，过期窗口会被 owner 校验拒绝。Android 提供震动反馈、拍照/照片选择和可发现扫码 Intent 的系统面板交接，iOS 提供冲击/通知反馈，其他平台保持 `unsupported`。扫码结果回收和真实设备验收仍未完成。Android 编译本轮因本机缺少 Android SDK 未执行。

文件监视增加了受限 `PluginFileWatchService`，支持 opaque endpoint/path、递归匹配、事件白名单、每插件 16 个注册、撤权清理和 `watchId`/`subscriptionId` 回执。`PluginRuntimeManager.publishPluginEvent` 复用全局 128 项队列、重复键和因果深度限制，并只发送获批目录内的事件。事件真实来源仍需各平台文件监视器接入。

Provider 目录增加 `providers.list`、`providers.invoke` 和分页快照，绑定插件安装身份、版本和授权修订，结果限制 64 KiB/深度并拒绝路径、凭据和脚本字段。FileSystemProvider 的动态来源及各专业 Provider 的真实宿主连接仍未完成。
动态来源现在有独立 `connectionId`/`sourceId` 注册、撤销、版本和安装身份核对，并提供 `PluginProviderDynamicGateway` 注入点。未注入平台网关时动态操作仍返回 `unsupported`，不会回退到本地路径。

共享客户端现在注入 `PluginProviderHostBridge`，FileSystemProvider 的 roots 之外的 list、stat、readRange、copy、move、create、rename 和 delete 会复用 `PluginFileApi` 的现有目录授权、安装身份和撤权检查。无法提供原子语义的 beginWrite、space、sync 及其他专业 Provider 操作继续返回 `unsupported`，动态来源仍要求平台专用 adapter。

本轮又增加 `providers.operation(kind, operation, payload)` 和 `PluginProviderHostAdapter`。宿主可按 FileSystem、Thumbnail、Search、Media、TextDocument、Archive、Share、Download、SyncRule、Authentication、AI 的受限操作集接入真实来源。请求会递归限制 JSON 大小与深度，并拒绝本机路径、私有路径、令牌、密钥和凭据字段。未注入安全适配器时保持 `unsupported`。SDK 504/504、tooling 80/80、`PluginProviderDirectoryTest` 通过，双语文档和契约链接检查通过。

调度器按 `pluginRuntimePlatform()` 选择桌面、移动或浏览器能力，周期闹钟恢复时只推进一次，双语事件文档已说明后台不保活边界。Plugin SDK 504/504、tooling 80/80、插件定向监视/Provider/系统服务测试和 Headless 普通版 92/95、公开版 101/103 均通过。

## 2026-12-26 生命周期事件与 Pro admission 增量

页面事件现在使用独立 `pluginEvent` 入站信封，避免把 `page.hidden`、`page.restored` 和文件事件当作命令类型处理。页面打开、销毁、窗口失焦/恢复会发出对应生命周期事件，插件安装、升级、启停和权限变更由运行时快照监视器发出脱敏事件。应用运行时发出 `app.started`、`app.resumed` 和 `app.background`。撤权和运行时关闭优先于事件投递，过期实例不会继续接收事件。`PluginAutomationTest`、`PluginFileWatchServiceTest` 和 `PluginProviderDirectoryTest` 定向测试通过。

Headless admission 增加执行资源限制、持久进度、检查点和更新时间。每个主体最多两个活动 admission，超过后返回 `resource_exhausted`。重启会把 `accepted`、`queued`、`running` 转为 `needs_recheck`，停止、撤销和待核对状态拒绝继续写入。新增 progress/checkpoint 路由，日志只返回脱敏状态、进度和检查点存在标记。开发宿主 93 passed、公开宿主 102 passed、Pro feature 92 passed。`runnerReady` 仍为 false，真实 QuickJS 作者代码执行、付费租约和真实产物仍未完成。

## 2026-12-26 事件来源、页面信号与 Provider 安全边界回归
客户端新增 `PluginHostEventBridge`，从现有任务、设备、网络状态和同步变化通知生成受限的任务、下载、设备、网络与同步事件，使用单调序列并复用插件授权过滤。运行时停止或关闭时清理文件监听注册。页面信号增加深链、窗口消息和关闭请求的长度、控制字符与 JSON 大小校验，顶层页面关闭前先发送不可阻止的关闭请求。桌面共享模块编译通过，插件页面信号、文件监听、Provider、扩展系统服务定向测试通过。

FileSystemProvider 的 `create` 只允许宿主以缺失目标方式原子创建，拒绝回退覆盖。Provider 的 source、connection 和 account 标识必须是不透明字符串，路径和控制字符会被拒绝。动态来源、真实独立连接及专业 Provider 平台适配仍未完成，相关操作继续返回 `unsupported`。本机 `PluginWindowRequestUiTest` 有一次 Skiko Compose 等待超时，未计入通过；Android/iOS 真实系统面板、相机、扫码、照片选择、触觉和窗口拦截仍未实测。

Headless admission 又增加了受限执行完成回执和按插件禁用状态。完成回执仅保存有限结果摘要，拒绝路径、令牌、凭据和正文，重复回执保持幂等。禁用状态按管理主体与插件身份持久化，并在新的计划预览前拒绝。普通 Headless 和 HeadlessPublic 分别通过 `cargo fmt --check` 与 `cargo test --locked --all-targets`，其中公开版保留原有下载服务。该增量仍不声称 QuickJS 作者代码已执行，也没有把 admission 伪装成真实产物。

宿主事件桥接增加本机根目录挂载、卸载和低空间事件，载荷只使用 `local-root-N` 不透明挂载标识和容量数值。文件监听队列保持 128 项上限，重复事件合并，溢出设置 `rescanRequired`。宿主在没有原生 watcher 时按获批目录轮询 `fs.list`，递归目录最多 16 层且每轮最多 2048 项，检测创建、删除和修改后再走同一授权过滤。平台原生移动/改名来源、跨平台真实挂载通知和全平台重扫验收仍待完成。

同步事件桥接根据现有任务元数据发出 `sync.started`、`sync.completed`、`sync.failed` 和 `sync.conflict`，同步配置变化仍通过 `SyncSnapshotChangeNotifier` 投递。重复事件继续经过统一自动化队列去重和因果深度限制。

应用进入后台后事件桥接暂停轮询和宿主来源访问，仅保留应用生命周期信号；恢复前台后继续扫描。插件停用、卸载、撤权和运行时关闭都会清理 watch 队列和文件快照。

文件监听注册记录最近活动时间，运行时每轮回收超过 30 分钟无活动的注册，并覆盖队列和快照清理。相关单元测试验证空闲回收不会留下待投递状态。

## 2026-12-26 末轮宿主、Provider 与 Pro 边界

宿主系统服务桥接新增已认证设备的 `connect`、`disconnect` 和 `status` 动作。没有设备会话、身份变化或未知动作时分别返回 `not_connected` 或 `unsupported`。`PluginRuntimeManager.invokeUiTarget` 在页面、命令和 Provider 目标派发前重新核对安装身份、授权修订和载荷上限，撤权后的调用返回 `cancelled`。相关插件与共享界面定向 JVM 测试退出 0。真实设备动作、Android/iOS 实机和系统面板回执仍未验收。

Provider 目录新增按类型的请求形状校验和 `connection.supports(operation)` 能力映射。请求侧拒绝本机路径、凭据、脚本及越界分页参数，缺少动态平台网关时保持 `unsupported`，不回退到本地路径。`PluginProviderConnectionsTest` 与 `PluginProviderDirectoryTest` 定向 JVM 测试退出 0。批量传输、双向同步及各专业 Provider 的真实平台适配仍未完成。

Headless 普通版和公开版增加 `runner_capabilities` 与在线租约检查路由，明确 `runnerReady=false`、`schedulerReady=false` 和 `execution=admission-only`。没有独立租约验证器时以 `503 unsupported` 失败关闭。两仓库 Pro feature 测试分别为 94 passed、3 ignored 和 123 passed、3 ignored，未声称 QuickJS、独立调度器、在线付费租约或真实文件产物已可用。

## 2026-12-26 扩展批处理与可注入执行边界

文件管理器扩展新增受限可见区批处理器，覆盖 `file.badges`、`file.columns`、`file.thumbnail`、`file.views`、`file.filters` 和 `file.sorters`。每次最多 64 个对象，响应预算 64 KiB、500 ms，并在派发前复核授权、安装代次和对象 revision。重复索引、越界字段、路径、令牌、凭据和脚本均拒绝，迟到结果丢弃并返回超时。`PluginFileExtensionBatchTest` 通过。真实文件列表 UI 的角标、列、缩略图和排序渲染仍需宿主界面接线。

SDK 新增 FileSystem、Thumbnail、Search、Media、TextDocument、Archive、Share、Download、SyncRule、Authentication 和 AI 的 typed Provider contracts。二进制写入在宿主边界编码为 base64，Provider 缺失安全网关时仍返回 `unsupported`。SDK `npm run build` 与 `npm test` 均通过，测试数为 506/506。插件 JVM 定向回归覆盖 Provider 连接、请求形状、内存网关事务和文件扩展批处理，退出码为 0。

内存 FileSystemProvider 网关现在同时接受 typed `ProviderFileRef` 对象和受限字符串引用，复制、移动和目标目录均按虚拟路径解析，不读取本机路径。新增 typed 引用回归后 `PluginProviderMemoryGatewayTest` 定向测试通过。

Headless 与 HeadlessPublic 暴露可注入的 `PluginExecutionBackend` seam，包括独立租约验证器、调度器和 runner。执行前重新构造受限请求并先验租约，结果仍经过脱敏完成校验，回执可包含私有 runner 调度票据。默认宿主不注入 backend，继续报告 `runnerReady=false` 和 `admission-only`。内存 fake backend 定向测试各通过 1 项，真实 QuickJS、在线租约服务和文件产物仍未接入。

文档站 `check:plugin-contract -- --write` 已按当前 SDK 更新双语参考摘要并通过。Studio `prepare:sdk` 仍因仓库内固定浏览器运行时的 provenance/registry 与当前 SDK 不匹配而失败，未修改压缩包或其校验记录，也未把 Studio 全量测试伪报为通过。

完整 `:plugin:jvmTest` 运行到 603 项时有 92 项失败，主要来自既有 QuickJS/图形集成、在线运行时超时和旧宿主资源导出差异。新增 Provider 与文件扩展相关定向测试均通过，因此未将完整插件回归标记为通过。

追查后修正了插件宿主模块桥接只导出旧 API 的根因。`PLUGIN_MODULE` 和 Web host bridge 现在同步导出 `storagePartitions`、`credentials`、`database`、`systemServices`、`oauth`、`automation`、`extensions` 和 `providers`。`PluginEngineTest`、`PluginOnlineRuntimeJvmTest`、`PluginExtensionRuntimeJvmTest`、`PluginFileAccessTest` 与 `PluginDelegatedCommandTest` 的定向回归均通过，清除了原先由 `storagePartitions` 缺失导致的批量失败。

## 2026-12-26 Pro seam 边界复核

`PluginExecutionBackend` 暴露独立租约验证器、调度器和 runner 接口。`check_lease_with_backend` 在执行前核对绑定不透明主体的请求。回归测试确认租约拒绝时不会调度、调度器故障时不会调用 runner，runner 返回包含私有路径的结果时会拒绝且不收尾任务。Headless Pro feature 测试通过 96 项、忽略 3 项。HeadlessPublic Pro feature 测试通过 125 项、忽略 3 项。默认 HTTP 租约路由仍返回 `503 unsupported`，生产 QuickJS runner、付费租约服务和文件产物适配器均未接入。

## 2026-12-26 事件标识与 7.x 系统服务边界修复

`PluginRuntimeManager.publishPluginEvent` 不再用载荷内容推导去重键，而是为每次宿主事件生成单调事件标识。相同文件内容的连续变化不会被错误丢弃，显式重放同一 `eventId` 仍会被拒绝。插件生命周期、导航、国际化、Canvas、Showcase 图形和文件工作流回归由此前多项失败收敛，定向集合 14 项中 13 项通过。完整 `:plugin:jvmTest` 为 606 项中 605 通过、8 跳过，唯一失败是 `DevelopmentPluginEngineTest.defaultFactoryPublishesMainOwnedFramesQueuesInputAndReleasesPrivateOwner` 在保留主线程帧时触发 `cleanup_pending`，属于现有物理图形资源清理约束，未将其伪报为通过。

7.x 增量增加设备动作闭集校验，仅允许已认证设备的 `connect`、`disconnect` 和 `status`，媒体系统回执仅允许 `handedOff`、`cancelled`、`unsupported`，拒绝路径和内容字段。Android 照片选择的 `max` 被限制在 1–128，`photos` 权限与扩展契约一致，并新增 `device.changed`、`device.role.changed` 事件。`PluginExtendedServicesTest`、`PluginSystemServiceHostBridgeTest`、SDK 507/507 和 tooling 80/80 通过。Android/iOS 实机系统面板、拍照、扫码和照片选择仍未验收。

## 2026-12-26 契约摘要与客户端回归记录

CLI 的 `extensionContractDigest` 已更新为当前 SDK 生成摘要 `2acf2b46e6bfcec3bb9c41c0d3cf01e54d89419cb2c40f3b5da8a7d151505675`，修复 `generateWidgetFixtures` 因 SDK/CLI 契约不一致而无法进入测试阶段的问题。SDK 构建与 507 项测试、tooling 80 项测试通过，文档站 `test:plugin-contract` 与 `test:plugin-doc-links` 通过，`openspec validate expand-plugin-sdk-platform --strict` 通过。

v2.1 客户端本地 `:core:jvmTest :app:shared:jvmTest` 未全绿。Core 2646 项中 28 项失败，主要是当前无头 Linux 环境缺少 WebRTC native peer、网络状态初始化和相关图形运行条件。单独运行 `:app:shared:jvmTest` 为 3 项失败，分别是 AWT headless、插件语言注入环境和 UI 语义等待。上述环境失败未被计入插件 SDK 功能通过数。

公开版工作树也完成了同范围复验。`FolderSpanPublic/:core:jvmTest` 为 2643 项中 28 项失败，失败族同样集中在 WebRTC native peer 和无头网络环境，`FolderSpanPublic/:app:shared:jvmTest` 为 602 项中 1 项失败，属于 AWT headless 剪贴板测试。公开版源码可编译，12.1 继续保持未勾选，因为该任务要求两端全量进程退出且回归全绿。

12.2 的桌面与 Web 预览构建已开始实跑。JS/Wasm 之前先暴露了 `PluginFileWatchService` 在 JS 平台使用 JVM `removeIf` 的编译错误，已改为多平台集合删除写法。随后 JS Web 编译通过，生产 Webpack 阶段在本机内存预算下分别触发 Kotlin 编译堆和 Node Worker 堆不足。桌面、Wasm、Android、iOS 的完整预览矩阵仍未形成可验收制品，未将该项标记完成。

修复后 `:plugin:compileKotlinJs :app:shared:compileKotlinJs` 退出 0，证明插件和共享客户端的 JS 源码已跨平台编译。完整 Webpack 仍受本机内存限制，未将源码编译当作最终 Web 制品验收。

桌面任务已生成 `app/desktopApp/build/libs/desktopApp.jar` 和 2.1.0 配套构建临时资料，但本机任务调用在外部等待上限内未返回完整打包报告，未把该 JAR 当作完成 12.2 的最终制品证据。

仍未完成的项目保持未勾选，包括所有平台原子批量改名/删除、真实文件列表扩展渲染、动态 Provider 的真实平台网关、独立 Pro QuickJS runner、在线付费租约、后台调度、真实文件产物及 Android/iOS/Web/桌面完整预览制品矩阵。内存网关、`unsupported`、admission-only 和 fake backend 仅作为安全边界与契约验证，未作为这些项目的完成证据。

文档站 `scripts/plugin-contract-reference.json`、Studio `scripts/extension-reference.json` 和 `public/sdk/metadata.json` 已同步到同一 SDK/CLI 契约摘要，并通过文档锁定检查。Studio 的 `prepare:sdk` 仍受仓库固定浏览器运行时压缩包 provenance/registry 不匹配阻塞，未修改该制品、签名或校验记录。

最终定向插件回归共 26 项全部通过，覆盖 `PluginAutomationTest`、`PluginExtendedServicesTest`、`PluginFileExtensionBatchTest`、Provider 连接/目录/内存网关测试。上述结果基于 `feat/expand-plugin-sdk-platform` 工作树的未提交源码。

## 2026-12-26 页面与文件列表宿主接线增量

页面信号、窗口关闭、首页组件、状态栏入口和设备卡片动作已接入共享客户端。应用入口会把受限参数交给命令，并在派发前重新核对安装身份、授权代次和命令输入类型。Web 文件窗口关闭时同步清理虚拟文件会话。`PluginSystemServiceHostBridgeTest`、`PluginApplicationEntryTest` 和 `PluginExtensionPermissionUiTest` 定向共享测试通过，插件 `PluginRuntimeTest` 与系统服务定向测试通过。

7.1 的任务项已按上述契约测试和宿主接线证据标记完成。`PluginTarget.applicationTrigger` 现在覆盖 `sidebar.views`、`home.widgets`、`statusBar.items`、`devices.actions`、`share.targets` 和 `search.providers`，未接入具体宿主表面的入口仍保留 `unsupported` 语义。

分享页现在会在已有安全分享面板中展示声明了 `share.targets` 且拥有 `share` 权限的插件入口，传入受限的当前文件引用。分享目标缺少安全面板时仍返回 `unsupported`。本轮尚未接入全局 `search.providers`，后续接入情况见下文“全局搜索结果宿主增量”。

本轮结束时任务清单为 66/82。其余 16 项仍对应原子批量写入保护、真实 Provider 平台网关、跨平台实机系统能力、独立 Pro runner/租约和完整预览制品矩阵，均未用内存 fake、`unsupported` 或源码编译结果冒充完成。

文件列表现在对可见区最多 64 项按签名目标批量请求六类扩展点。结果按 revision、授权、超时和字段预算校验，`file.filters` 支持布尔投影，`file.sorters` 使用稳定排序，缺少值保留原序，角标、列、缩略图、视图等暂以受限文本回退显示。共享模块编译和 `PluginFileExtensionHostTest` 通过。真实位图缩略图渲染、系统级全局搜索源和分享目标仍未完成实机验收。

7.2 已按可见区批处理、失效 revision、稳定排序、筛选回退和六类扩展点的宿主测试证据标记完成。缩略图与自定义视图在当前宿主使用受限文本回退，这是声明的安全降级路径。

双语配置指南已补充 `sidebar.views`、`home.widgets`、`statusBar.items`、`devices.actions`、`search.providers`、`share.targets` 以及六类文件列表扩展的批量、预算和安全回退约束。文档摘要重新生成后，文档契约和链接检查再次通过。

## 2026-12-26 全局搜索结果宿主增量

共享客户端新增受限全局插件搜索面板。首页只有在当前授权快照存在 `search.providers` 目标时显示搜索入口，查询长度限制为 256 字节，每个 Provider 请求最多 64 条结果，并支持经过边界校验的 `nextCursor` 分页。结果只接受经 RuntimeManager 校验后的有限 JSON 项，并从 `title`、`name`、`label` 或 `path` 生成脱敏展示文本，不显示令牌、凭据或本机路径字段。旧授权、撤权和 Provider 失败沿用运行时拒绝，不会使用缓存结果替代当前请求。

分享页的 `share.targets` 调用现在消费 Provider 回执，在现有分享窗口显示状态，并继续复用一次性文件选择和授权边界。`PluginGlobalSearchTest` 的四项结果边界测试通过，`PluginApplicationEntryTest`、`PluginSystemServiceHostBridgeTest` 定向共享 JVM 测试及源码编译退出 0。搜索结果的真实第三方 Provider、移动系统窗口和完整跨平台支持矩阵仍待实机验收，7.3 暂不标记完成。

## 2026-12-26 无插件边界回归

文件列表扩展的宿主投影和语言查询已抽到普通版可编译的窄接口，Provider/媒体/系统服务实现继续只存在插件构建源集。`-PincludeProMain=false -PincludePlugin=false :app:shared:compileKotlinJvm` 重新退出 0，普通版保留 `NoPluginIntegration` 并排除插件实现。插件构建的 `PluginGlobalSearchTest`、`PluginProviderFileApiGatewayTest`、`PluginFileExtensionHostTest` 和 `PluginApplicationEntryTest` 定向集合也退出 0。

## 2026-12-26 签名 Provider 运行时适配

本轮验证时，`PluginProviderServiceRegistry`为 Thumbnail、Search、Media、TextDocument、Archive、Share、Download、SyncRule、Authentication 和 AI Provider 注册适配入口。当时的运行时适配器只开放 Thumbnail、Search、Media、TextDocument 和 Archive 的无副作用读取操作，按 `providerPluginId`/`providerId` 选择已安装实现，缺少选择时只使用用户设置的默认 Provider，调用前复核安装、包摘要和授权代次，并剥离路由字段后把 JSON 交给目标 Provider。Share、Download、SyncRule、Authentication 和 AI 的副作用操作继续要求专用平台适配器并返回 `unsupported`。结果仍经过 Provider 输出边界校验，FileSystemProvider 继续走独立连接网关。Provider registry 4 项和 directory 6 项定向测试通过，并用签名测试包完成一次真实 Provider 请求回执。

## 2026-12-26 动态来源与原生媒体增量

`PluginProviderFileApiGateway` 已接入共享客户端的默认 Provider 桥接。动态连接必须同时匹配插件、Provider、安装、connectionId、sourceId 和可选 revision，只接受 `device`、`share`、`network` 虚拟 endpoint，并复用 `PluginFileApi` 的目录授权、撤权和远端复制导出。已支持 list、stat/details、readRange、create、rename、delete、copy、move。无法保证安全事务语义的 beginWrite、space、sync 继续返回 `unsupported`，不回退本机路径。`PluginProviderFileApiGatewayTest` 2 项以及与 `PluginSystemServiceHostBridgeTest` 合并的共享 JVM 定向测试退出 0。

iOS 的 `PluginNativeMedia` 现在会在前台存在安全 presenter 且系统相机或照片源可用时打开 `UIImagePickerController`。打开面板只返回 `handedOff`，找不到 presenter 或系统源时返回 `unsupported`，不会伪造照片文件、扫码内容或送达结果。Android 继续只交接系统 Intent，并按现有契约返回 `handedOff`/`unsupported`。iOS Info.plist 及中英文权限说明已同步为插件系统面板用途。当前没有 ActivityResult 回收链，扫码结果、选择结果和真实 Android/iOS 设备验收仍未完成。

`search.providers` 已接入首页搜索面板，7.3 仍待真实第三方 Provider 与跨平台验收。设备状态订阅现在发送结构化 `device.changed` 与 `device.role.changed`，包含不透明 deviceId、connected、role、source 和 sequence。实机断线、换身份及跨平台系统面板仍待验收。

## 2026-12-27 本轮集成与设备复核

私有 SDK `plugin/sdk` 的 `npm test` 为 507 项通过，tooling 的 `npm test` 为 80 项通过，`npm run prepack` 退出 0。Studio 单测为 2140 项通过，`npm run build` 退出 0。Chromium UI 浏览器专项、响应式专项和 324 组边界检查退出 0。响应式脚本在本地 Agent 知识服务返回 409 时保留布局证据并记录不可用依赖，服务可用时仍执行聊天输入区避让检查。默认 Chromium/Firefox 浏览器矩阵在外部等待上限内未返回完整报告，因此不作为完整跨浏览器证据。

本地 Android 真机 `1a094bab`（Redmi K30 Pro，Android 12）已确认在线并启动既有 `com.folderspan`，进入本地文件管理。包含本次改动的 2.1.0 APK 构建因离线 QuickJS 归档 `04be246001599f5995fa2f2d8c91a0f198d3f34c.tar.gz` 缺失退出 1，未安装旧制品替代，日志为 `/tmp/expand-plugin-android-build.log`。

客户端和公开版 `:core:jvmTest :app:shared:jvmTest` 全量集成命令均未形成全绿结果。当前 Linux 无头环境的 WebRTC `PeerConnectionFactory`、网络状态初始化和 AWT 条件导致测试失败或等待超时，日志为 `/tmp/expand-plugin-sdk-client-jvm.log` 与 `/tmp/expand-plugin-public-jvm.log`。因此 12.1、12.2 以及依赖真实 Pro runner、付费租约和全平台制品的任务继续保持未勾选。

本轮补充了 Pro 打包门槛。`FolderSpanHeadless` 与 `FolderSpanHeadlessPublic` 只有在 `runnerReady=true` 时才报告独立执行和并发额度。`FolderSpanHeadlessPro/tools/verify_runner.py` 要求 QuickJS、签名加密包、资源限制、checkpoint、lease、ABI v1 和 `create_plugin_execution_backend` 入口，当前私有仓库缺少 `runner-manifest.json` 时以退出码 2 拒绝 admission-only 包。Guard 单元测试 5 项通过，普通版、Public 和 Pro feature Rust 测试通过。

补齐 QuickJS 的三份已锁定离线归档后，含本次改动的 Android 2.1.0 debug APK 构建成功，制品为 `app/androidApp/build/outputs/apk/debug/androidApp-arm64-v8a-debug.apk`，构建日志为 `/tmp/expand-plugin-android-build-bg2.log`。设备已有不同签名的 `com.folderspan`，覆盖安装被 Android 拒绝，等待用户决定是否卸载旧版后安装当前制品。未把旧版启动结果计入当前源码制品验收。

用户明确授权卸载旧版后，已卸载旧签名并安装当前 arm64 APK。设备 `1a094bab` 的 `com.folderspan` 报告 `versionName=2.1.0`、`targetSdk=37`，启动 Activity 为 `DynamicLauncherAlias`。真实 UI 进入欢迎页后点击“仅使用本地功能”进入主界面，显示“登录”“工具箱”“书签”和联网解锁提示。该项证明当前源码 APK 可在本地 Android 12 真机启动，插件专项和系统面板仍需继续走对应入口验收。

Studio 现提供 `public` 与 `pro` 两种隔离模拟目标。普通目标拒绝后台计算，切换目标会清除授权和任务，`runtime.getInfo` 与 `runtime.query` 返回目标身份。目标专项测试 19 项、`npm test -- --test-concurrency=3` 2141 项和类型检查均通过，Studio 5.2 已标记完成。模拟目标仍不等同于真实 Pro 配对，5.3 和 6.x 保持未完成。

10.3 增加了批次来源引用校验和同步 checkpoint 形状校验。重复源、源目录内目标、来源身份变化、版本变化、非法方向、路径逃逸和超量完成项均在宿主边界拒绝。当前平台网关没有安全事务和版本化同步能力时仍返回 `unsupported`，没有把安全校验层误报为真实同步执行。Provider 定向测试退出 0，日志为 `/tmp/expand-plugin-provider-sync-tests.log`。

Studio Firefox 完整浏览器矩阵退出 0，覆盖协议、工程编辑、文件拖拽、资源、Wasm 构建、签名包、触摸模拟、宽度断点和运行时资源检查。Firefox 响应式矩阵和 324 组边界检查也退出 0。读屏设备验收仍未完成，因此 Studio 6.1 继续保持未勾选。

## 2026-12-27 本机受保护分区和独立宿主复核

本机 Fedora，工作区 `worktrees/expand-plugin-sdk-platform` 下的 `feat/expand-plugin-sdk-platform`，客户端 `3165a7203`、插件 `79baab2`、开发宿主 `448f077`、公开宿主 `7e62a2b`、Pro `a3113b4`，均含当前改动。以下日志相对于工作区 `reports/expand-plugin-sdk-platform-20261227/`。无提交或发布。

- 8.2、8.3 的 `:plugin:jvmTest` 定向测试结束码 0，7 类 44 项，见 `device-storage-2.log` 和 `storage-tests/`。正式包安装、更新、重启读取、设备密钥不可用、跨插件和接收方拒绝、引用轮换、注销授权、重定向与回显、卸载后的引用失效均有断言。数据库事务、分页、版本冲突、配额、写入索引时注入中断、账户切换和分区清除复读均通过。iOS 27.2 模拟器上用 2.1.0 预览应用实际打开插件详情中的“管理本机分区”，核对空分区禁用清除。清除后的内容以 JVM 断言为证。
- 11.2、11.4 使用 Rust 1.89 和当前 SDK。私有运行器 20 项测试及打包门禁通过。两个宿主分别运行 `cargo test --locked --offline --all-targets` 和 `cargo clippy --locked --offline --all-targets -- -D warnings`，普通版和 `--features pro` 均退出 0。定向 `host-tests.log` 另核对同名竞争、目录替换、链接拒绝、审批边界、已产生副作用不重发、纯计算恢复与损坏记录隔离。
- `headless-protocol/protocol-pro.json` 记录真实原生 Pro 和 Chromium 的 21 项协议验收，`protocol-normal.json` 记录普通版 2 项。关页后独立文件和定时各一次，核对实际文件、冷启动和强制中断后的重启、结果、签名证明、停止、禁用、撤销和另一管理密钥隔离。此轮使用 `--protocol-web`，配套 JS 与 Wasm 页面的审批验收另列 11.7。许可使用独立回环签发服务和测试身份，未连接生产购买账号。

## 2026-12-27 独立运行许可与原生宿主复测

在本机 Fedora 的 `worktrees/expand-plugin-sdk-platform` 内，`feat/expand-plugin-sdk-platform` 工作树包含未提交修改。以下证据均相对工作区根目录 `reports/expand-plugin-sdk-platform-20261227/`。

- 11.5 在 `FolderSpanHeadlessPro`（`a3113b4`）使用 `cargo +1.89.0 test --locked --offline --manifest-path runner-tests/Cargo.toml`。`FolderSpanHeadlessPro-pro-test-3.log` 共 14 项账号、许可和边界测试及 8 项独立运行测试通过。测试用本地临时许可服务，核对浏览器会话不可替代独立凭据，同账号、设备与产物的实例共用许可，退出、切号、退款、断网和文件撤权时两份持有者都在五秒内失效。更换凭据后即使账号和设备不变也需重新审批。未调用生产账号和购买服务，受保护的购买凭据只在 Linux 支持。
- `FolderSpanHeadless`（`448f077`）、`FolderSpanHeadlessPublic`（`7e62a2b`）启用 Pro 的 `cargo +1.89.0 test --locked --offline --all-targets --features pro` 和对应 `clippy -- -D warnings` 退出 0，测试分别通过 113 项和 143 项，各有 3 项原有忽略。日志文件名以仓库名开头，后接 `-pro-test-3.log` 与 `-pro-clippy-3.log`。
- 在 `FolderSpanHeadlessPro` 运行 `node tools/probe_plugin_execution.mjs --pro "$R/hosts/pro-latest" --normal "$R/hosts/normal" --protocol-web ../FolderSpan/app/webApp/build/dist/js/developmentExecutable --reports "$R/host-latest-protocol"` 退出 0。`host-latest-protocol/protocol-pro.json` 通过 21 项，含独立账号缺失、旧客户端、第二管理主体、重连、停止、禁用、撤销、重启恢复与副作用不明禁止回放。`protocol-normal.json` 通过 2 项。协议结果与通过浏览器实际点击审批的证据分别记录。

## 2026-12-27 文件来源、批量传输与双向同步

本机 Fedora，`worktrees/expand-plugin-sdk-platform/FolderSpan` 与其 `plugin` 子模块，分支 `feat/expand-plugin-sdk-platform`，分别基于 `3165a7203`、`79baab2` 且均带未提交修改。`R` 指向 `reports/expand-plugin-sdk-platform-20261227`。

- `./gradlew --no-daemon -PreleaseVersion=2.1.0 -PincludeProMain=true :plugin:jvmTest` 在含 `--continue` 的联测中通过。`$R/private-2-results.json` 记录 642 项，8 项跳过、0 失败。该轮应用层编译遇到并发添加的资源尚未生成，整条命令退出 1，不计作 12.1 通过。网关专项的独立验证退出 0，见 `$R/provider-gateway/provider-gateway-jvm.log`。
- `./gradlew --no-daemon :plugin:jsBrowserTest` 的虚拟文件、分块和目录用例在 ChromeHeadless 161 通过 15 项，无跳过。日志与 XML 在 `$R/provider-gateway/provider-tab-web.log` 和 `plugin/tab-jsBrowserTest/`。浏览器签名包通过真实文件选择、取消、读入 73 字节、同步、分段写入与同名拒绝，见 `$R/web-examples/js-vfs2/`。浏览器菜单的引擎替身测试不替代三例实测。
- 10.2 覆盖事务写入、完整关闭、中止、空间、来源版本变化、只读降权、路径逃逸、断连和部分成功回执。Linux JVM 仅在可独占提交时开放新建和复制，改名、移动和删除返回 `unsupported`。Web 在内存目录原子校验身份后支持单项改名、删除与批量移动。该轮记录时批量改名和批量删除仍只预演，批量改名已在 2026-12-29 的 5.9 复核中开放安全提交，批量删除仍只预演。
- 10.3 覆盖两个根双向补入、单批部分冲突、不重复提交、重启核对、篡改检查点、同一根或嵌套根拒绝、来源消失或离线不删除。仅同步两个直接层级的文件，每次最多 32 个，每个最多 1 MiB。Web 临时根不跨标签页或关页保留。

## 2026-12-29 12.1 完成复核

私有客户端在 JDK 21、Fedora 本机、`feat/expand-plugin-sdk-platform` 工作树使用 `./gradlew --no-daemon --offline --max-workers=1 --no-parallel --no-configuration-cache --console=plain -Pkotlin.compiler.execution.strategy=in-process -Pkotlin.incremental=false -PreleaseVersion=2.1.0 -PincludeProMain=true :core:jvmTest :app:shared:jvmTest --continue`，退出码 0，日志为 `reports/expand-plugin-sdk-platform-20261227/private-full-graphics-fix.log`。其中图形组合在受限的 1 秒图形切片上完成真实图表与 Canvas 回归，修复了慢设备首帧被 250ms 通用切片预算打断的问题。

公开版完整 `:core:jvmTest :app:shared:jvmTest --continue` 仍以 `public-full-6.log` 退出 0。私有 `:plugin:jvmTest` 的图形与图表定向回归使用 `plugin-graphics-budget-final.log` 退出 0。SDK npm 507 项、CLI 80 项、Studio 2141 项以及文档和协议检查均有独立成功报告。私有 Pro 与无插件构建内容比较沿用 `private-full-6.log`、`public-full-6.log` 的制品清单，未发现私有插件实现进入普通构建。

## 2026-12-29 5.9 批量改名安全提交

批量改名现在沿用 `PluginFileBatches` 的短期计划和前台宿主确认。预演只检查名称和元数据，只有所有项目为 `ready`/`unchanged`、至少一项为 `ready`、插件拥有 `files.read` 与 `files.write` 且安全目录网关可用时才发放 `planId`。执行前后重新核对安装、授权、许可、目录身份、源对象身份和目标重名，目标使用不覆盖改名，失败逐项回执，已完成项目不自动回滚。用户必须在宿主确认整批来源、目标和冲突处理后才能执行。

Linux 使用目录句柄与 `renameat2(RENAME_NOREPLACE)`，Android 使用受保护目录句柄与 `Os.rename` 前的身份和目标检查，iOS 使用同一目录句柄与 `renameatx_np(RENAME_EXCL)`，Web 使用当前页面虚拟文件身份和不覆盖改名。普通来源之外的远端端点仍按实际网关能力返回 `unsupported`，不会把路径当作安全提交能力。

证据包括 `rename-new-test2.log` 退出码 0 的 JVM 用户确认、身份变化和逐项回执回归，`rename-web-test3.log` 退出码 0 的 Web 虚拟文件回归，`rename-sdk-test3.log` 退出码 0 的 SDK 测试，`rename-example-test.log` 退出码 0 的参考插件测试与契约检查，以及 Android shared `compileAndroidMain` 退出码 0。iOS 本机编译受当前环境缺少固定 macOS Konan 2.4.20 配置限制，未用该失败冒充产品失败，平台实现仍保持同一身份与不覆盖检查。
