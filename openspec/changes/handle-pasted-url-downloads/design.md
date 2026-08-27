## Context

见 `proposal.md`。当前剪贴板文字链路由 `ClipboardOpenState` 读取一次平台剪贴板并调用 `parseClipboardContent`；解析器会识别路径与任意 scheme URL，但 URL 只被记录，普通文字会落入路径候选后静默失效。Desktop/Web 的非编辑态粘贴快捷键由 `PlatformClipboardFilePasteEffect` 单独处理真实文件载荷。

移动端外部文件入口当前与目标语义不一致：Android `ShareIntentHandler` 使用 `handleSharedFilesForShare`，iOS 文档打开入口使用 `openIncomingFilesInFileShare`，两者都会写入 `FileShareState` 并打开 `FileShareScreen`。Android 仍保留 `ShareHandler.handleSharedFiles` 的系统接收磁盘实现，单文件注册为系统分享来源，多文件使用虚拟批次目录；该模式更接近本变更所需的“其他应用把文件交给 FolderSpan”语义。

下载必须覆盖 Android、Desktop、iOS、JS 和 WasmJS。原生目标可使用 Ktor 流式响应与文件系统暂存；浏览器目标受 CORS、混合内容、禁止覆盖 User-Agent、Fetch 凭据和内存/OPFS 能力限制。现有 `createNoProxyHttpClient` 面向设备与网络盘通信，不应复用其认证、证书固定或请求状态；粘贴下载需要独立且无状态的系统信任客户端。

## Goals / Non-Goals

**Goals:**

- 将一次明确的用户粘贴建模为不可重复消费的剪贴板快照，真实文件、路径、独立 URL 与普通内容按稳定优先级分流。
- 在应用级协程作用域中执行单个可取消 URL 下载，使网络和文件写入不依附 Composable 生命周期且不阻塞 UI。
- 让系统分享文件、系统文件打开入口和 URL 下载结果进入同一外部接收磁盘，并统一管理权限、临时文件与内存文件生命周期。
- 通过专用下载客户端隔离应用已有 Cookie、Authorization、设备会话、证书固定和日志敏感数据，同时允许原生端使用用户为本次任务明确填写的 Cookie。
- 对原生和浏览器平台差异提供相同的成功/回退状态，而不降低平台安全策略。

**Non-Goals:**

- 不实现通用浏览器、网页保存、HTML 资源抓取、表单登录、OAuth 流程或 JavaScript 渲染；Cookie 只能由用户为单次任务显式提供。
- 不实现并行多 URL、批量 URL、断点续传、应用重启后的下载恢复或后台系统下载服务；线程数仅用于同一文件的有界 Range 分段。
- 不把下载文件自动复制到当前目录；文件首先作为临时外部接收来源，用户再通过既有文件操作保存或复制。
- 不把纯文字、失败响应体或 HTML 页面伪装为文件。
- 不为 HTTP 下载新增 ATS 全局例外、绕过 CORS/混合内容、接受不可信证书或访问应用账号 Cookie。

## Decisions

### 1. 使用单一粘贴分发器，并只消费用户触发时的快照

新增应用级剪贴板动作分发器，输入是已经在平台允许线程读取完成的不可变快照，而不是长期观察剪贴板。分发优先级为：

1. Desktop/Web 粘贴事件携带真实文件或图片载荷时，交给现有 `ClipboardFilePasteController`；
2. 文字解析出一个或多个存在的本地路径或 `file://` 路径时，沿用打开父目录和高亮逻辑；
3. 完整文字规范化后恰好是一条独立 HTTP/HTTPS URL 时，显示本次 URL 的下载设置弹窗；用户确认后才交给 URL 下载协调器；
4. 其他文字直接进入内容弹窗。

应用内“从剪贴板打开”按钮显式创建文字/路径快照；Desktop/Web 的非编辑态快捷键从同一次 paste event 获取文件与文字表示，避免文件检测失败后再次读取已经变化的系统剪贴板。可编辑控件继续由平台处理，不进入分发器。Android/iOS 不新增剪贴板监听器；没有显式按钮或硬件快捷键事件就不会读取。

选择该方案而不是定时轮询或生命周期读取，是因为剪贴板可能包含隐私内容，而网络访问必须与可审计的用户动作一一对应。

### 2. 解析结果保留原文，并使用严格的独立 URL 分类

扩展剪贴板解析模型，使其同时保留：

- 原始文字列表和用于弹窗复制的完整原文；
- 平台文件路径；
- 已规范化的现有路径候选；
- 严格 HTTP/HTTPS URL 候选；
- 未识别文字。

URL 分类使用结构化 URL 解析而不是当前仅检查 scheme 前缀的帮助函数。候选必须只有一条非空文本、具有 `http` 或 `https` scheme、有效 host、无 user-info；URL 周围允许空白但不允许说明文字、多行 URL 或其他混合条目。查询参数和 fragment 保留给实际请求，但从日志与普通错误摘要中脱敏。

该限制牺牲了从段落中自动提取链接的便利，换取“粘贴即联网”的明确性，避免无意访问跟踪像素、说明文本里的多个端点或带凭据 URL。

### 3. 每条独立 URL 先进入一次性下载设置弹窗

URL 候选不直接联网，而是创建只存在于当前 UI 会话的 `ClipboardUrlDownloadDraft`。弹窗展示脱敏后的目标摘要和以下设置：

- 重试次数：默认 2，允许 0–5，表示首次尝试之外每个请求或分段可追加的尝试次数；
- Cookie：原生可选文本，默认空，仅本次任务使用；Web 禁用并说明浏览器不允许应用直接设置 Cookie 头且本功能固定使用 `credentials: omit`；
- User-Agent：原生默认 `FolderSpan/<version> (<platform>) ClipboardUrlDownload/1` 并允许本次覆盖；Web 只读显示“由浏览器管理”；
- 自动请求头：原生默认启用，只生成 `Accept`、与字节一致性兼容的 `Accept-Encoding` 等非敏感标准头；Web 显示由浏览器与 Fetch 共同管理的受限状态；
- 线程数：默认 1，允许 1–8；它表示同一文件的 Range 分段并发上限，不是同时下载多条 URL。

弹窗提供“下载”和“取消”。确认前不创建 HTTP 请求；关闭弹窗即丢弃 draft。Cookie 和自定义 User-Agent 在确认时复制到内存任务配置，任务结束、取消或失败后立即清空，不写配置、数据库、持久状态、崩溃上下文或日志。输入校验拒绝 CR/LF、控制字符、过长值和不合法 Cookie 片段，避免请求头注入。

自动请求头关闭时只去掉可选的应用级头；HTTP 栈必需头、平台强制头以及为了实现用户所选线程而必需的 `Range`/`If-Range` 不受该开关影响。系统永远不自动生成 Authorization、Cookie、Referer、设备指纹或用户标识。

### 4. URL 下载协调器是应用级 single-flight 状态机

新增由依赖注入容器持有的协调器，拥有独立 `SupervisorJob`、应用级作用域和 `StateFlow` 状态：`Idle`、`Configuring`、`Inspecting`、`Downloading`、`RetryWaiting`、`Succeeded`、`Fallback`、`Cancelled`。UI 只观察状态和发出确认/取消命令，不直接持有下载 Job。

原生目标在平台 IO 调度器执行响应读取与文件写入；iOS 网络请求使用 Darwin suspend 接口，文件写入切换到后台调度器；Web 使用 Fetch/Ktor 的异步通道并在分块之间让出事件循环。所有 UI 状态提交回主调度器。

同一时刻只允许一个设置 draft 或活动下载。新的 URL 粘贴不会隐式替换设置弹窗，也不会取消旧任务，而是返回 `AlreadyRunning` 反馈；用户可先关闭弹窗或取消下载再粘贴。这样避免两次粘贴争用临时目录或后一请求静默终止前一请求。

### 5. 使用专用任务级 HTTP 客户端，而不复用应用会话客户端

增加 `ClipboardUrlHttpClientFactory` 的 common API 与平台实现：

- 使用系统 TLS 信任，不使用设备发现证书捕获、证书固定或信任所有证书；
- 不安装 Cookie 存储，不读取其他客户端 Cookie，不安装账号鉴权拦截器，不设置 Authorization；原生仅可从任务内存配置读取用户明确填写的 Cookie；
- 不安装持久 HTTP cache；
- 原生请求默认设置 `FolderSpan/<version> (<platform>) ClipboardUrlDownload/1`，值只来自构建版本和粗粒度平台名；用户可为本次任务覆盖，值须通过请求头安全校验；
- JS/WasmJS 不设置浏览器禁止修改的 User-Agent，并把 Fetch credentials 设置为 `omit`，包括同源请求；
- 自动请求头启用时请求适合文件下载的 `Accept`；原生请求使用 `Accept-Encoding: identity`，不主动做透明内容解压，确保写入文件的字节、长度限制和进度一致；
- 连接、首字节、空闲读取和总任务超时由单独下载策略控制。

原生端关闭自动重定向并逐跳处理最多五次 `Location`，每一步重新验证 HTTP/HTTPS scheme 与无 user-info。任务 Cookie 只发送给与初始 URL 同源的请求，遇到跨源重定向必须移除；自定义 User-Agent 可继续使用，但不得从响应派生新凭据。浏览器对跨域手动重定向可能返回 opaque redirect，因此 Web 使用浏览器受限的自动重定向；只有能通过 CORS 读取的最终响应才可发布，并验证可观察的最终 URL 仍为 HTTP/HTTPS。

Web 不携带 Cookie，原生也不借用应用会话；需要登录态的链接只有在服务端接受用户为本次任务明确提供的 Cookie 时才可能成功。该 Cookie 不从浏览器或其他客户端提取，也不由 `Set-Cookie` 更新。

### 6. 单线程一次 GET，多线程使用 Range GET 探测并安全回退

不使用 HEAD 预检，因为大量对象存储、重定向服务和下载端点不支持 HEAD，且 HEAD/GET 元数据可能不一致。线程数为 1 时，协调器发起一次 GET 并直接流式下载。线程数大于 1 时，首个 GET 携带小范围 `Range`：若服务器返回 `200` 或没有可用的稳定校验标识，则继续或重新以单线程完整 GET 下载；只有返回有效 `206`、可验证 `Content-Range`、已知总长度且具有强 ETag 或可接受的 Last-Modified 时才创建并行分段。

在读取或发布响应体前完成：

- 最终状态必须为 `2xx`；
- `Content-Disposition: attachment` 始终可作为文件；
- 未声明 attachment 时，`text/html` 与 `application/xhtml+xml` 进入回退；
- 其他明确内容类型可下载；
- 缺少内容类型时，最终 URL 必须提供非空文件名路径段。

完整响应必须提供有效 `Content-Length`；多线程 Range 探测也可以通过有效 `Content-Range` 的总长度确认文件大小。若探测回退后的完整响应仍无法确认总大小，协调器在读取和发布响应体前失败并进入内容回退。下载器不再设置原生或 Web 的固定文件大小上限，下载策略只集中持有分块大小、超时和重定向限制；传输期间持续验证实际接收字节不得超过已确认总大小，结束时必须完全一致。服务器未遵循 identity 编码而导致字节数不一致时不发布文件。

并行模式把总长度划分为最多八个不重叠范围，每段请求携带 `Range` 和 `If-Range`，分别写入独立片段并验证状态、范围、总长度与校验标识。任一请求返回整文件、版本改变或范围不一致时取消所有片段、清理片段并回退单线程；发布前按顺序合并并复核总字节数。线程只是同一任务内部并发，协调器仍保持 single-flight。

重试仅覆盖传输中断、读取超时、`408`、`429` 和 `5xx`，使用指数退避、抖动与有上限的 `Retry-After`；证书失败、取消、设置错误、缺少总大小、`401`、`403`、其他不可恢复 `4xx` 和内容分类失败不重试。每个单线程请求或分段独立使用弹窗选择的 0–5 次额外尝试，任务状态显示当前尝试；重试不突破总任务超时或已确认的总长度。

文件名按 RFC 兼容顺序解析 `filename*`、`filename`、最终 URL path、MIME 扩展和时间戳兜底。名称经过 Unicode 规范化、控制字符/分隔符移除、`.`/`..` 拒绝、长度限制和批次内冲突改名。

### 7. 先写 staging，完成后再发布外部接收来源

每次下载创建唯一 staging 批次：

- Android/Desktop/iOS 在应用缓存或既有外部文件暂存根下写入 `<name>.part`；并行时先写 `<name>.part.<index>`，校验后按顺序合并到主 `.part`，完成长度校验后原子改名为最终名称；
- JS/WasmJS 分块写入 `WebInMemoryFileStore` 或当前可用的浏览器文件系统暂存适配器，完成前不向文件浏览器注册最终路径；
- 任意异常、取消、缺少总大小、长度不一致或不可下载响应都删除整个批次；
- 成功后形成包含文件元数据和资源 lease 的 `ExternalReceiveBatch`。

选择 staging + 发布，而不是直接写用户当前目录，是为了避免名称冲突、权限变化和失败残留，同时保持“接收外部文件”而不是“粘贴复制文件”的产品语义。

### 8. 抽取统一外部文件接收协调器，替代 FileShare 页面路由

新增 common `ExternalFileReceiveCoordinator`，接收已规范化批次：逻辑路径、名称、大小、内容类型、来源类型和 release callback。协调器把批次注册到专用系统接收 desk/registry，并通过 `FileState` 打开文件浏览上下文：

- 单文件直接作为接收来源显示；
- 多文件使用唯一虚拟批次目录并保留顺序、过滤不可读取项、按来源标识去重；
- Android `content://` 保留 ContentResolver 读取适配与 URI 授权；
- iOS 保留 security-scoped URL，直到接收上下文和派生操作不再引用；
- URL 下载临时文件与 Web 内存条目通过同一个 registry 提供读取；
- Desktop 外部路径可以直接引用，但仍通过统一批次模型进入。

`ShareIntentHandler` 和 iOS 文档/分享扩展入口改为调用该协调器，不再调用 `openIncomingFilesInFileShare`。URL 下载协调器成功后也只提交 `ExternalReceiveBatch`。`FileShareState`、分享列表合并和 `FileShareScreen` 不参与接收流程。

资源 registry 使用 producer + consumer 引用计数：接收上下文、预览和复制/保存任务分别持有引用；最后一个引用释放时调用平台 release callback。应用 teardown 释放所有未绑定资源并清理孤立 staging 批次。

### 9. 设置弹窗与回退弹窗由同一剪贴板状态持有

独立 URL 先发布 `ClipboardUrlDownloadDraft` 并显示设置弹窗；普通内容或混合 URL 直接发布 `ClipboardContentFallback`。当用户确认后的 URL 检测、下载、重试耗尽或平台策略失败时，也发布 fallback：完整原文、稳定错误类别和可选的脱敏摘要。Compose 内容弹窗使用滚动容器与可选择文本，按钮为“复制”和“关闭”；复制复用现有跨平台 `writeClipboardText` 并显示结果反馈。

日志只记录动作来源、条目类型/数量/长度、URL scheme、脱敏 host 分类、选择的重试/线程数量、是否提供任务 Cookie/自定义 User-Agent、下载字节数和稳定错误代码。不得记录正文、完整路径、URL query/fragment、Location、Cookie、User-Agent 值、响应正文或临时签名。

## Risks / Trade-offs

- [系统分享文件从 FileShare 页面迁移会改变现有用户流程] → 在同一变更中更新 Android/iOS 入口、导航测试和说明；保留纯文字系统分享的现有行为，并确保分享列表完全不变。
- [HTML/内容类型错误可能造成误判] → attachment 优先，内联 HTML 明确回退，缺少类型时要求最终 URL 文件名；只有总大小明确且完整校验通过的内容才进入临时接收 desk。
- [粘贴 URL 可访问本机或局域网服务] → 只接受单条明确用户粘贴并要求设置弹窗二次确认、GET-only、严格重定向与超时；自动头不注入 Authorization/Referer，任务 Cookie 仅同源发送。不从普通文字自动提取 URL。局域网 HTTP 仍由平台策略决定，以保留文件管理器使用场景。
- [取消固定上限后大文件可能耗尽磁盘或浏览器内存] → 必须先确认总大小，采用唯一 staging、流式写入、超时、取消与失败清理；实际可下载大小由平台存储或浏览器内存能力决定，资源不足时安全失败且不发布文件。
- [浏览器无法像原生端一样控制 User-Agent、重定向和跨域响应] → Web 明确依赖浏览器行为，只在可通过 CORS 读取最终响应时发布，否则统一回退。
- [临时来源提前释放导致后续复制失败] → 外部接收 registry 对界面与派生任务实施引用计数，并为异常路径和 teardown 增加资源生命周期测试。
- [任务 Cookie 或自定义 User-Agent 泄露] → 只存内存、禁止日志与持久化、校验控制字符、Cookie 限制为初始同源且跨源重定向清除；Web 保持 credentials omit。
- [多线程分段拼接到不同版本内容] → 仅在范围响应、总长度和强校验标识可验证时启用，所有片段携带 If-Range；任何不一致都清理并回退单线程。
- [平台线程模型差异造成 UI 卡顿或并发清理竞态] → 剪贴板读取限定平台线程，网络/写入使用应用级后台作用域，所有状态转换串行化，release callback 设计为幂等。

## Migration Plan

1. 先引入纯模型、严格 URL 解析、下载设置校验、下载响应分类、重试/分段策略和脱敏日志测试，不连接 UI 或平台入口。
2. 实现专用 HTTP 客户端与 native/Web staging 适配器，通过模拟引擎验证默认/自定义 User-Agent、任务 Cookie 同源边界、自动请求头、重试、分段回退、重定向、大小、取消和清理。
3. 引入统一外部文件接收协调器，将 Android/iOS 系统文件入口从 `FileShareState` 路由迁移到接收 desk，并验证单文件、多文件及权限生命周期。
4. 接入应用内“从剪贴板打开”和 Desktop/Web 非编辑态快捷键分流，随后增加下载设置、重试/进度/取消 UI 与内容回退弹窗。
5. 迁移完成后删除或停用仅用于把外部入口送入 `FileShareScreen` 的桥接代码；保留真正用于分享页拖放的 `openIncomingFilesInFileShare` 用途。
6. 发布前执行所有平台编译、共享单元测试、Android 入口测试、Desktop/Web 粘贴测试和 iOS 构建验证。

回滚时可先把 Android/iOS 系统入口恢复到旧路由并关闭 URL 分发开关；专用下载客户端与 staging 批次没有持久业务数据，清理暂存根即可，不需要数据库迁移。
