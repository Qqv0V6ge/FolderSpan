# FolderSpan 插件开发

发布准入、权限与数据披露、逐次人工审核及违规处置见[插件开发者发布规范（草案）](plugin-developer-policy.md)。该草案区分拟采用的规则与现有技术能力，不表示新的审核或停用机制已经上线。

插件必须通过 `@folderspan/sdk` 的 TypeScript Widget 和 `@folderspan/plugin-tools` 开发、构建。运行时由 QuickJS 执行源码 ES 模块，共享界面由 Material 3 渲染，不需要 WebView。当前唯一插件 API 版本为 1，正式包与开发包均由工具自动生成该版本。支持 ES2023、相对模块导入和顶层 `await`，不提供 `require`、`process`、`fetch`、DOM、QuickJS `std/os` 或 npm 解析。第三方依赖须预先打包成源码模块。

现有插件管理、开发和运行页面的普通操作结果使用 Snackbar 提示；存储警告、开发项目失败也在底部显示，可手动关闭。首次加载、空内容和无法打开页面仍使用共享页面状态，项目状态和诊断日志作为内容保留。付费授权阻断必须使用具体、常驻的原因和可操作提示，不能只用 Snackbar；共享运行状态已接入，显著界面及可访问性仍在实施中，不能把当前展示视为已验收。

## Studio 云端开发连接

配对输入支持键盘完成和 Tab/Enter。开发存储不可用、正在配对或链接为空时不会提交；环境恢复后可继续使用原输入。权限预览显示插件原始名称、版本、来源及所需权限，取消不会消费配对票据。详见[归档任务与验收边界](../../openspec/changes/archive/2026-10-21-add-cloud-plugin-development/tasks.md)。

宿主默认信任 `https://plugin.folderspan.com` 的 Studio 配对链接，设备协议连接 `https://api.folderspan.com`。自建部署可在构建宿主时通过 `-PpluginDevelopmentOrigin=https://实际可信开发域名` 指定配对来源，设备协议也在该域名提供。配置值须为 HTTPS origin，不含路径、账号信息、查询或 fragment。显式设为空时使用本地 CLI。

在 Studio 发布成功构建后，复制形如 `https://可信开发域名/connect#一次性票据` 的完整链接，粘贴到宿主“插件开发”页并选择“预览并配对”。原始票据为 43 字符 base64url 字符串，fragment 中没有 `ticket=` 前缀。网页主动唤起使用 `folderspan://plugin-development?url=<完整 HTTPS 链接的 URL 编码>`；宿主再次校验原始 HTTPS 来源。系统无法唤起时直接粘贴原链接。预览展示项目、来源与权限，取消不会消费票据；只有确认后才兑换。兑换返回的新清单若发生变化，会再次确认。

设备身份使用独立 Ed25519 密钥，标准 Base64 公钥交给服务器；不复用作者包签名的 P-256 密钥。密钥、配对票据及 WSS 票据只在进程内存中持有，关闭应用后需重新生成链接配对。设备证明严格按后端八行文本以 LF 分隔、末尾无换行，每次操作生成新随机 nonce。设备请求走对应 API origin 的 `/api/v1/plugins/connect/`，使用设备证明并拒绝 HTTP 重定向。

宿主下载完整 ZIP，先验证摘要、大小、清单身份及既有 ZIP 路径/资源限制，再复用开发实例的原子切换、页面状态恢复与新增权限确认。失败构建或被拒绝权限不会替换上一成功实例。云端存储按来源及 projectId 派生独立命名空间，与本地 CLI、其他云来源和同 ID 正式插件隔离；云端构建号不当作正式 SemVer。

有效期使用服务端 leaseUntil、leaseSeconds 和 session expiresAt 的保守交集，单调时钟和墙钟同时限制执行，并扣除请求往返耗时；一旦判定到期，即使系统时间回拨也不会恢复有效。短暂断线只在原租约内保留页面并重连；租约到期、stop、设备撤销或 epoch 失效后停止实例、定时器及贡献点，旧响应不能恢复已关闭连接。本地“撤销配对”先立即移除可执行入口，立即关闭实例后再等待网络清理并尽力发送 disconnect，迟到下载、续租或权限确认均不能重新启动已关闭环境。离线设备无法立即收到 Studio 的远端撤销，最迟在当前租约到期时停止；恢复后重新配对，不延长旧租约。

中继使用 WSS 与五秒内首帧票据认证，不把票据放在 URL。帧限制 64 KiB，收发队列有界；断线后重新取得单次票据，不重放命令。日志按产生时实际 buildRevision 上报，状态包含当前成功构建和能力；命令结果原样关联 requestId，超时返回失败。首版连接已有 reload、restart、components、network、storage、source 检查能力，检查仅作用于当前云端开发实例；源码文本单次最多 32 KiB，超出时返回限额错误。支持 QuickJS 源码调试的原生宿主在协商成功后声明断点、单步等开发调试能力。

平台范围：Desktop/JVM 与 Android 的当前构建使用已有 BouncyCastle JCA provider 提供 Ed25519 设备身份，不修改系统提供者列表；Web JS/Wasm 使用安全上下文中的 Web Crypto Ed25519，浏览器真实 Origin 必须符合后端配置，不能删除或伪造 Origin。当前 iOS 构建缺少 Ed25519 provider，云端入口返回不可用并保留本地 CLI。2026-10-20 已在 Linux、macOS arm64、Windows 10 x64 及 Android 12/API 31 真机完成真实源站 HTTPS/WSS 配对、下载运行、状态与日志回传；iOS 模拟器验证不可用提示。2026-10-21 Web JS/Wasm 在实际安全 Origin 下的真实 SDK Counter 页面、WSS 回传及零错误检查也已通过；源站转发结果不代表公网 CDN、跨网络直连或所有系统版本通过。详见[归档任务与验收边界](../../openspec/changes/archive/2026-10-21-add-cloud-plugin-development/tasks.md)。

连接失败时先检查宿主配置、Studio 来源、设备时间、证书、网关和浏览器 Origin，再在 Studio 生成新链接；不要关闭 HTTPS 或浏览器安全校验。英文与中文提示跟随应用语言，原始项目名、源码和日志不翻译。

### 开发者服务接口

Pro 数据层的 `PluginDeveloperApiService` 封装当前 `/api/v1/plugins/developer/` 契约，覆盖工程、活跃与回收站文件上传、产物、开发会话、发布候选、下架、空间用量、收益与结算。入口由 `AppServices.pluginDeveloperApiService` 提供；这些封装不新增应用中的工程编辑或发布页面。

需要工程房间的操作传入 `X-Project-Lease` 和 `X-Project-Generation`。活跃工程与回收站补传使用各自路径；回收站补传按服务端定义省略租约头。分块上传为 `PUT` 加原始二进制正文，`offset` 放在查询参数中，每块最多 1 MiB；包和开发构建上传最多 20 MiB，媒体最多 5 MiB。彻底删除工程使用 `DELETE` 和 URL 编码表单，表单字段为 `baseRevision`、`requestId`。

作者会话操作通过 `POST` 传入 JSON，作者 WebSocket 票据请求同样需要 `sessionId` 与 `epoch`。工程同步和开发中继地址分别为 `/connect/projects/ws`、`/connect/ws`；票据在连接后五秒内的首帧发送。JSON 读取与二进制下载分别封装，下载保留内容类型及 `X-Content-SHA256`，私有响应和票据不进入 API 缓存。宿主设备仍由 plugin 模块使用独立的 `/connect/preview`、`/connect/redeem`、`/connect/device` 协议配对。

## Widget 项目与工具安装

运行工具需要 Node.js 22 或更新版本。SDK 是 `@folderspan/sdk`，CLI 是 `@folderspan/plugin-tools`；插件作者不需要 Kotlin 或宿主仓库。两个包的在线分发采用 `https://folderspan.com/npm/` 的静态只读 npm 仓库。维护者完成对应域名的部署并确认地址可访问后，仅配置 `@folderspan` 作用域，其余依赖继续使用原来的 registry：

```bash
npm config set @folderspan:registry https://folderspan.com/npm/
npx --package @folderspan/plugin-tools@0.1.0 folderspan create my-plugin
cd my-plugin
npm install
npm run dev
```

插件源码位于独立的私有 [plugin 仓库](https://github.com/Qqv0V6ge/plugin)（需仓库读取权限）。维护者在 FolderSpan 仓库中先执行 `git submodule update --init plugin`，再按以下命令生成分发包；单独克隆插件仓库时使用其中的 `sdk/` 和 `tooling/` 目录。FolderSpan 没有插件目录时仍能构建运行，但不显示插件入口。

```bash
cd plugin/sdk
npm ci
npm pack --pack-destination /tmp
cd ../tooling
npm ci
npm pack --pack-destination /tmp
```

服务器仓库 `folder-span` 的 `scripts/build-npm-registry.mjs` 从两个 `.tgz` 生成带完整性校验的版本元数据，复用官网 Nginx 托管，不提供 `npm publish` 接口。SDK 和工具尚未正式发布，保持开发版本 `0.1.0`；部署时直接替换当前包，不保留历史版本，也不提供兼容或迁移。创建命令拒绝覆盖非空目录。生成的 `.npmrc` 固定 `@folderspan:registry=https://folderspan.com/npm/`。默认模板包含计数页面、严格 TS 配置、dev/build 脚本和忽略 `node_modules/`、`dist/`、`.folderspan/` 的规则。

`plugin.config.json` 是唯一元数据入口，工具生成 `manifest.json` 与页面/文件动作注册代码。例如：

```json
{
  "id": "org.example.counter",
  "name": "计数器",
  "version": "1.0.0",
  "permissions": [],
  "pages": [{"id": "main", "title": "Counter", "entry": "src/pages/main.ts"}],
  "actions": [{"id": "summary", "title": "Summary", "entry": "src/actions/summary.ts", "when": {"targets": ["file"]}}],
  "assets": ["assets"]
}
```

页面默认导出 Widget 类；动作默认导出 `(event: Events['fileAction']) => void | Promise<void>`。可另设 description、icon、files.endpoints、network.hosts；不要同时维护 manifest 或手工注册页面。重复贡献点 id、缺失入口、非法资源路径、类型错误、Node 内建模块和动态模块加载都会使构建失败。依赖须能打包为 ES2023；正式包只包含生成的 manifest、main.js、signature.json 和显式资源。

插件、页面、文件动作以及 Widget 的 `icon` 支持内置名称或包内图片路径，如 `"icon": "assets/icon.png"`。自定义图标需显式声明 `"assets": ["assets"]`，支持 PNG、JPEG 和静态 WebP，单张不超过 2 MiB、1024 × 1024；保留图片原色。缺失文件、越界路径、SVG/网络 URL、超限图片会在构建或安装时被拒绝；图片损坏或加载失败时显示默认扩展图标。开发重载按 revision 更新图片，同路径替换和正式升级均会重新加载。

## 自动状态与生命周期

```ts
import { StatefulWidget, Scaffold, TopAppBar, IconButton, Icon, Column, Text, Button, Modifier, BuildContext } from '@folderspan/sdk';

export default class CounterPage extends StatefulWidget<{ count: number }> {
    state = { count: 0 };
    build(context: BuildContext) {
        return Scaffold({
            topBar: TopAppBar({title: Text('计数器'), navigationIcon: IconButton({content: Icon('back', {contentDescription: '退出'}), onClick: () => context.navigator.exit()})}),
            content: Column({modifier: Modifier.fillMaxSize().padding(16), children: [
                Text(`Count: ${this.state.count}`),
                Button({content: Text('Add one'), onClick: () => this.setState(() => { this.state.count++; })}),
            ]}),
        });
    }
}
```

SDK 自动挂载页面、绑定事件、合并同一微任务内的 setState 并提交树；异步事件拒绝和同步异常带页面、组件路径与 stack 进入诊断。`setState` 的修改函数必须同步；异步 IO 完成后再用同步 setState 更新。`build(context)` 应仅描述 UI。Widget 构造函数保持纯净；重建时可能创建被已有实例替代的临时描述对象。

`initState(context)` 在挂载时执行。重载先恢复 state，再以 `context.restored = true` 初始化；业务应重新绑定订阅/定时器，避免再次写入外部资源。`dispose(reason)` 的 reason 为 close、reload 或 removed；清理订阅和资源。实例重建会再次运行模块入口与初始化，模块全局变量、函数、未完成 Promise 和宿主 IO 不属于可恢复状态。

`state` 只允许有限、无循环的普通 JSON；拒绝 undefined、函数、访问器、symbol、特殊对象及非有限数值，整个快照最多 512 KiB、格式版本 1。快照必须包含 pages、navigation 和 controllers，仅接受当前完整结构；组件路径统一包含页面路由身份。用 1–2147483647 范围内的整数常量 `stateVersion = 2` 表示不兼容的状态结构改变；不声明时为 1。不兼容时保留旧页面并提示热重启。

工具按源码相对路径加类名生成稳定类型身份，不依赖打包变量名。嵌套组件 props 可以带 key；key 仅在父级范围内唯一，不同父级可重复，同级重复会报错。传输树的 wire key 自动包含页面和父级路径，整树唯一。稳定 key 列表重排保留状态，移除组件释放状态；无 key 时按位置匹配。重命名类、移动文件或改变父级身份会创建新状态。

## 页面跳转与返回

一个插件可以声明多个内部页面。`plugin.config.json` 的每个 pages 项用 `showInToolbox` 控制是否显示为工具箱入口，未填写时为 true；设置 false 的页面仍可跳转和恢复状态。例如只显示主页面：

```json
"pages": [
  {"id": "main", "title": "计数器", "entry": "src/pages/main.ts", "showInToolbox": true},
  {"id": "details", "title": "详情", "entry": "src/pages/details.ts", "showInToolbox": false}
]
```

以上页面都属于同一个插件 id 和安装包。开发配对、手动打开和页面移除后的默认入口选择第一个可见页面；所有页面都隐藏时不会自动打开内部页面。

工具箱入口优先使用 `pages[].icon`；页面未指定时使用插件顶层 `icon`，两者都未指定时显示默认图标。正式安装和开发配对使用相同规则；包内图片按原色显示，内置图标使用宿主主题颜色。

在主页面的用户事件中跳转：

```ts
Button({ content: Text('查看详情'), onClick: async () => {
    const result = await context.navigator.push<number>('details', { count: this.state.count });
    if (result !== null) this.setState(() => { this.state.count = result; });
} })
```

详情页的 `initState(context)` 或 `build(context)` 通过 `context.arguments` 读取 JSON 参数，`context.pageId` 是当前页面 id。`context.navigator.pop(2)` 返回结果，`pop()` 和宿主返回按钮/系统返回的结果为 null。`canPop` 表示能否返回内部上一页；根页的 pop 返回 false，宿主返回会退出插件页面。

每个工具箱入口有独立的内部页面栈，相同页面 id 可以重复入栈且状态隔离。被覆盖的页面保留 Widget 实例、输入、光标和滚动位置；退栈释放详情页，关闭入口释放整个栈，尚在等待的 push 返回 null。只有当前页面的 navigator 可以发起操作，已隐藏页面的旧事件不会影响当前页。宿主校验目标页面与导航信息，新页面构建或首次树提交失败时退回原页面。

页面栈最多 16 层，参数和返回值分别最多 16 KiB，遵循 state 相同的有限、无循环普通 JSON 规则。开发保存重载会恢复页面栈、参数及所有栈内组件 state，合计仍受 512 KiB 快照限制；被移除的页面及其后续栈项被丢弃。热重启回到根页。未完成的 push Promise 和它的异步回调不跨重载恢复；需要跨重载的业务数据应放在 state 或 storage 中。

## 工具箱图片与首次打开

宿主在发布已安装插件列表前完成包校验与图片准备。工具箱、插件管理、文件动作和页面渲染使用同一份内存图片快照，不再为每个图标或页面首帧重新读取整包。快照不写入注册表，应用重启后重新验证并恢复；正式升级、开发构建替换及失败回滚均按包摘要更新，仍保留页面图标优先、插件图标继承、无效图像回退与项目隔离。运行时执行和存储访问继续执行原有完整性检查。

首次页面启动与等待首帧时显示共享加载态，运行时进入 `running` 本身不代表页面已经提交。启动事件发出后最多等待 10 秒；仍无页面树时才显示空内容和重试，崩溃、停用及不可用状态按原有规则显示。尺寸通知在页面打开且运行时就绪后发送，首次测量早于就绪时也会补发；图片不再通过两个独立副作用重复读取。

2026-10-17 回归：插件与共享 UI 的 33 项定向 JVM 测试通过，覆盖图标绘制零存储读取、重启恢复、开发项目隔离、版本更新与回滚、图片快照不改变执行包和注册表格式，以及冷启动的首帧等待、尺寸补发和真实 Material 3 示例图库。Android、JS 和 Wasm 共享代码编译通过，验证所启动的 Gradle 进程及其子进程均已退出。插件教程 `configuration.md`、`troubleshooting.md` 及路径索引已同步，文档站类型检查和静态构建通过。完整 `:app:shared:check` 在 iOS 任务要求固定的 macOS Kotlin/Native 2.4.20 编译器处停止，当前环境未提供该配置；不代表 iOS 已验证。

## Widget 布局与上下文

UI 组件覆盖官网 36 类 Material 3 分类，使用原生 PascalCase 工厂、命名插槽及有序 `Modifier`。完整矩阵、状态控制器、Expressive 变体、原生作用域和资源限制见 [Material 3 UI 系统](plugin-material3-ui.md)。企业组件、旧大小和样式属性、CSS `sx` 均已删除；UI 协议直接替换旧实现，不提供兼容层或版本迁移。

插件拥有完整 `Scaffold`，自行提供应用栏、导航、FAB 和 SnackbarHost。宿主保留系统返回、Esc 和退出入口；`context.navigator.exit()` 显式退出，`pop()` 返回内部上一页。根布局获得窗口可用范围；Scaffold 消费自己的 Insets，宿主不额外插入顶栏。

`BuildContext` 提供 width/height（dp）、dark、language、restored 和 navigator。窗口、主题或语言变化会合并重建并保留 Widget 状态。交互通过 generation、节点稳定路径及序号隔离旧回调；本地输入保留光标，晚到树不能覆盖更新输入。控制器放在 Widget 实例字段；快照包含原生已确认状态，未完成命令不跨重载恢复。

## Canvas 与图表

稳定绘图入口为 `@folderspan/sdk/canvas` 的 `Canvas`，直接返回 Widget，`onDraw` 使用有限 `DrawingContext`、普通值和受管理资源句柄；路径、文字布局和像素查询保持同步。`@folderspan/sdk/charts` 提供十四种内置图表，图片、离屏、滤镜和字体资产按实际导入加载独立模块。包内二进制资源通过同步 `assets.readBytes(path, {offset, length})` 分块读取，每块最多 16384 字节，返回 `Uint8Array` 和精确范围信息；路径仅能访问已经验证的插件包文件。文件和网络数据继续通过既有授权接口取得。原 `@folderspan/sdk/graphics` 承载层及 Compose 1.12.1 参考继续独立保留；3124 项原声明的静态目录不代表全部行为或平台已验收，详见 [完整 API 参考](../../plugin/graphics-api/reference.md) 和 [语言映射说明](../../plugin/graphics-api/README.md)。

Canvas 使用已有 Widget 布局能力控制尺寸，绘图回调必须同步，上下文在退出后失效。`invalidate()` 只请求当前画布重绘；`onFrame` 由宿主显示帧驱动，时间使用 bigint。输入带实际画布坐标、连续采样和显示帧身份，不能用页面宽高代替画布范围。受管理资源放在 Widget 实例字段，开发快照只保存笔画点、视口和资源来源等 JSON 数据，恢复后重建资源。

原 Kotlin 静态方法通过 `kotlin.Member(kotlin.StaticType(type, object), name)` 表达，静态属性使用 `kotlin.Property`。同页面资源域内，原枚举返回值与对应枚举常量保持代理身份；原泛型调用的类型检查、数值解箱与 null 规则需要对应的实际行为证据，不能仅依据 TypeScript 编译结果判断。

配套 `graphics.encodeImage(bitmap, options)` 同步取得原位图的独立快照并编码 PNG/JPEG/WebP，保持原位图所有权。分块读取需先关闭上个块，关闭后字节清零；JPEG 要求实际不透明源，不支持格式明确拒绝。文件写入仍调用现有授权接口。接口和调用代码见 [Canvas 说明](../../plugin/sdk/src/graphics/README.md)。

图表包含折线、面积、柱状、散点、饼图、环形、雷达、热力、K 线、关系图、气泡、直方、箱线和瀑布，支持标注、背景/前景覆盖、自定义系列和插件内自定义图表。控制器支持替换或增量更新、视口、图例、选择、调试快照、可访问数据与图像导出；`state.followLatest` 为各轴明确指定数值或精确时间窗口，手动平移或缩放会暂停该轴跟随，显式 `setState` 可恢复；同步 formatter 与稳定 DrawingContext 绘制回调使用实际绘图布局。接口、数据边界及调试方法见 [图表 SDK](../../plugin/sdk/src/charts/README.md)，示例见唯一 [sdk-showcase](../../plugin/examples/sdk-showcase/README.md) 的 Canvas、图表与绘画课程。

异步图形调用依赖宿主真实 VM 任务归属服务；未安装该服务的目标会明确拒绝 scoped suspend 回调。当前实现与实际验证范围见 [相关设计与约束](../../openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts/design.md)。完整签名、编译通过和部分 Desktop 测试不能代替全部平台行为验收。

开发页的绘图/自定义图表诊断包含页面实例、组件路径、阶段、可验证的 API 声明 ID/操作/名称和源码栈；工具沿该构建的 source map 映射 TypeScript 位置。公开 `WidgetDiagnostic.invocations` 只有固定声明标签，不传调用参数、资源内容或任务令牌。同步输入/事件、await 后错误与原值重抛保持准确来源；已捕获或没有真实调用证据的错误不借用上一次 API。诊断附加元数据受预算约束，预算不足时仍保原错误路径。

## 首次连接与保存刷新

进入工具箱 → 插件 → 插件开发，直接显示配对表单和已配对项目，不提供开发模式开关；进入页面时准备开发连接并恢复已配对项目。`npm run dev` 默认监听 `127.0.0.1:39871`，首次成功构建后打印五分钟内有效的一次性 folderspan 链接。原生平台可打开链接，或粘贴到开发页；点击配对后，审批会显示项目 UUID、来源、插件元数据和权限。配对后自动打开默认页面，之后只保存源码、配置或资源。

Desktop 可把链接作为启动参数或粘贴到开发页。Android 已注册 `folderspan://plugin-development`，iOS 已接入 Scene URL；Web 可粘贴，或使用 `https://你的宿主/?pluginDevelopment=<经 URL 编码的 folderspan 链接>`。链接只打开并填入配对页，不自动配对或授予权限。

`npm run dev` 还会打印 DevTools 地址。配对宿主后在浏览器打开，可检查组件树、日志、网络、源码断点和开发 KV。工具页与支持该能力的宿主调试连接使用 WebSocket 推送状态和命令结果；断线释放控制，未确认命令不会自动重发。配对、构建、日志及 Web Worker 同步暂停控制仍使用 HTTP。通过 HTTPS 代理时需允许对应的 `wss` 连接和 WebSocket Upgrade；正式安装的插件不接入此工具。

顶部 `连接设置` 显示服务地址和连接状态。直接打开 `/devtools/` 或入口失效时，粘贴终端当前完整 DevTools 链接到 `DevTools 链接`，点击 `连接服务` 或按 Enter；同源链接在当前页连接，其他地址的链接打开对应服务页面。已验证入口仍有效时，留空可手动重连。`断开服务` 停止本页连接和自动重试；`连接实例`、`断开实例` 只控制选中的开发实例。错误链接不会中断健康连接，连接成功后输入会清空。

Sources 左侧按构建路径展示可折叠目录树，源码支持 TS/JS 语法高亮。点击“语法检查”检查当前显示文件的基础语法，点击诊断跳转到对应行列；类型检查仍由构建完成。面板保持只读，历史日志使用原构建源码，断点和暂停行继续对应实际运行版本。

在代码内容区域滚动长文件或较长代码行，目录树、调试侧栏和代码区分别滚动，顶部控制、标签与底栏保持可见。Elements 选中节点的类型、路径和图标使用对应选中文字色，悬停时仍保持可读。尚未收到宿主主题时，工具使用软件内置亮、暗色板，默认明暗跟随系统偏好；收到主题后使用所选软件当前实际色板。

工具打开后自动连接可用实例，尚无目标时等待状态推送，其他窗口占用时不抢占；手动断开后保持断开，选择目标或新工具会话恢复连接。明暗模式和颜色跟随当前所选宿主软件实际主题。顶部“私有文件”独立标签位于 Application 右侧，Application 管理 KV，私有文件面板管理目录和文件，支持新建、预览、保存、上传下载、改名与删除；上传和编辑最多 16 KiB，较大文件只读预览并分块下载，变更时检查文件版本，冲突需先刷新。操作不影响同 id 正式插件或其他开发项目。

工具界面仍旧时，核对 `npm run dev` 实际执行的 `node_modules/@folderspan/plugin-tools` 安装副本；修改本仓 `plugin/tooling/src` 不会自动替换它。已安装副本更新后需重启服务并打开新打印的工具链接。本仓示例也可从 `plugin/examples/sdk-showcase` 直接运行 `node ../../tooling/src/cli.mjs dev`；`npm ci` 会恢复锁文件对应的发布包。

工具左上角显示软件应用 Logo。当前标签保留已验证入口，刷新自动恢复；同一服务短暂断线最多自动重试五次，保持手动断开意图且不重发旧求值或写入。服务重启后入口失效，需打开新打印的完整链接；禁止会话存储时刷新也需重新使用完整链接。

`.folderspan/project.json` 保存项目身份与凭据摘要；宿主私有开发注册表保存该设备的连接凭据。不要提交 `.folderspan/`，不要删除 project.json 后期待沿用原配对。endpoint.json 保存端口、Origin、证书路径，后续 `npm run dev` 可复用。每个项目同时只允许一个开发服务，异常退出留下的锁在旧进程不存在后自动清理；活跃服务不能被新服务覆盖。

服务启动使用新 epoch，成功构建 revision 递增，下载按 epoch/revision 不可变且验证 SHA-256、包和大小限制。源码/资源/配置监听处理编辑器原子保存、增加和删除，合并连续保存；输入变化期间不发布混合构建。类型错误保留现有实例，旧页面仍可操作。候选构建期间暂停并保留原实例及已发布画面；候选启动、恢复或首帧失败时恢复该实例。成功切换前，按稳定页面路径恢复已经测量的画布尺寸、密度、字体缩放和方向，并取得有效新帧，再原子接管页面和释放旧实例。新增画布等到首次实际测量后绘制。完成的文件写入、网络请求和通知不会随代码恢复而撤销。

终端 `r` 重载最新编译成功包并尝试恢复状态，`R` 热重启并清空临时状态，`s` 显示连接状态，Ctrl+C 停止服务与构建子进程。开发页提供相同操作；「重置开发数据」另行确认，清理此项目的 KV、闹钟和临时状态，保留配对/授权。新增权限或扩大范围会再次审批，拒绝后保留原构建；收窄权限立即生效。

开发包、KV、授权、日志、通知、闹钟、崩溃记录和路由均在 `development/<projectId>/` 环境，与同 id 正式安装共存。断线保留旧页面并自动重连；撤销配对停止该项目的连接与实例、隐藏贡献点。撤销配对在端点离线时也立即禁止本机执行；再次使用须新配对。故障达到原有限额后暂停，修复后的新 revision 或主动重启可恢复。

终端持续显示有界日志与原始 TS 行列，开发页接收同一映射诊断。映射保留当前及上一构建；较老构建/旧 epoch 无映射时保留原始 stack，不能套用新源码。日志不会输出连接凭据。正式发布执行 `npm run build`，按配置原子生成正式 `dist/<id>-<version>.fsplugin`，不包含配对凭据、快照、源码映射和本机路径。撤销该项目的开发配对后，在目标设备通过普通文件安装；正式安装仍拒绝相同或较低 SemVer。开发热更新的 ZIP 只驻内存，通过已配对的开发连接传输，不作为正式包输出。

## 传输设置与常见错误

同设备可用 loopback HTTP。手机和局域网须提供与公开地址匹配、由宿主信任的 HTTPS 证书，例如：

```bash
npm run dev -- --host 0.0.0.0 --port 39871 --endpoint https://dev.example.test:39871 --cert /path/cert.pem --key /path/key.pem --origin https://web.example.test
```

不要用 0.0.0.0 作为手机连接地址。使用局域网 DNS/IP 的证书须包含相应 SAN 并安装信任链；保留系统校验。Desktop 使用 JVM 信任库；Android debug 构建允许用户 CA，release 只信任系统 CA；iOS 须在系统设置中完全信任该 CA 并允许本地网络访问。HTTPS 不能重定向到不安全端点。Web 须配置准确的 Origin（含协议、主机和端口），预检不会授予执行权限；安全页面不能连接不安全 LAN HTTP。

配对码过期/已用：重新运行 dev 获取新链接。Identity mismatch：检查是否切换了项目目录或端点，撤销旧配对再接入。CORS/证书/连接失败：检查端点监听地址、可信证书、防火墙和 --origin，开发页保留具体错误及接入指引。状态不可序列化/超限/版本改变：修复 state 或主动热重启。新增权限拒绝：批准所需能力或移除申请。插件运行环境不可用：见平台限制，开发连接不会绕过引擎或文件/网络权限边界。

开发模式、状态恢复、导航和源码诊断的自动化测试使用 `plugin/tooling/test/fixtures/widget-project/` 中的计数页面。这是测试夹具，不作为示例插件分发。

## 从示例开始

完整教学插件见 [插件开发示例](../../plugin/examples/sdk-showcase/README.md)：工具箱中的「Material 3 插件 UI」提供 36 类组件、布局与全量图标图库，「SDK 功能示例」提供生命周期、页面导航、宿主 API 与开发发布教程。两个页面有各自的搜索、导航和状态；UI 图库显示单个 Widget 的代码，SDK 教程显示对应课程源码。首个正式版本为 1.0.0；执行 `./gradlew --no-daemon :plugin:packageShowcasePlugin -Pfolderspan.pluginSigningKey=/abs/author.fsplugin-signing-key`，在任意设备安装 `plugin/build/examples/sdk-showcase.fsplugin`。

正式示例只保留 `plugin/examples/sdk-showcase/`，正式示例打包和示例业务回归均使用该项目。安装不会主动执行插件；打开页面、执行文件动作、点击通知或闹钟到点时才启动。

TypeScript 编辑器通过安装 `@folderspan/sdk` 获取类型提示；作者源码直接导入底层 `folderspan` 桥接模块会构建失败。编译配置使用 `lib: ["ES2023"]`，不加入 DOM；编译结果使用 ES module 格式。插件包仅包含源码和资源，不允许 QuickJS 字节码。

## 插件包与清单

工具 0.1.0 的全部正式包必须使用 ECDSA P-256/SHA-256 签名；SDK 为 0.1.0、API 仍为 1。首次执行 `folderspan sign-keygen author.fsplugin-signing-key`，项目配置 `"signing": {"keyFile": "author.fsplugin-signing-key"}`，CLI `--signing-key` 覆盖配置。升级必须继续使用同一私钥；缺少密钥时报错，不自动生成作者身份。签名私钥不分发、不入包。签名格式、身份绑定及跨平台编码见 [插件签名与升级身份](plugin-signing.md)。

独立正式包（`licensing.mode=standalone`）支持三种模式，清单记录实际 `encryption.mode`，与加密封套核对：

| 模式 | 正式包 | 安装后数据 |
| --- | --- | --- |
| `none` | 明文 ZIP | 明文 |
| `embedded-key`（默认） | AES-256-GCM，携带密钥 | 使用原包密钥加密 |
| `external-key` | AES-256-GCM，密钥单独分发 | 使用原包密钥加密 |

项目可配置 `"encryption": {"mode": "external-key", "keyFile": "./author.fsplugin-key"}`；CLI 参数覆盖配置。未配置时采用自带密钥，每次打包生成随机 32 字节密钥；指定 `keyFile` 时复用文件中的密钥。两种加密模式每次生成新的 96 位 nonce，完整清单、代码、资源 ZIP 都参与加密，封套的模式、密钥 ID、nonce 与自带密钥参与认证。包和临时文件遵循所选模式。

```bash
folderspan build
folderspan build --encryption none
folderspan keygen ./author.fsplugin-key
folderspan build --encryption external-key --key ./author.fsplugin-key
# npm run build -- --encryption external-key --key ./author.fsplugin-key
```

`keygen` 独占创建包含随机 AES-256 密钥及 SHA-256 ID 的 `folderspan-plugin-key-v1` JSON，禁止覆盖已有文件。密钥路径不会进入清单；密钥文件不会进入资源或正式包。外部密钥须单独交给安装者。同一个自带密钥包可以直接安装到多个设备；外部密钥包在各设备安装时选择同一 `.fsplugin-key` 文件。解密、实际文件验签和签名者比较成功后才显示权限确认。安装后密钥由系统密钥库记住，重启无需重新选择。

自带密钥可被持包者提取。该模式支持自动解密，不提供针对持包者的代码保密；作者身份由独立签名校验，首次下载仍需确认来源与权限。正式入口使用唯一 v1 包格式；AES 存储只导入包密钥并重开已有密钥。

`licensing.mode=account-online` 的本地正式构建只生成私有送审材料，仅支持 none/embedded-key；不能把它转发给买家作为正式安装包。买家从平台取得受控分发包，每台设备安装和运行都须登录有购买权益的账号并持续联网。默认三个月是服务器给出的使用凭证期限，可以在后台调整，不是离线许可，也不是购买到期；有效已购用户联网重新验证不再付费。退款、撤销或断网后正常官方客户端的总停止上限为五秒，包含最多四秒正向预算和一秒终止预算；正向预算按原请求开始计算，重试、传输排队和迟到消息不重新起算，恢复后必须重新在线验证。已完成的用户文件操作与本地成果不因授权停止被删除或回滚。

iOS 应用进入后台时会停止当前付费在线实例；返回前台后，再次执行前须重新在线验证。旧定时器与回调不会恢复，已保存的数据保留，付费在线任务不能依赖应用在后台继续执行。

宿主 Kotlin 集成在没有页面时同样通过 `PluginRuntimeManager.send` 或 `sendUserEvent` 执行，授权拒绝会抛出带稳定 `reasonCode` 和具体说明的 `PluginAuthorizationException`。读取当前账号可见状态使用 `runtime.currentState(pluginId)`：运行中退款或断网保留 `blocked`、原因码和说明；退出、切号或身份读取失败只显示需要登录的通用说明，不把上一账号的退款事实交给当前账号。插件未安装时返回 `null`；查询本身不启动引擎、不续签，也不授予执行资格。内部 `states` 流保留异步处理状态，向外呈现时需要经过当前账号过滤，不能直接输出凭证、密钥、账号资料或异常栈。

上述 Kotlin 接口属于宿主集成，不是 TypeScript 插件 SDK。独立的 Headless Runtime 仍只提供平台基础设施；下面的命令由桌面客户端执行正式插件业务。

开发始终采用明文 ZIP。即使独立正式配置为 `external-key` 且密钥文件缺失，开发也不读取或检查密钥，配对、热更新与恢复照常使用明文数据。开发必须使用独立的已配对仓库，不能导入付费正式受控包作为免购买入口；正式入口也不能把缺少平台认证的 account-online 作者候选当作免费插件。当前开发阶段直接采用最终格式，不增加数据转换或离线放行路径。完整合同及各平台未验收范围见 [许可与分发身份](plugin-signing.md)。

解密后的 ZIP 根目录包含工具生成的 `manifest.json`，作者只维护 `plugin.config.json`。以下用于说明包内清单：

```json
{
  "manifestVersion": 1,
  "id": "org.example.counter",
  "name": "计数器",
  "description": "A persistent counter",
  "version": "1.0.0",
  "apiVersion": 1,
  "runtimeModules": {"@folderspan/sdk": "1"},
  "main": "main.js",
  "encryption": {"mode": "embedded-key"},
  "licensing": {"mode": "standalone"},
  "icon": "code",
  "permissions": ["storage", "files.read"],
  "files": {"endpoints": ["local"], "directories": [{"endpoint": "local", "pattern": "/data/projects/*/exports"}]},
  "contributes": {
    "toolboxPages": [{"id": "main", "title": "Counter", "icon": "code"}],
    "fileActions": [{"id": "summary", "title": "Summary", "when": {"targets": ["file"], "multiple": true, "extensions": ["md"], "endpoints": ["local"]}}]
  }
}
```

`id` 是最长 128 字符的小写反向域名；首段以字母开头，可含数字、下划线，后续段还可含连字符。`version` 使用 SemVer 2.0；相同 id 仅接受更高版本。`name`、`description` 和贡献点标题仅支持字符串，不再接受本地化对象；名称和标题不能全为空白，描述可省略或留空。`main` 指向包内 `.js` 或 `.mjs`；入口可以相对导入其他源码模块，不能访问包外模块或 URL。

正式安装文件总大小最多 20 MiB（包括加密封套）。解密后的 ZIP 只支持 stored/deflate，解压最大 32 MiB、最多 512 条目。拒绝 ZIP64、ZIP 条目自身的加密、符号链接、路径穿越、绝对路径、反斜杠、盘符、NUL 和大小写不敏感重名；解压量超过声明大小即停止。正式输出与临时文件遵循所选模式。正式安装生成完整新桶并原子切换认证索引，失败保留旧状态。

## 桌面无窗口运行

需要在终端验证已安装正式插件的模块初始化、定时器和宿主调用时，使用桌面应用可执行文件 `FolderSpan`。它使用本机桌面应用保存的当前登录会话与插件存储；Node.js 作者工具 `@folderspan/plugin-tools` 的 `folderspan` 仍用于开发和发布。若未加入 PATH，请使用桌面应用可执行文件的实际路径。

1. 先在桌面应用中安装并启用目标插件；付费在线插件须登录有购买权益的账号，并确认所需权限。
2. 完整退出使用同一资料目录的 FolderSpan 实例，包括托盘。仅关闭窗口不一定释放独占锁；不要删除锁文件绕过占用。
3. 将示例 id 换成已安装插件的 id，然后执行：

```bash
FolderSpan plugin run org.example.counter
# 查看命令用法
FolderSpan plugin --help
```

`plugin run <plugin-id>` 只接受一个小写反向域名 id，最长 128 字符。命令不提供登录、购买、安装或审批新权限的入口。它只启动指定正式插件，不打开插件页面、不触发文件动作，也不启动全局持久闹钟调度或回放已保存的闹钟；模块自行创建的 JavaScript 定时器随目标实例运行。实例正常停止、授权阻断或运行故障后命令退出；也可从终端结束进程。

> **付费在线插件必须持续联网。** 启动和重新运行都先验证当前账号授权；退款、撤销或断网后，正常官方客户端最多五秒停止实际引擎。默认三个月的使用凭证不是离线许可。恢复网络或重新登录后须重新执行命令验证，旧实例、定时器和回调不会复活，已完成的文件操作与成果不会回滚。

标准输出是逐行 JSON（NDJSON），仅在当前账号可见状态变化时输出；它不是插件日志流。例如：

```json
{"pluginId":"org.example.counter","phase":"running","reasonCode":null,"message":null}
```

| 字段 | 含义 |
| --- | --- |
| `pluginId` | 请求运行的已安装插件 id |
| `phase` | 当前运行阶段，例如 `starting`、`running`、`blocked`、`crashed` 或 `stopped`；`running` 不代表已经提交页面内容 |
| `reasonCode` | 授权拒绝的稳定原因码；没有授权拒绝时为 `null` |
| `message` | 当前账号可见的具体说明；没有说明时为 `null`。不输出密钥、凭据、其他账号的购买或退款事实、原始异常与内部栈 |

用法、安装状态、权限或运行环境等命令错误写入标准错误。程序应读取 `phase`、`reasonCode` 和退出码，不依赖说明文字匹配。

| 退出码 | 含义与下一步 |
| --- | --- |
| `0` | 已显示帮助，或目标实例正常停止 |
| `1` | 初始化、运行或存储故障，插件未启用、权限不足，或应用不含插件能力；按标准错误提示到应用内检查后重试 |
| `2` | 参数错误或找不到已安装插件；核对命令、id 与本机安装状态 |
| `3` | 授权拒绝或运行中授权失效；按原因恢复账号或网络，再重新验证 |
| `130` | 命令协程取消；操作系统信号终止还可能使用平台自身的退出码 |

授权原因应按当前账号实际权益、登录状态和网络条件处理。重跑前先核对已经完成的操作，非零退出码不表示所有副作用都未发生。

## 权限与边界

| 权限 | 能力 |
|---|---|
| `storage` | 插件私有 KV |
| `files.read` | list、stat、readText、readBytes |
| `files.write` | writeText、writeBytes、mkdir、rename、delete、copy、move |
| `network` | HTTPS 请求 |
| `notifications` | 本地系统通知 |
| `alarms` | 持久化进程内闹钟 |

`files.write` 不隐含 `files.read`。每次宿主调用读取当前授权；未声明、未授权或停用插件的调用返回 `permission_denied`。管理页可以逐项撤销或恢复权限；恢复需要同意。没有同意对话框宿主时拒绝安装/授权。

文件引用是 `{endpoint, path}`，端点为 `local`、`device:<id>`、`share:<id>` 或 `network:<id>`。路径须为端点内的绝对路径；`files.endpoints` 默认仅 `local`。应用私有数据、缓存、数据库、安全存储、插件目录、平台敏感路径、穿越段与指向受保护位置的符号链接均不可访问。远端还受连接状态和端点自身权限约束。

申请网络权限时声明 `network: {"hosts": ["api.example.com", "*.example.org"]}`。通配只匹配子域，不匹配裸域。禁止 IP、localhost、`.local`、`.localhost` 和无点主机。请求及每一跳重定向须为无 userinfo 的白名单 HTTPS URL；最多 5 跳。客户端独立，不携带应用令牌、设备密钥或 Cookie；Web 使用 `credentials: omit`。跨主机重定向移除 Authorization。禁止 Cookie、Host、Proxy-Authorization、Connection 和 Content-Length 请求头。

目录授权默认空，与全局文件能力同时检查。`files.directories` 使用 `{endpoint, id?, pattern}`：local 不携带 id，device/share/network 必须携带精确原始 id；读取和写入由全局 `files.read`、`files.write` 权限控制，目录规则只限定范围。pattern 必须为含固定目录前缀的绝对规则，`*` 不跨段，独立 `**` 匹配零层或多层，匹配目录及其子树（包括未来新增匹配目录）受授权。禁止全盘、穿越、路径别名；最多 64 条、每条 1024 字符/128 段/32 个星号，单段 255 字符。

安装逐项确认，用户可修改目录和 ID；详情可新增、编辑和撤销，保存实际批准规则。升级保留仍声明的能力/类型内的用户规则，新目录申请另行确认；开发失败回滚保留最新用户撤权、编辑及停用，也不恢复已卸载插件。`fs.requestAccess({...rule, reason})` 允许前台动态申请未预声明的目录，reason 必填非空、最多 512 字符；返回实际批准规则或 null。需 15 秒内的宿主用户交互，每次交互最多一次新申请、每插件 60 秒最多一次弹窗；后台和没有确认界面时拒绝，确认等待中授权变化使结果失效。`fs.getAccess()` 返回当前有效规则，不读取文件或授予权限。

复制同时要求全局 `files.read`、`files.write`，并且源、目标位于已批准的目录范围内；移动源还需全局写入权限。实际 I/O、递归和任务逐次检查当前授权，禁止删除/改名授权根，插件传输不能通过普通任务重试恢复。端点列表仅显示有目录授权的精确来源；标准目录、根、书签和文件事件受当前读取权限及目录范围限制。

当前本地安全执行覆盖 Android、iOS、Web（JS/Wasm）以及 Windows/macOS/Linux Desktop；各平台使用目录描述符、原生句柄或 Web 虚拟目录对象身份，并受操作系统、浏览器存储范围和文件系统能力约束。Linux 使用 openat2、statx 等边界；其他平台无法建立安全目录边界时明确返回 unsupported 或 permission_denied，禁止回退到普通文件提供器。device/share/network 的安全文件 I/O 和目录发现仍返回 unsupported。本地授权绑定固定前缀对象身份，拒绝符号链接、多硬链接、特殊文件、跨挂载/跨卷和前缀对象替换；敏感保护覆盖等价路径。单请求网关操作/目录遍历有 4096 项上限。此范围仅覆盖插件宿主文件能力，不改变操作系统或远端服务自身权限。

同 ID 升级要求签名者公钥相同且版本更高。冲突时直接拒绝并显示双方指纹，不提供强制覆盖，不停止原实例。升级保留 KV、已撤销权限、闹钟与启停状态；增加权限或扩大端点/域名范围时再次征求同意。停用终止实例和定时器，但保留数据；卸载须确认，并删除包、KV、授权和闹钟。

## 宿主 API

```js
import { storage, fs, net, notify, alarms, ui, plugin, type Events } from '@folderspan/sdk';
```

除 `ui.toast` 与日志外，资源调用返回 Promise。失败是带 `code`、`message` 的 Error。错误码为 `permission_denied`、`not_found`、`invalid_argument`、`conflict`、`not_connected`、`unsupported`、`resource_exhausted`、`io_error`、`network_error`、`timeout`、`cancelled`。实例终止会取消所有在途调用。

| 命名空间 | 调用与返回 |
|---|---|
| `storage` | `get(key)`、`set(key, JSON值)`、`remove(key)`、`keys()`、`clear()`；不存在的值返回 null |
| `fs` 读取 | `list(ref)`、`stat(ref)`；`readText/readBytes(ref, {offset, length})` 返回 text/Uint8Array，以及 totalSize、offset、returnedLength、hasMore |
| `fs` 写入 | `writeText/writeBytes(ref, 内容, {mode, expectedSize, expectedUpdatedAt})`；mode 为 overwrite（默认）或 append；返回 entry、bytesWritten |
| `fs` 变更 | `mkdir(ref)`、`rename(ref, name)`、`delete(ref)` |
| `fs` 传输 | `copy/move(sources, targetDir, {conflict})`，conflict 为 error（默认）、skip、overwrite、rename；任务加入应用任务列表，可暂停/取消，结束后 Promise 返回 taskId、succeeded、skipped、failed |
| `net` | `fetch(url, {method, headers, body, timeoutMs, responseType})`；method 默认 GET、body 为文本、responseType 默认 text，可为 bytes；返回 status、headers 和 text/Uint8Array |
| `notify` | `show({id, title, body, data})` 显示/更新通知；`cancel(id)`；通知标题带插件名前缀 |
| `alarms` | `set(name, {at 或 delayMs, periodMinutes?})`；at 为 Unix 毫秒时间；`clear(name)`、`list()` |
| `ui` | `toast(message)`；页面由 Widget SDK 自动提交，校验失败保留旧树并记日志 |
| `plugin` | `on(type, handler)` 返回解除监听函数；`encodeBytes(Uint8Array)`、`decodeBytes(base64)` |

`plugin.on` 支持 fileAction（id、files、directory）、alarm（name、scheduledAt）、notificationClick（id、data）。页面打开/关闭与上下文由 SDK 管理，不提供手工监听。文件动作每项包含 ref、name、isDirectory、size、updatedAt。文件动作的 `when` 按所有选中条目匹配，扩展名忽略大小写；默认允许文件和目录、只允许单选、只允许 local。每个菜单最多显示 20 个动作。

系统提供 `console.log/info/warn/error`、`setTimeout/Interval`、`clearTimeout/Interval`、`queueMicrotask`。定时器 id 为字符串，仅随实例存活；处理函数异常和所有未处理 Promise 拒绝记日志，实例继续使用。文件动作处理失败还会显示提示。

## 组件与主题

使用 SDK 原生组件和命名插槽：按钮 `onClick`、文本 `onValueChange`、开关 `onCheckedChange`。稳定节点身份由 SDK 生成，插槽中的 Widget 同样拥有生命周期。所有组件和参数见 [Material 3 UI 系统](plugin-material3-ui.md)。图片仅为包内 PNG/JPEG/WebP。

内置图标：folder、file、home、settings、search、add、remove、delete、edit、save、refresh、close、check、info、warning、error、star、favorite、share、copy、download、upload、play、pause、stop、notification、alarm、language、link、lock、unlock、image、code、terminal、list、back、forward、expand、collapse、extension。未知名称显示默认扩展图标 `extension`。安装「插件开发示例」后进入「图标目录」，可查看全部实际图标、搜索名称与用途，以及选择复制对应 TypeScript 用法。

页面按宿主主题和窗口渲染；非法节点、属性、重复传输身份或超限会保留上一有效树并记录原因。相同插件页面不会重复叠加导航。页面没有注册 Widget 状态钩子时，宿主拒绝执行该页面实例；修改清单版本不能替代 Widget 页面注册。

## 限额与平台限制

| 资源 | 上限 |
|---|---|
| 引擎堆 / 栈 | 32 MiB；Android 栈 512 KiB，Desktop/iOS/Web Worker 栈 256 KiB |
| 时间片 / 首次入口执行 | 250 ms / 1 s |
| 在途宿主调用 / 事件队列 / 定时器 | 16 / 256 / 64 |
| UI 树 | 2000 节点、32 层、512 KiB |
| KV | 单值 1 MiB，总量 5 MiB；200 ms 防抖快照，停止时写盘 |
| 文件读 / 写 | 单次 1 MiB / 512 KiB，读取用 offset 分段 |
| 网络 | 响应 4 MiB，最多 4 并发，超时默认 30 s、最长 60 s |
| 通知 / 闹钟 | 每分钟 10 条 / 每插件 16 个，周期至少 1 分钟 |
| 定时器 / 日志 | 最小间隔 10 ms / 最近 500 条，每条 4 KiB |

超时、OOM 或引擎故障终止实例；下次需要时重建。10 分钟内 3 次异常终止会自动停用，可在管理页看日志并重新启用。无可见页面、无调用、无定时器且空闲 10 分钟时释放实例。

Web 的正式插件共享一个专用 Worker，开发实例各自使用独立 Worker，均保留引擎中断与主线程看门狗。共享 Worker 故障会使其中的正式实例失效后重建；开发暂停、故障或撤销只影响该开发实例，页面保持可交互。Web 请求受浏览器 CORS 限制；浏览器不能暴露的重定向返回 network_error，不绕过白名单。

Android、Linux/macOS/Windows x64、iOS 使用 quickjs-kt 1.0.15 原生库。Windows ARM64 没有该版本原生库，显示运行环境不可用并隐藏插件贡献点，保留数据。Android 真机与 release R8、macOS Keychain、iOS 模拟器 Keychain 及 Windows DPAPI 存储的补验已完成；iOS 真机及 macOS/Windows 安装包分发尚未验收。WASM 与 Kotlin 适配层补丁的重建说明见 `plugin/wasm/README.md`。

当前开发分支已在 Windows x64 和 macOS arm64 重建包含任务归属接口的 QuickJS JNI 库，两平台各通过 21 项 JNI 定向测试、真实图库、参考页与 Desktop 编译。macOS 另通过文件目录边界、真实引擎和 SDK 示例共 24 项插件测试，以及便携 `.app` 构建；这不代表安装包分发或旧版 macOS 已验收。macOS arm64 的目录网关按 Darwin 可变参数 ABI 调用 `openat` 和 `fcntl`，避免错误路径与崩溃。宿主构建需要 Python 3.12+、CMake、Ninja 和 JNI 头文件，Windows 另需 Zig，macOS 另需 Xcode Command Line Tools；构建及原生库路径见 `plugin/README.md`。

闹钟不是系统后台服务，只在应用进程运行期间触发；iOS/Web 后台挂起时不执行。应用关闭期间错过的闹钟在下次启动时只补一次，周期不逐次补发。插件升级、实例重建或应用重启不会清除 KV。


## 插件私有存储

正式插件独立分桶保存完整版本包、安装记录、授权、KV、启用状态和闹钟。每桶严格遵循包模式；加密桶沿用包密钥，原始自带密钥封套不保存在私有目录。加密桶仅在内存解密，不落盘明文；明文模式和开发数据直接保存明文。密文写入使用随机 nonce，AAD 绑定格式、存储身份、桶、逻辑路径和模式。SDK 仍使用 API 1，各接口编号与参数不变。

独立本机 HMAC-SHA256 密钥认证全局索引和各桶状态摘要，桶状态绑定对象摘要。索引只包含随机桶标识、模式、随机密钥引用和摘要，不暴露加密插件的清单、授权与逻辑路径。即使知道包密钥，也不能重新加密伪造本地授权。明文桶和开发数据同样验证可信摘要。

启动、重载、资源和图标、KV、页面、文件动作、通知及闹钟均检查认证链；运行中还有周期检查。桶或对象损坏会停止相关插件，认证根失败禁止全部插件执行。缺失密钥、密钥库不可用或认证失败不换钥、不回退明文、不覆盖原件。未知原始数据也不会初始化新身份。插件日志和源码诊断仅驻内存。

同签名者升级、更换加密密钥或切换模式时，先停止实例并完成 KV 写入，再生成完整新桶，最后原子提交认证索引。失败保留旧状态，提交成功后清理无引用对象与密钥。Android/Desktop 文件锁、iOS 进程互斥和 Web Locks 覆盖索引完整读改写，进程内授权摘要检查拒绝宿主之外的授权变化。

开发源码、开发构建、热更新缓存、注册表、KV 和配对数据全部明文，不要求正式密钥，但仍使用可信摘要发现篡改。

密钥与设置及 Pro 同步密钥独立。Android 使用 [KeyProtection](https://developer.android.com/reference/android/security/keystore/KeyProtection) 导入包 AES 密钥，并单独生成 HMAC 密钥；Apple 使用 Keychain，Windows 使用当前用户 DPAPI，Linux 使用 Secret Service（需 `secret-tool` 和可用会话密钥库）；Web 使用 [Web Crypto](https://www.w3.org/TR/WebCryptoAPI/) 导入不可导出的 CryptoKey 并存入 IndexedDB（需要安全上下文及 Web Locks）。

保护范围不包括管理员、进程调试、同用户密钥库访问、Web 同源脚本和完整历史备份回滚。自带密钥不向持包者隐藏代码；开发源码由作者正常维护。备份私有数据需同时保留相应平台密钥库。无法验证 Apple/Windows 等真实平台时明确登记待验收。

加密认证不提供跨重启的可信单调计数。恢复一个历史认证索引和它引用的全部对象，属于上述历史快照回滚；未变化的对象可复用，不需要再次复制。当前进程的注册表变更检测可以拒绝运行中回放，不能代替系统层面的防回滚。

平台依据：[Android Keystore](https://developer.android.com/privacy-and-security/keystore)、[Apple Keychain](https://developer.apple.com/documentation/security/keychain-services)、[Windows DPAPI](https://learn.microsoft.com/en-us/windows/win32/api/dpapi/nf-dpapi-cryptprotectdata)、[Secret Service](https://specifications.freedesktop.org/secret-service/latest/)、[Web Crypto CryptoKey](https://developer.mozilla.org/en-US/docs/Web/API/CryptoKey)。

## 宿主 SDK 与运行时模块

正式和开发构建把 `@folderspan/sdk` 及受管子路径保留为外部 import。插件包只包含业务代码、允许的普通 JavaScript 第三方依赖、插件专属资源和签名；共享 SDK、Compose 分片与类型描述由宿主提供。作者的导入方式不变，不直接导入私有 `folderspan` 桥接。

工具从实际 ESM 模块图生成签名清单的 `runtimeModules`，例如 `{"@folderspan/sdk":"1","@folderspan/sdk/compose/androidx/compose/ui/graphics/drawscope":"1.12.1-r1"}`；不能在 `plugin.config.json` 手写它。安装、开发配对和启动在执行业务入口前检查所需模块与精确 ABI，未知模块或不匹配代次均拒绝，不下载或替换为相近代次。缺少该字段的旧开发包必须重新构建，不提供旧包兼容、数据迁移或自动版本提升。

Native 与 Web 使用同一生成注册表；源码可在宿主/Worker 内缓存，模块状态仍按插件 QuickJS 实例隔离。基础 Widget 不初始化图形、图表和 Compose 声明。具体 Compose 子路径使用包级分片；`@folderspan/sdk/compose` 是显式完整入口。跨包资源代理所需类型描述由宿主按需提供，保留原声明 ID。

Web 可见页面和后台代码统一在专用 Worker 执行。 JS/Wasm 主应用共用独立链接的 JS 图形后端，QuickJS 与 Skiko 在 Worker 内使用 Wasm。同步图形查询与作者回调在 Worker 内完成；Main 只承载宿主 UI、远程位图和有界输入消息。输入消费通过异步 ACK 确认，不能回溯改变已返回的 Main 原始事件。

完整 Compose API 参考统一在文档站的「插件开发」→「组件」→「Compose API 参考」查阅。showcase 只保留运行示例、选择性源码片段与专属资源，不携带完整目录或整个 `src` 的资源副本。默认无大资源模板预算为 64 KiB，正式 showcase 预算为 192 KiB。

## 正式插件 KV 同步

正式插件的 `host.storage` 按账号自动同步，无需新增权限、清单字段或 SDK 调用；开发项目和私有文件不参与该通道。匿名与每个账号的空间独立，登录不复制匿名值。仅使用新快照，不导入旧 KV 或旧备份。云端写入沿用服务器的插件登记和账号使用资格校验；仅在本机安装签名包不会绕过这些条件，失败时保留本机值和待上传修改。

`set`、`remove`、`clear` 完成表示本地修改已接受，不代表落盘或上传完成。本地提交防抖 200 ms，提交成功后上传防抖 1 秒；前台每 60 秒拉取，后台暂停。运行中实例后续读取可取得远端更新，本机未上传修改优先，同键最终以最后成功写入服务器的操作为准。删除通过持久标记传播，`clear` 只删除本机当前可见键。

本地限制仍为单值 1 MiB、当前空间 5 MiB。包含原始键和元数据的同步 JSON 超过 64 KiB 时仅保存在本地，缩小后重新上传；其他设备可能保留上次成功上传的值。服务器每插件 100 项、每账号 1000 项，删除标记也计入额度。网络或额度失败保留本地数据，状态通过插件日志提供；该同步通道不提供端到端加密。卸载清理本机全部空间，保留云端已上传数据，重装后按当前账号恢复。
