# Design

## Context

动机和范围见 [proposal.md](proposal.md)，行为合同见 [增量规格](specs/plugin-developer-tooling/spec.md)。用户已选择本机交互终端场景，允许配合浏览器；首版直接使用现有账号接口，避免把新授权服务作为发布前置条件。

当前 `plugin/tooling` 是独立 `plugin` 仓库的一部分。CLI 已有创建、开发、正式构建和密钥命令；`buildProject` 已支持捕获输入、严格检查、P-256 签名和包摘要，`ws`、`fflate` 已安装。`captureInputs` 排除所有点文件、不保存空目录，其 fingerprint 也不是平台规范清单摘要，不能直接用作完整上传源码。

契约核对基线为本机后端 `/home/webb/FolderSpanProjects/folder-span` 的 `services/user/user.api`、`docs/common/api_request_rules.md`、`services/plugin/definition/developer.api`、`docs/services/plugin_project_sync.md` 和发布 HTTP 样例。工程同步文档包含历史实现记录，采用当前 `branchId`、`worktreeEpoch`、投影确认和公开 REST 字段，不使用旧 `/revisions`、旧提交写入或 OSS 内部路径。Studio 的 `src/platform/api.ts`、`publishing.ts`、`manifest.ts`、`sync.ts` 是互操作参考，不直接引入其 IndexedDB、Worker 和浏览器状态。

## Goals / Non-Goals

**Goals:** 在单次终端命令生命周期内固定输入、确认云端版本、上传及送审，失败后能够核对同一操作；账号认证、包作者签名和工程租约分别管理。

**Non-Goals:** 不建立通用平台 SDK、后台常驻同步器或新状态框架；不复制 Studio 编辑器、版本控制界面、浏览器授权服务或审批能力。源码留存证明输入关联，不宣称云端已经重建或在真实宿主运行该包。

## Decisions

### 1. 命令及登录采用现有协议

平台命令默认使用 `https://api.folderspan.com`，可用共同的 `--api <HTTPS origin>` 选择已知环境；校验 URL 不含账号、路径、查询或 fragment。参数处理使用 Node 标准能力，平台代码只由相关命令加载，既有本地命令无需读取账号文件或访问平台。

| 命令 | 行为 |
| --- | --- |
| `folderspan login` | 交互输入邮箱和隐藏密码，调用 `/api/v1/user/login`；取消时恢复终端状态 |
| `folderspan whoami` | 必要时刷新令牌，再读取本人资料，不只打印缓存 |
| `folderspan logout` | 移除所选 origin 的本机令牌，不清理工程或其他环境会话 |
| `folderspan publish --metadata publish.json` | 读取补充资料，固定、构建并提交一次发布 |
| `folderspan publish --resume <attemptId>` | 核对并继续原固定发布，忽略后续工程和资料编辑 |
| `folderspan publish-status <submissionId>` | 读取本人候选及当前商城发布指针，输出两种状态 |

`publish` 沿用 `--signing-key`、`--encryption`、`--key` 覆盖插件配置，并增加可选 `--project <projectId>` 用于首次显式绑定。`--metadata` 为普通发布的必填项，恢复时只读取原记录。插件 ID、SemVer、签名和加密仍来自现有构建合同；不在发布资料文件重复声明插件身份。

选择终端邮箱密码而非浏览器授权，是因为前者已有接口，且满足本机终端范围。注册、找回密码及审核结果可通过可信网页辅助；不提取浏览器 cookie、复制 Studio 令牌，也不打印携带令牌的 URL。不增加明文 `--password`、密码环境变量或 CI 登录模式。

### 2. 本机凭据与请求认证分离

凭据目录使用系统当前用户配置目录：POSIX 显式设置绝对路径 `XDG_CONFIG_HOME` 时优先采用；默认 Linux 使用 `~/.config`、macOS 使用用户 Application Support，Windows 使用当前用户 AppData。按 API origin 的稳定摘要存放会话，成功校验账号及返回字段后原子替换；失败登录保留原有效记录。POSIX 目录为 0700、文件为 0600；Windows 校验当前用户目录 ACL，不把文件 mode 视为 ACL 保证。拒绝符号链接及无法可靠限制访问的存储位置，无法保护时明确失败。

会话只包含 origin、账号 UUID、access/refresh token、到期时间及设备标识。稳定 device key 在同一安装的登录和刷新间复用，退出清除令牌后仍可保留非秘密设备标识，避免反复注册新设备。使用后端接受的 CLI/桌面设备身份，不冒充可执行插件安装任务的运行端设备。登录设备配额及服务端撤销继续由账号服务决定。

刷新采用现有 `/api/v1/user/token/refresh`，同一凭据记录的读取、刷新和写入串行化，避免多个进程把轮换后的令牌覆盖。认证失效停止并提示重登；权限不足、网络故障或 503 不触发无限刷新。`logout` 不伪造服务端注销接口，清理失败不得报告成功。

平台请求使用 Node `fetch`、`node:crypto` 等标准能力，复用当前 Bearer/HMAC-SHA256 协议：签名覆盖大写方法、路径、规范查询串、最终正文 SHA-256、时间戳和 nonce。JSON 序列化及二进制字节在签名前固定；传输重试更新 nonce，业务 requestId 和正文保持不变。不内置 AppSecret、不发送 `X-User-UUID` 或网关内部凭据，不跟随重定向或关闭 TLS 校验。令牌、私钥及租约不进入日志。

### 3. 源码快照复用构建规则，使用平台清单摘要

源码采集遵循平台路径、大小、条目、凭据及保留目录规则，保留项目文件、二进制、显式空目录和无凭据 `.npmrc`，排除 `node_modules`、`dist`、`.git`、`.folderspan`、配对资料、配置指定密钥及专用密钥后缀。其他候选文件出现私钥格式或已知凭据内容时拒绝发布；含 npm 认证字段或带凭据 URL 的 `.npmrc` 同样失败，不静默删除令牌后上传另一份内容。图片和发布资料也先捕获原字节，再进入上传流程。

保持 `captureInputs` 对既有本地构建的含义，仅做发布需要的最小复用或扩展，使编译项目输入能从已固定源码中产生；不要为了上传点文件改变普通资源打包与私钥排除规则。固定阶段再次核对项目是否变化，捕获不一致则在云端写入前失败；固定成功后后续编辑不改变原尝试。普通第三方依赖继续按现有本地构建规则处理，保留依赖声明和锁文件，不上传 `node_modules` 或声称完全可复现构建。

平台清单的 files/directories 按规范路径顺序排列，文件键为 path、sha256、size，外层为 files、directories；按当前 Go JSON 转义规则生成 UTF-8 内容并取 SHA-256。服务端 `updatedAt`、`syncedAt` 不参与内容摘要。复用 Studio 和后端的中文、特殊字符、空文件、空目录测试向量；明确区分构建 fingerprint、源码清单摘要、源码 ZIP 摘要与安装包摘要。

### 4. 工程绑定及单次同步使用现有房间

在 `.folderspan/platform.json` 按 origin、账号保存本地项目的云端 projectId 和最近确认的 revision、syncedAt、branchId、worktreeEpoch、清单摘要。它与现有 `.folderspan/project.json` 的本地开发身份分开，不携带 token、密钥或可恢复租约。不按 manifest.id 或名称猜测工程；无绑定时创建新工程，并在请求前保存稳定创建 requestId 和正文。

`--project` 仅用于作者明确选择本人既有工程。首次关联在持有房间后读取完整权威基线并展示目标、分支和文件增删改摘要，交互确认后才写入；取消不上传源码。后续发布比较本地最后确认基线，发现云端有不同内容或上下文变更时停止，不用最新服务端版本替换旧基线强制重试。回收站工程和未初始化分支给出明确提示，不自动恢复、切分支或创建版本提交。

发布短期连接使用现有 `ws`：申请 room-ticket，连接 `/api/v1/plugins/connect/projects/ws`，五秒内首帧认证，等待 connected，按服务端合同心跳持有工程租约。工程占用直接报错，不提供抢占。WebSocket 只承担房间生命周期，内容采用现有 HTTP 预留、缺失文件分块、commit 三步，避免复刻浏览器持续同步队列。

HTTP 写入绑定 `X-Project-Lease`、`X-Project-Generation`、baseRevision、baseSyncedAt、branchId、worktreeEpoch。按缺失文件和确认偏移顺序上传，每块不超过现有 1 MiB 上限。检查返回工程身份、清单摘要及 `projectionApplied`；服务端未确认当前快照时不得上传产物。连接丢失停止新写入，显式恢复重新取房间并核对原基线，不重用旧租约。

所有退出路径统一释放本命令的房间、计时器、网络及临时资源。只释放匹配的租约，不能影响其他进程。发布成功前后的云端工程、已确认源码和孤儿产物不作自动破坏性补偿。

### 5. 公开资料、本机签名及候选提交

发布过程按以下顺序执行，在云端写入前完成资料校验和本机构建，减少无效上传：

```text
验证账号与输入 → 固定源码、资料及媒体 → 本机正式构建和签名
    → 创建或核对绑定 → 获取房间 → 同步并确认固定源码
    → 上传固定媒体和安装包 → 提交不可变候选 → 记录结果并释放房间
```

`publish.json` 对应现有公开资料：name/summary/description 可从插件配置带入并显式覆盖商城文案，另含 changelog、customText、categoryId、tagIds、free、priceMinor、currency、platforms 和宿主版本范围。本地文件字段为可选 `iconFile`、`screenshotFiles`，相对资料文件解析，只读取工程内普通文件，不接受远程 URL、越界或符号链接。

金额直接用安全整数 CNY 分；免费必须为 0，付费必须为正，不引入浮点金额转换。分类和标签以现有目录 API 校验，平台使用当前后端枚举。PNG/JPEG 媒体最多 5 MiB、截图最多八张；安装包最大 20 MiB，其他条目和展开限制继续服从现有构建规则。配置图标为允许的 PNG/JPEG 时可沿用；内置或 WebP 图标不引入新转换依赖，提示作者可提供商城 PNG/JPEG，未提供时使用后端允许的空图标身份。

包仍调用现有 `buildProject`、签名及封套代码；商城仅允许 none/embedded-key，保留本地 build 的 external-key。签名身份缺失不自动生成，服务端作者绑定失败不能重签成另一身份。上传 query 携带准确的 projectId、projectRevision、branchId、worktreeEpoch、sourceManifestSha256、kind、requestId；检查产物 ready、固定 source、包摘要、大小、插件 ID、版本及签名身份。引用已确认 artifactId 和媒体 ID 提交 `{artifactId, requestId, snapshot}`，不用源码 ZIP 或当前草稿替代包来源。

真实部署会省略候选资料中的默认 `categoryId: 0` 与空 `tagIds`。响应核对仅对这两个可省略字段补默认值，再逐项比较原固定资料；其他字段缺失或不一致仍失败。首次联调出现响应不确定后，使用原 requestId 恢复并核对同一候选，不能重新送审另一份。

### 6. 恢复保存固定请求，不重新加密

`.folderspan/publish/<attemptId>/` 保存受当前用户保护的恢复资料：账号/origin、项目及版本上下文、各步骤 requestId、固定源码与清单、资料及媒体原字节、原签名包、摘要和已确认的 uploadId/artifactId/submissionId。原子记录先落盘再发送对应写入。只保存恢复必需内容，不保存密码、访问令牌、作者私钥或房间票据。

同一目录的发布执行互斥；普通 publish 仅在账号、源码清单、资料/媒体摘要、构建选项和签名公钥指纹均相同时复用未完成尝试，不能只按插件 ID 或 SemVer 匹配。显式 `--resume` 只使用原记录，并在终端展示其原插件版本和源码摘要，不混入当前工程变化。校验缓存摘要后从最后确认步骤核对或继续；响应不确定时使用原操作身份查询或重试，不能生成新 requestId“修复”未知结果。

已经冻结的原 artifact/candidate 先验证其自身不可变来源，不因当前草稿已改变而替换它。仍需同步或新上传时重新获取租约并核对原工程上下文；上下文不匹配则停止。embedded-key 包必须复用原加密字节，不能重建随机 nonce 后沿用旧 requestId。恢复资料缺失或损坏时报告限制并保留现场，不拿当前工程凑成旧请求。

完成后保留必要工程绑定及候选收据，清理本次可重建的本机源码、媒体和包恢复缓存；失败保留缓存及恢复命令。云端未引用对象交由现有回收机制处理，CLI 不自动删除工程、发布或旧版本。

### 7. 审核结果与本地输出

提交被服务端接受时退出码为 0，输出“已送审”、候选 ID、manifest.id、SemVer 和实际 reviewState。`publish-status` 查询本人候选，再独立读取商城详情；仅当 publishedSnapshotId 等于所查候选身份时标记该候选当前上架。approved、旧版本在线、已下架、字段缺失或线上查询失败分别展示，不互相推断。查询操作成功可返回 0，即使业务状态是 rejected；网络或权限错误返回非零。

CLI 保留后端状态、业务码和 messageKey，区分认证、权限、冲突、配额、敏感内容拒绝和依赖故障，避免将所有 401 当成可刷新的过期会话。新增操作提示使用简体中文并附必要机器身份；既有本地命令输出不整体重写。请求使用 `Accept-Language: zh-CN`，语言不参与签名；用户资料、源码和审核原文不自动翻译。

公开文本检测继续由后端工程名 block、发布资料 review 及人工审核负责，故障关闭。CLI 不增加词库或直连敏感 RPC；本地的路径、凭据和包检查与自然语言审核分开。

## Risks / Trade-offs

- [发布保存私有源码并占用云端额度] → 帮助与首次发布提示说明保存范围，上传前检查凭据，配额失败保留本地数据，不自动腾空间。
- [CLI 与 Studio 同时编辑或异常断线] → 独占房间、原版本围栏和已应用投影确认；异常退出可能等待现有约三十秒租约到期，不抢占。
- [轮换令牌或发布缓存被并发进程覆盖] → 受保护目录、互斥更新、原子替换与恢复摘要校验；无法保护时失败。
- [重试生成不同加密包或重复候选] → 在发送前保存原始字节和每步请求身份，重新获取传输 nonce 而非重建业务操作。
- [完整源码采集改变既有构建行为] → 保持既有输入与资源排除合同，单独验证点文件、空目录及密钥隔离，不改变包格式或 SDK ABI。
- [同为 0.1.0 的安装包不是当前源码] → 记录实际分发包摘要和锁文件完整性，执行打包后真实安装命令验证，不把源码测试等同于分发通过。

## Migration Plan

1. 按当前实际后端部署核对协议与测试向量，先实现平台认证和受保护本机状态，再接入固定快照、单次房间同步、上传与送审恢复。
2. 在 `plugin/tooling` 运行现有测试和新增协议/恢复测试，以临时目录和运行时生成的密钥为夹具；使用测试平台验证真实 CLI 子进程退出和资源清理。
3. 验证新打包后的实际安装副本，并按改动范围验证 Studio 的 `prepare-sdk` 编译适配、签名互操作及公开文档。工具、SDK 保持当前开发版本 0.1.0，插件 API 与封套不变；实施时若发布事实已变化，先重新确认版本策略。
4. 在已授权测试账号及环境完成登录、首次及更新送审、恢复、浏览器读取同一候选和正常退出的真实联合验收。模拟 API、Node 构建或 CLI 验签不作为真实宿主安装运行通过的证据。
5. 回退时恢复上一工具分发版本，旧本地命令继续可用；凭据和恢复数据保留给用户显式清理，不删除云端工程、固定来源、候选或线上发布。首版不迁移现有本地开发身份文件。
