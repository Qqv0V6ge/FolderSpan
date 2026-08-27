## Why

当前“从剪贴板打开”只会解析本地路径并记录 URL，普通文字在无法解析为路径时会静默结束；用户无法通过一次主动粘贴配置并下载 HTTP/HTTPS 文件，也无法查看和复制未识别内容。需要把主动粘贴扩展为可预测、可取消且凭据边界明确的内容分流入口。

## What Changes

- 仅在用户主动执行应用内剪贴板粘贴操作，或 Desktop/Web 文件浏览区域收到非编辑态 `Ctrl+V` / `Cmd+V` 时读取剪贴板并启动 URL 检测；不监听剪贴板变化，不在启动、前台恢复或外部文字分享时自动请求网络。
- 保留真实剪贴板文件粘贴与既有本地路径打开行为；仅当文本是单独一条有效 HTTP/HTTPS URL 时显示下载设置弹窗，用户确认后才请求网络；混合内容、多条 URL 和普通文字不发起网络请求。
- 下载设置弹窗提供重试次数、Cookie、User-Agent、自动请求头和下载线程数；原生平台使用安全默认值并允许本次任务覆盖，Web 对浏览器禁止控制的 Cookie、User-Agent 和部分请求头显示受限状态。
- 使用独立、可取消的后台下载任务完成响应检测、文件总大小确认、可用时的分段并行下载、临时文件发布和失败清理；服务器不支持安全的 Range 分段时自动回退单线程，仍无法确认总大小时不下载。
- 下载客户端不读取或复用应用已有 Cookie、Authorization 等会话凭据；用户手动填写的 Cookie 仅用于本次原生下载、仅发送给初始同源目标且不持久化，响应 `Set-Cookie` 也不保存；Web 请求继续使用 `credentials: omit`。
- 下载成功的文件进入统一的外部文件接收上下文，在文件浏览器中作为其他应用交给 FolderSpan 的文件处理，不进入 `FileShareScreen`，也不加入 `FileShareState`。
- **BREAKING**：Android/iOS 从其他应用接收文件时不再强制打开 `FileShareScreen`，而与粘贴 URL 下载结果一起进入外部文件接收上下文。
- 无法识别、不能下载或被平台策略阻止的内容显示可滚动、可选择的原文弹窗，并提供复制与关闭操作；日志不记录完整剪贴板正文、URL 查询参数或响应敏感信息。

## Capabilities

### New Capabilities

- `pasted-url-downloads`: 定义主动粘贴的 HTTP/HTTPS 判定、下载设置确认、重试、任务级 Cookie/User-Agent、自动请求头、线程控制、总大小确认、后台流式下载、取消和临时资源生命周期。
- `receive-external-files`: 定义系统分享文件与粘贴 URL 下载文件统一进入文件浏览器外部接收上下文的行为。

### Modified Capabilities

- `open-clipboard-items`: 将 URL 日志行为扩展为主动粘贴分流，并为未识别或下载失败内容增加可复制弹窗。
- `paste-clipboard-files`: Desktop/Web 非编辑态粘贴在没有真实文件载荷时转交文本剪贴板分流，同时继续避免把文本 URL 当作当前目录文件复制任务。

## Impact

- 影响共享剪贴板解析与抽屉入口、Desktop/Web 粘贴快捷键分发、Android `ACTION_SEND`/`ACTION_SEND_MULTIPLE`、iOS 文档/分享扩展接收入口，以及 `FileState` 的外部接收磁盘/虚拟目录导航。
- 新增跨平台 URL 下载协调器、专用 Ktor 客户端配置、平台临时文件或 Web 内存文件适配、下载设置/进度状态与内容回退弹窗。
- 需要调整现有 `ShareIntentHandler`、iOS 外部文件打开协调器与相关 OpenSpec 行为测试，避免继续写入 `FileShareState`。
- 不新增服务端 API；下载只访问用户主动粘贴的 HTTP/HTTPS 地址，并继续受系统 TLS、ATS、CORS、混合内容和明文传输策略约束。
