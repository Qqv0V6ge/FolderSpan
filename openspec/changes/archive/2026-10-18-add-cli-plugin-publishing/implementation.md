# CLI 登录及插件送审实施记录

本变更已完成 CLI 实现、工具包分发验证、Studio 互操作回归和开发者文档同步。2026-10-18 补齐 Windows 实机、真实双账号和隔离桌面宿主验证后，任务进度为 19/19。下文分别记录自动化、真实网关及宿主证据，并保留分发产物和人工审核的验证边界。测试账号的密码和令牌不保存在本记录或仓库中。

## 实现范围

代码位于本工作树的独立 `plugin` 仓库：

- `tooling/src/cli.mjs` 分发五个新增命令：`login`、`whoami`、`logout`、`publish`、`publish-status`；原匿名命令保持原入口。
- `platform-cli.mjs`、`platform-api.mjs`、`platform-state.mjs` 处理隐藏输入、取消、现有 Bearer/HMAC 认证、刷新、origin 隔离及受保护的本机状态。
- `platform-source.mjs`、`platform-room.mjs`、`platform-publish.mjs` 固定完整安全源码、资料与媒体，管理短期租约及 HTTP 同步，复用既有构建/签名，并保存原请求和原包字节以恢复发布。
- 新增 `tooling/test/platform-{api,source,room,publish,process}.test.mjs` 和平台夹具，覆盖认证、权限、规范清单、媒体、冲突、丢响应、缓存损坏、真实多进程及恢复。

没有新增运行时依赖，也没有修改 `buildProject`、签名、加密或 SDK ABI。发布成功仅表示候选已送审，线上状态另行核对。

## 本地和安装副本验证

| 范围 | 执行与结果 |
| --- | --- |
| Linux 工作区 / Node v22.23.3 | 完整 `npm test`：66/66 通过，无跳过，含本变更平台 23 项及其他工作区测试；日志为 `test-results/cli-publishing-verification/full-node22-final.log`。此前 Node v25.6.1 的 58 项回归也通过。 |
| 隔离提交副本 / Node v22.23.3 | 从 `plugin` 已提交基线导出完整目录，仅加入本变更的 14 个 CLI 文件，配合主仓库已提交的图标资源运行 `npm test`：65/65 通过，无跳过，包含基线 42 项和平台 23 项。工作区另有 1 项其他变更的新增测试，未纳入本次提交；日志为 `test-results/cli-publishing-verification/selected-commit-node22.log`。 |
| macOS / Node v26.11.1 | 从最终 tarball 安装，复制平台测试：22/22 通过，之后新增的包体积边界专项 1/1 通过，共 23/23，无跳过；包括真实伪终端隐藏密码、Ctrl+C、会话权限和释放锁。 |
| Windows 10 Pro / Node v24.14.0 | PowerShell 5.1 下从同一 tarball 安装；平台测试 19 项通过、3 项按平台跳过，随后包体积专项 1/1 通过，共 20 项通过、3 项跳过，无失败。跳过的是 ACL 命令不可用模拟、Python PTY 和 OpenSSL HTTPS 多进程夹具；另以实际 Windows ACL、SSH ConPTY 和真实 HTTPS 发布补验相应正常流程，不将跳过项计为通过。 |
| 安装后匿名命令 | 在新临时项目执行 `create`、`keygen`、`sign-keygen`、三种模式的 `build`，均成功且无需账号。`dev --port 0` 就绪后发送 SIGINT，进程退出、锁释放。 |
| Studio | 在隔离副本执行 `node scripts/prepare-sdk.mjs`，SDK 0.1.0 的 200 个类型准备成功；项目导入、预览构建、构建客户端、开发构建和平台发布的五组测试共 38/38 通过。 |
| 编译互操作 | `build.mjs`、`config.mjs`、`package-signature.mjs`、`package-crypto.mjs`、`i18n.mjs` 与原 Studio 安装副本逐字节一致；隔离副本的平台工具指向此次 tarball 安装结果。 |

源码/夹具测试覆盖创建、同步、包和候选响应丢失后的原请求恢复、同输入重用、跨账号缓存拒绝、失租及占用、未应用投影、版本推进、错误来源和外部加密拒绝。本轮还补充：

- 真实 HTTPS 子进程的并发刷新互斥、进程重启复用轮换令牌、明确撤销后清除会话、不信任证书失败及 302 不跟随；测试仅显式信任本次临时 CA，没有关闭 TLS 校验。
- 磁盘写满和原子替换前 SIGKILL，原状态保持完整，死进程锁可恢复；Windows 实机也通过该专项。
- 配额 507、服务 503、媒体丢响应、文本拒绝和 2 MiB + 17 字节二进制分块接受后丢响应，从 1 MiB 偏移恢复，复用原请求和原包，不重复创建产物或候选。
- JPEG、5 MiB 媒体上限、8192 边长及 32 Mi 像素上限、8 张截图、中文和 emoji 文本、分类标签、整数分定价；源码 2048 条目边界、稀疏超大文件读取前拒绝；20 MiB 包和 32 MiB 构建输入超限时零云端写入并保留原有效包。
- 状态矩阵区分当前在线、批准后已下架、拒绝且旧版在线、指针缺失、404、他人候选和服务故障。这里的批准/上下架状态由夹具提供，未操作真实人工审核。

平台日志、双账号结果和无凭据摘要保存在 `test-results/cli-publishing-verification/`；夹具故障注入与真实网关测试分别记录。

### 分发包和版本依据

独立 `plugin` 仓库不是浅克隆；本地和 `origin` 的只读 tag 列表均为空，远端查询成功。未发现工具包发布 tag，因此保持开发版本 `0.1.0`；独立新增的本机状态无需旧格式迁移，包协议与 SDK API 不变。

执行 `npm pack` 后安装到独立目录，包中 24 个文件逐一与当前源码比对相同，仅包含 `src`、README 和 package.json，没有测试、私钥、用户配置或发布缓存。

| 制品 | 值 |
| --- | --- |
| tarball | `/tmp/folderspan-cli-live.ctxepW/pack/folderspan-plugin-tools-0.1.0.tgz` |
| 包大小 | 116099 字节 |
| SHA-256 | `2a007b9006f1552d828030758f672ce53a83452b74f98800bbfac508a268102b` |
| npm integrity | `sha512-KWhOaiuswNVwQs7lyf1Ys66M1qa0YbzEdRgzFAjFpTa34t9wiY0FByB+TWgfUj6wLayxJK7oUjgiBVyiJME+ww==` |
| 安装锁文件 | `/tmp/folderspan-cli-live.ctxepW/installed/package-lock.json` |
| 锁文件 SHA-256 | `17ab0970f3e8102765b08165033be6dd8314a5e94b877d22a951106b026e8936` |

这些路径为本次临时验证产物；未将包发布到 npm 服务，也未推送远端。代码、文档和规范归档在各独立仓库分别提交。

## 真实 HTTPS 网关验收

使用已授权的测试账号和独立工程，不复制 Studio 登录态；登录在终端隐藏输入。Linux 使用当前机器配置的 HTTPS 开发网关。macOS、Windows 默认 DNS 指向另一部署，因此使用本次专属 SSH 回环转发及临时 Node TLS 路由，把同一域名连接到同一网关；保留原 servername 和证书验证，没有关闭 TLS 或更改系统 DNS。

测试插件为 `org.example.cli-check-0465b432`，本人云工程为 `ef12a557-3d7f-4ab3-92ea-9ff631ef3059`：

| 版本 | 真实结果 | 候选 ID |
| --- | --- | --- |
| 1.0.0 | 登录、固定源码、房间同步、embedded-key 包上传和首次送审成功；按服务端省略默认分类/标签的响应修正校验后，以原 requestId 恢复同一候选。 | `ba49e066-c03e-43fa-a380-ac4aa5ad4748` |
| 1.0.1 | 使用打包安装副本更新送审，包含 PNG 图标和截图；Linux 与 macOS 查询同一候选，状态均为 pending。 | `446dc6f1-1241-4e58-aa61-1fdaecbabb07` |
| 1.0.2 | CLI 子进程在固定发布记录后接收 SIGINT，退出码 130、释放锁；以原记录恢复送审成功。网页独立登录后的发布历史读到同一候选及源码摘要。 | `53bdf8a4-3c29-4ba1-9a02-7e9cd8384406` |
| 1.0.3 | macOS 使用最终安装包完成更新送审，包含真实 JPEG 图标/截图、分类 18、标签 10 和整数分价格 1001；Windows 读取并接续同一工程。 | `1d2a35aa-e409-4b0c-bd00-bd47f7523da9` |
| 1.0.4 | Windows 在服务端包上传成功后、客户端保存响应前强杀进程；使用原发布记录恢复，核对产物 ID、requestId 和加密包摘要均未改变，送审成功。macOS 读取同一候选及源码/价格/分类标签，随后该包通过真实宿主升级运行。 | `663a2e2f-0ef1-4a1b-a527-55f5fe7faab4` |

网页读取的 1.0.2 源码清单摘要为 `f0aedcab648f59e1eb50edba1a942e11cd007d4bf8cfeebb5242430eefb206a0`，与 CLI 固定记录一致。

1.0.3 固定源码摘要为 `55ecf86047b7295fe3a689f4d3c49d059483057d8071364c9a229813a5eae34a`；1.0.4 为 `d8b1b2a39fee7ad6bf7a89ed77daeeb216e11b9101080054df2dc8d7df25072b`。Windows 恢复前后包产物均为 `28e3a4d4-da80-400f-bc19-49d01382e48f`，requestId 均为 `922857d4-cddc-4557-8c73-e857780529e0`，包 SHA-256 均为 `b2075f338dd5e077df84b2961ade8f6f6afc536c727e64f5c7f2c544b7249855`。

真实网关的第二个房间连接返回 `plugin.developer.room_occupied`，原连接仍持租约；测试结束释放两条连接。Linux 人工提前本机会话到期时间以触发真实刷新接口，刷新令牌发生轮换；这不等同于等待服务端自然过期。后续跨平台登录触发账号已有设备配额，较早的 Linux 会话收到撤销 401，CLI 清除了令牌。

### Windows 终端及权限

在真实 SSH ConPTY 中完成登录、`whoami`、隐藏密码取消、发布和退出；输入探针未出现在终端回显中，Ctrl+C 取消后原会话仍可使用。检查实际会话文件 DACL：继承关闭，仅当前 Win10 用户 SID 获准访问。最终 `logout` 后 `whoami` 非零退出，会话无令牌、无操作锁，ACL 仍受保护。

### 真实双账号隔离及撤销

按用户授权注册独立测试账号 `cli-test-e19paj@example.com`。以该账号读取主账号工程、候选及申请房间票据，三个真实 HTTPS 请求均返回 404 `common.not_found`；恢复主账号发布记录在本机被拒绝，没有写入主账号工程。随后只撤销与该测试设备 key 精确匹配的设备，`whoami` 返回 401，CLI 清除本机令牌。没有删除账号或主账号设备；测试账号保留。

Linux、macOS 和 Windows 最终均已退出测试会话；POSIX 目录 0700、文件 0600，Windows 为当前用户专属 DACL，无操作锁。专属 Windows SSH 主连接、macOS 转发和隔离宿主均已退出；macOS 转发端口及本机宿主端口已确认关闭。没有删除云端工程或操作人工审核、上下架，五个测试候选的测试结果均为 pending。

## 真实桌面宿主安装、运行及升级

在独立临时 `user.home` 和桌面包副本中，通过实际 FolderSpan 界面安装 Linux CLI 生成的 1.0.2，显示 `Enabled`；使用原作者签名升级为 Windows 上传恢复后的 1.0.4，同样显示 `Enabled`。两个版本分别从工具箱打开 Counter 页面，点击 `Add one` 后 `Count: 0` 变为 `Count: 1`。升级包的 SHA-256 与 Windows 恢复记录一致。三张截图位于 `test-results/cli-publishing-host/`，宿主模块摘要记录在补测 `report.json` 中。

宿主证据有明确的产物边界：本机原桌面包的随包 JRE 缺少 `java.net.http`，不能正常启动；换用现有完整 WebStorm JBR 后，旧运行库又在插件页面显示 `Pages must use @folderspan/sdk Widget registration`。仅在隔离副本中换入本机 2026-10-18 已构建的 `core`、`shared`、`plugin`、`graphics`、`proMain`、`quickjs-patched` 六个模块 JAR 后，上述安装、交互和升级验证通过，运行日志无异常。没有修改原桌面包、宿主源码或用户真实配置，也没有声称旧安装包已修复；发布桌面产品前仍需重新构建并验收安装包。

## 文档同步与预览

工具 README 已补充登录、资料 JSON、私钥、工程绑定、源码上传、恢复及状态查询。文档站 `/home/webb/FolderSpanProjects/folder-span-docs` 同步了 `docs/tutorial-plugin/packaging.md`、`troubleshooting.md`、`index.md` 及索引。

- `npm run typecheck` 通过。
- `DOCUSAURUS_NO_PERSISTENT_CACHE=1 npm run build` 通过，无失效锚点；使用框架提供的开关避开本机既有 Webpack 持久缓存错误，未修改构建配置。
- 在本次临时构建预览 `http://127.0.0.1:4198` 实际检查新增 Mermaid 的桌面 1440 px、窄屏 360 px 和明暗主题，四种组合无解析或页面错误；窄屏仅图表区域横向滚动，整页无横向溢出。截图及尺寸结果位于根目录 `test-results/cli-publishing-docs/`。

验证结束后已停止本次临时文档预览，并确认监听端口关闭。

## 剩余验收边界

- 真实人工审核、公开上架和下架没有执行；相关状态组合已有夹具测试，五个候选保持送审状态，不能表述为已上架。
- 宿主运行和升级实测覆盖 Linux 桌面；macOS、Windows 本轮验证的是 CLI，没有运行各自原生宿主。现有旧 Linux 桌面分发产物的 JRE/运行库问题仍需在重新打包后验收。
- 未执行 npm 发布或远端推送。测试云工程、五个候选和新测试账号保留，令牌已清除。

任务 6.3 的真实网关、跨平台 CLI、双账号及宿主验证已补齐并勾选。本变更已于 2026-10-18 归档至 `openspec/changes/archive/2026-10-18-add-cli-plugin-publishing/`，11 条新增要求已同步至 `openspec/specs/plugin-developer-tooling/spec.md`，原有要求及场景完整保留。

CLI 提交为 `615aa28`，文档站提交为 `23c9f49`。主规范和增量规范的严格校验通过，本次归档任务检查为 19/19；仓库全部 112 个归档的检查中，有 5 个既有归档仍含未勾选任务，本次未修改这些历史记录。
