## 1. 剪贴板快照与内容分流

- [x] 1.1 扩展剪贴板解析模型以保留完整原文、真实文件载荷、现有路径候选、严格 HTTP/HTTPS URL 候选和未识别内容，并确保 URL 查询参数与片段不进入日志
- [x] 1.2 实现单条独立 HTTP/HTTPS URL 的结构化校验，拒绝 user-info、混合文字、多条 URL 和其他 scheme，并为边界输入补充 commonTest
- [x] 1.3 实现只消费一次用户触发快照的分发器，按“真实文件、现有路径、独立 URL、内容弹窗”的优先级路由
- [x] 1.4 将应用内“从剪贴板打开”接入快照分发器，并验证启动、恢复前台、剪贴板变化及外部纯文字分享均不会读取剪贴板或触发网络
- [x] 1.5 调整 Desktop/Web 非编辑态粘贴事件，使真实文件优先、无文件时复用同一事件的文字快照，并保留可编辑控件的系统默认粘贴

## 2. 下载草稿、设置与状态模型

- [x] 2.1 定义仅存内存的 `ClipboardUrlDownloadDraft`、任务配置、平台能力和 `Idle/Configuring/Inspecting/Downloading/RetryWaiting/Succeeded/Fallback/Cancelled` 状态
- [x] 2.2 实现重试默认 2 且范围 0–5、线程默认 1 且范围 1–8，以及 Cookie/User-Agent 长度、控制字符和请求头注入校验
- [x] 2.3 实现 single-flight 协调规则，使设置弹窗或下载任务存在时第二次 URL 粘贴返回 `AlreadyRunning`，且关闭草稿、取消或结束任务后清除敏感配置
- [x] 2.4 为草稿确认、取消、非法设置、状态转换、敏感字段清除和 single-flight 行为补充共享单元测试

## 3. 专用 HTTP 请求与安全边界

- [x] 3.1 定义 `ClipboardUrlHttpClientFactory` common API 和可注入下载策略，隔离现有应用会话客户端、Cookie 存储、Authorization 拦截器、持久缓存及自定义信任逻辑
- [x] 3.2 实现 Android、Desktop 和 iOS 客户端：默认 `FolderSpan/<version> (<platform>) ClipboardUrlDownload/1`，允许本次 User-Agent/Cookie，使用系统 TLS 且不持久化 `Set-Cookie`
- [x] 3.3 实现 JS/WasmJS 客户端：由浏览器管理 User-Agent 和受限请求头、固定 `credentials: omit`，并保持 CORS、混合内容和浏览器重定向策略
- [x] 3.4 实现自动请求头开关：启用时只添加非敏感下载头，禁用时保留协议栈强制头和 Range 校验必需头，任何模式均不自动注入 Authorization、Cookie 或 Referer
- [x] 3.5 实现原生逐跳最多五次重定向校验，并保证任务 Cookie 只发往初始同源、跨源重定向清除 Cookie；Web 验证可观察的最终 HTTP/HTTPS URL
- [x] 3.6 使用 Ktor MockEngine 或等价平台测试验证默认/自定义 User-Agent、Cookie 同源边界、无现有凭据、无 `Set-Cookie` 持久化、自动请求头与重定向限制

## 4. 响应判定、重试与多线程下载

- [x] 4.1 实现 GET 响应分类器，接受 `2xx` 附件、非 HTML 内容和具有可用 URL 文件名的无类型响应，并将 HTML、认证失败和其他失败映射到稳定错误类别
- [x] 4.2 实现安全文件名解析与清洗，依次支持 `filename*`、`filename`、最终 URL 路径、MIME 扩展和时间戳兜底
- [x] 4.3 实现可恢复失败重试策略，只重试传输中断、读取超时、`408`、`429` 和 `5xx`，使用有界退避、抖动及受限 `Retry-After`
- [x] 4.4 实现线程数大于 1 时的 Range GET 探测、分段规划和 `If-Range` 一致性校验，仅在有效 `206`、已知总长度和稳定校验标识下并行
- [x] 4.5 实现分段范围、总长度和响应版本验证；服务器忽略 Range、版本变化或片段不一致时取消片段、清理并回退单线程
- [x] 4.6 实现应用级 `SupervisorJob` 下载协调器，在原生 IO 调度器执行网络/文件工作，在 Web 异步分块让出事件循环，并把 UI 状态串行提交到主线程
- [x] 4.7 为响应分类、文件名、可重试/不可重试错误、重试耗尽、Range 成功、Range 回退、片段版本冲突、取消和第二次粘贴补充确定性测试

## 5. 流式暂存、长度校验与清理

- [x] 5.1 实现原生唯一 staging 批次、单线程 `.part` 流式写入、分段 `.part.<index>` 合并、总长度复核和最终原子发布
- [x] 5.2 实现 JS/WasmJS 的 Web 内存或浏览器文件系统暂存适配器，完成前不注册最终文件，并在平台实际容量不足时安全失败
- [x] 5.3 要求从有效 Content-Length 或 Content-Range 确认总大小，移除原生/Web 固定大小上限，保留连接/首字节/空闲/总任务超时、长度一致性校验和下载进度统计
- [x] 5.4 确保网络错误、不可下载响应、无法确认总大小、重试耗尽、取消、长度不一致、分段回退和应用 teardown 均清理部分文件、片段与内存条目
- [x] 5.5 为缺少总大小拒绝、已知大小不受固定阈值预拒绝、Content-Range 总大小、合并顺序、原子发布、取消竞态和所有失败路径的孤立暂存清理补充测试

## 6. 统一外部文件接收上下文

- [x] 6.1 定义 `ExternalReceiveBatch`、接收条目、来源类型和幂等 release callback，并实现 producer/consumer 引用计数 registry
- [x] 6.2 将接收批次接入 `FileState` 的专用外部接收 desk/虚拟目录，支持单文件、多文件、输入顺序、来源去重及缺失元数据兜底
- [x] 6.3 将 URL 下载成功结果连同暂存资源 lease 提交给外部接收协调器，且不写入 `FileShareState` 或导航到 `FileShareScreen`
- [x] 6.4 将 Android `ACTION_SEND`/`ACTION_SEND_MULTIPLE` 文件入口迁移到外部接收协调器，保留 `content://` 读取和 URI 授权生命周期
- [x] 6.5 将 iOS 文档打开及分享扩展文件入口迁移到外部接收协调器，并在所有消费者释放前维持 security-scoped URL
- [x] 6.6 接入 Desktop 外部路径与 Web 内存文件来源，并确保其他应用分享的纯文字及失败 URL 不创建伪文件条目
- [x] 6.7 为单/多文件、不可读条目、重复来源、分享列表不变、权限/临时资源持有与释放补充导航和生命周期测试

## 7. Compose 弹窗与用户反馈

- [x] 7.1 实现 URL 下载设置弹窗，提供重试、Cookie、User-Agent、自动请求头、线程数、下载和取消，并显示字段级校验错误
- [x] 7.2 根据平台能力调整设置弹窗：原生允许任务级 Cookie/User-Agent，Web 禁用不可控字段并明确浏览器限制
- [x] 7.3 实现下载进度、当前尝试、单线程回退、已有任务、取消、失败和成功交付反馈，并保持界面在下载期间可交互
- [x] 7.4 实现普通/混合内容及下载失败的滚动可选择原文弹窗，提供复制、关闭和脱敏失败原因
- [x] 7.5 添加并接入所有平台所需的本地化字符串、无障碍标签、焦点顺序和敏感输入的合理显示方式
- [x] 7.6 添加 Compose UI/状态测试，覆盖确认前零请求、设置修改、取消、Web 受限字段、复制原文和下载中取消

## 8. 验证与收尾

- [x] 8.1 审计日志、异常与崩溃上下文，确认不包含剪贴板原文、完整路径、URL query/fragment、Location、Cookie、User-Agent 值、响应正文或临时签名
- [x] 8.2 运行 `:core:jvmTest` 与 `:app:shared:jvmTest`，修复共享解析、下载策略、接收上下文和 UI 测试失败
- [ ] 8.3 构建 Android Debug、Desktop JVM、Web JS/WasmJS，并在可用环境中验证 iOS 编译及平台实际粘贴/分享入口
- [ ] 8.4 手工验证原生单线程、多线程、重试、任务 Cookie/User-Agent、自动请求头开关、跨源重定向清除 Cookie，以及 Web CORS/凭据限制提示
- [x] 8.5 删除或停用仅用于把系统外部文件送入 `FileShareScreen` 的旧桥接调用，同时保留分享页面自身导入文件的合法用途
