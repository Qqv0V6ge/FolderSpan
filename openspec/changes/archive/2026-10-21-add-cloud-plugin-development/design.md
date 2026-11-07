# Design

## Context

动机见 [proposal.md](proposal.md)。本仓库已有本地 CLI 配对、热重载、状态恢复和独立 DevTools；`add-plugin-devtools` 的平台实机项仍有未完成记录。本提案添加平台传输适配，不能以其存在证明云端连接已经完成。

协议依据按用户本次明确指定更新为 `/home/webb/FolderSpanProjects/folder-span` 中的 `services/plugin/definition/developer.api`、`docs/swagger/plugin/swagger.json`、`http/plugin-api/developer_development.http` 和实际服务端 handler。此明确指定覆盖提案阶段远端副本要求；未修改后端契约。

## Goals / Non-Goals

**Goals:** 复用既有实例和权限生命周期，将云端连接的可信范围、设备证明、租约和构建身份适配到宿主；每个平台明确是否可用以及实际验证结果。

**Non-Goals:** 不重做 DevTools、商城安装、运行时或平台后端，不扩展首版中继支持的调试能力，不把密钥写入工程或插件业务存储。

## Decisions

### 1. 链接入口和网页分别归属

Studio 提案拥有可信 origin 根路径 `/connect` 的网页落地及主动唤起按钮；宿主拥有应用 URL 接收、开发页粘贴和确认配对。应用唤起复用平台现有机制，必须携带并重新验证原 HTTPS 链接，不将外部输入直接当可访问端点。没有系统唤起能力时采用粘贴，不新增一套依赖关闭安全保护的协议。

只接受配置明确允许的 HTTPS origin 和约定路径，不接受任意域名、URL 用户信息、查询参数或跨来源重定向。预览调用 `/api/v1/plugins/connect/preview`；点击确认才使用 `/connect/redeem`。预览和兑换间清单可能变化，兑换返回的 manifest 必须与用户已批准范围重新比较，扩大权限必须再次确认才执行。

### 2. 设备证明与凭据生命周期

每次新云端配对生成独立 Ed25519 设备身份，标准 Base64 公钥提交给服务端；优先复用现有平台密码能力。首版设备私钥和活动票据仅保留进程内存，进程重启后重新配对，避免为短期租约引入跨平台私钥持久化系统。保留安全的项目历史用于显示，但它不授予恢复执行的权限。

`/connect/device` 的证明文本为 UTF-8，以下各行以 LF 分隔且末尾无换行：

```text
FolderSpan/plugin-device/v1
sessionId
epoch
deviceId
action
buildRevision
timestamp
nonce
```

签名为标准 Base64；action 为 renew/build/websocket/disconnect，非构建操作仍填 buildRevision=0；timestamp 为 Unix 秒，nonce 为 24～64 字符 URL 安全随机串。服务端当前时钟窗口 ±60 秒；客户端每次尝试使用新 nonce，不因拒绝重放旧证明。设备 Ed25519 身份与作者包签名 P-256 身份完全分开。

### 3. 租约控制本机执行

状态采用待确认、配对中、连接中、运行、暂时断线、终止。续租时间、到期时间以服务端响应为准，当前默认租约 120 秒、建议 30 秒续租；不把默认值当协议常量。接收时计算保守的剩余期限并以单调时钟倒计时，休眠恢复必须重新核验，不能通过调整系统时钟延长执行。

短暂断线且租约有效可保留当前页面；到期、stop、撤销或 epoch 失效立即关闭实例与定时器并移除贡献点。先记录本地终止状态，再尽力发送 disconnect；网络失败不能阻止本地撤销。终止后使用会话代次隔离迟到下载、续租和命令。首版中继启动即更换 epoch，旧会话不能自动复活。

### 4. 完整构建适配既有热重载

action=build 只获取当前完整构建 ZIP；校验 sessionId/epoch/buildRevision、SHA256、manifest.id、路径、大小和资源后交给现有开发装载链。不能信任 URL 或只校验文件名。云端 buildRevision 不取代本地工程 revision 或正式 SemVer。

构建先验证再切换；下载乱序或旧代次结果丢弃。复用既有状态恢复、热重启、权限差异确认与失败回退，不另造第二套运行时。开发 KV、文件、通知、日志和页面与同 id 正式插件隔离；本地 CLI 与云端不同项目也按来源和 projectId 分桶。回退不宣称撤销已发生的外部 IO 副作用。

### 5. 中继与 DevTools 适配边界

设备以 action=websocket 获取 30 秒单次票据，连接 `/api/v1/plugins/connect/ws`，5 秒内首帧发送 ticket 与实际 capabilities；不在查询参数放密钥或票据。frame 使用 kind、sessionId、epoch、deviceId、buildRevision，命令额外有 requestId/capability/payload。当前服务端允许 reload/restart/components/network/storage/source，不支持的操作明确拒绝；本地 DevTools 断点、单步及其他能力不得直接透传为云端支持。

旧版日志保留原构建号，作者侧通过历史构建定位。命令只作用于当前成功构建，连接丢失不重放副作用命令。复用有界队列和连接清理；以服务端当前 64 KiB 帧上限等契约做边界测试，不依赖无限日志缓冲。

原生客户端可无 Origin；浏览器真实 Origin 必须符合服务端当前单可信 origin 约束。Web 宿主若与 Studio 不同 origin，当前后端会拒绝；实施时采用同可信 origin 部署，或由后端任务明确扩展受信名单并联合验证。禁止伪造/删除浏览器 Origin 或静默放宽检查来“通过”验收。

### 6. 多语言与敏感内容评估

多语言判断：需要。判断依据：新增用户可见配对、连接、租约和错误状态。本地化对象：宿主稳定文案；项目名、日志、源码为用户原文；ID、票据、版本和摘要为机器字段。语言来源与回退：跟随应用现有语言选择，API 使用 zh-CN/en-US，其他语言回退 en-US，Accept-Language 不改变签名。影响范围：宿主资源、状态展示、请求及测试，不重写插件字典。待确认项：无。

敏感内容判断：不需要新增客户端检测。判断依据：本提案只读取已有项目资料、接收代码与资源及传送调试协议，不新增公开自然语言写入。检测位置：无新增；平台工程及发布文本仍由 plugin-rpc 权威检测。处置策略：无新增关键词扫描；不记录票据、私钥、完整源码或隐私网络载荷。影响范围：不引入敏感 RPC 或本地词库，验证日志脱敏及错误展示。待确认项：无。

## Risks / Trade-offs

- [离线无法立即收到远端撤销] → 本机到期强制停止，Studio 准确展示租约边界，本地撤销即时生效。
- [不同平台密码与后台运行能力不同] → 首先验证证明向量和续租生命周期；不具备能力的平台明确不可用，不能宣称全平台通过。
- [单中继重启中断所有开发会话] → 明确重新配对流程，不加入未经后端支持的恢复协议。
- [现有并行开发修改相同模块] → 实现前记录基线并仅修改本提案适配范围，保留 DevTools、i18n、商城和存储同步改动。

## Migration Plan

先完成协议夹具、URL 解析和内存状态机，再连接现有开发运行时与界面，最后联合 Studio 验证。保留原 CLI 入口；云端 origin 未配置时隐藏或禁用云端动作并说明原因，不影响原工作流。此提案不迁移正式包、正式存储或旧账号数据。回退时停止云端实例和连接、移除云端入口即可，不能删除正式插件或用户数据。

## 跨仓库任务归属

| 后端原任务 | 本仓库承接 | 其他责任方 |
| --- | --- | --- |
| 5.2 | URL 打开/粘贴、预览和显式确认 | Studio 负责落地页与主动唤起按钮 |
| 5.3 | 设备证明、租约、校验、热重载及隔离 | 后端提供现有协议 |
| 5.4 | 真实状态、日志和已有能力适配 | Studio 负责显示、源码定位和命令界面 |
| 5.5、9.2 | 宿主跨网络和逐平台验收证据 | Studio 记录浏览器流程；既有 DevTools 延期项独立保留 |
| 8.1、8.3、9.4 | 宿主新增文案、交互与文档索引 | Studio 承接其页面部分 |
| 9.3、9.5 | 提供真机运行及隔离证据 | 商城负责购买安装，后端负责部署/商业配置及账务登记 |

[Studio 项目中的开发者平台总清单](/home/webb/FolderSpanProjects/folderspan-plugin-studio/openspec/changes/add-plugin-developer-platform/tasks.md)保留整体追踪；本提案任务是其宿主部分的执行清单，不重复实现后端，也不自行勾选其他仓库任务。环境和真实设备未就绪时仅完成可验证部分，保留验收项。

## Open Questions

- 实际开发 HTTPS origin、Web 宿主部署 origin 与证书/CORS/WSS 配置待环境部署时确定。
- Android、Desktop Linux/macOS/Windows x64、iOS、Web JS/Wasm 的真实设备与网络组合待验收时记录，不以未取得的平台结果补齐完成状态。

## 本次实施映射与证据

- 工作树基线：`8040b362efe80041e5fe98cd7e6073c783279148`；plugin 子模块：`368f70e15fb5308fda848c941b30656513f7c052`。原有未提交 Markdown 提案与索引保留。
- 后端返回统一 `{code:0,data}` 包装；完整构建直接返回 ZIP。开发链接实际为 `/connect#<43字符原始票据>`；WSS 首帧 `{ticket,capabilities}`，buildAvailable 不含 deviceId，stop/command/connected 校验设备归属。
- `PluginCloudProtocol`：来源/票据/证明/租约/构建校验；`PluginCloudConnection`：无 Bearer 的设备 HTTP、WSS、续租与终止；`PluginDevelopmentManager`：接入现有实例/贡献点；`PluginDevelopmentEnvironment` 和检查器保持既有原子接管及权限实现。
- 设备 Ed25519 使用独立 expect/actual；作者包 P-256 与持久存储密钥未改。没有改变既有正式包格式、CLI 注册表或数据库，无需迁移这些契约；未提升 SDK/API 版本。应用 tag v1.0.0 不含 plugin 子模块，未把它当作插件已发布证据。
- 平台差异：JCA 和 Web Crypto 提供内存身份；iOS 明确不可用。真实浏览器 Origin、跨网络 WSS、各平台实机及商城/结算联调仍待验证。
