# MCP 全应用控制验证记录

本次验证使用本机 Linux x86_64 上的 v2.1 独立工作树。客户端预览目标为 2.1.0。各仓库有未提交修改，表中的提交号仅标明起点。验证不使用生产账号、真实下载凭据或正式发布锁。

## 代码范围

| 组件 | 工作树起点 | 对应验证 |
| --- | --- | --- |
| FolderSpan | `3165a7203` | 服务、工具、授权、共享界面和同步 |
| FolderSpanPublic | `b459593` | 公开工具集、无插件构建和 Web |
| FolderSpan/plugin | `79baab2` | 插件安装、确认和隔离执行 |
| FolderSpan/proMain | `98f6756` | 本机委托与云端同步快照 |
| FolderSpanPublic/proMain | `cdffa16` | 保持公开版锁定的子模块起点 |
| FolderSpanHeadless | `448f077` | 开发宿主普通和 Pro 配置 |
| FolderSpanHeadlessPublic | `7e62a2b` | 公开宿主普通和 Pro 配置 |
| FolderSpanHeadlessPro | `a3113b4` | 与公开宿主配对 |
| folder-span-docs | `099a2b8` | 双语使用指南与软件协议 |

## 已复现的行为

- HTTP 批次中的第二条调用重新核对授权。轮换或删除令牌后，原凭据不能继续调用。权限不足的调用者看不到资源计数、受限历史或其他调用者的操作。
- 以两个同名设备模拟目标选择。设备身份、传输通道和已登记连接分别检查，设备名称不参与授权。
- 在隔离目录和测试 SFTP 端点运行每日 22 点的照片同步。受控时钟触发条件等待，条件恢复后只执行一次。首次镜像仍需用户确认冻结的预览。发生部分失败时仅重试指定运行中的失败项。
- 模拟编辑器行索引在预览后被占用、替换或新建。清理只处理原预览中仍空闲且身份未变的文件，结果按实际删除项累计字节。切换测试账号后，已发出的设备移除请求失效。
- 用签名插件和真实 QuickJS 引擎验证后台文件动作。仅显式选中的本机文件可在授权交集内读取，写入、网络、账号、插件私有目录及开窗调用被拒绝。执行期间撤权会阻止回传。
- 对隔离目录运行递归过滤、跨块 UTF-8 检索及传输预览。将移动任务的失败查询限制为最近三天，只重试已复制成功但删除失败的选定条目。未选项继续保留，成功复制的内容没有重复写入。
- 撤销已兑换分享的指定接收方及停止单条分享后，旧访问失效。其他接收方和分享仍可访问，历史中没有密钥、原始凭据或不可见记录。
- 校验立即下载、延后启动、目标离线恢复和交付回执丢失。跨来源重定向没有接触另一来源，更新来源须同源，操作记录不返回签名地址。恢复交付没有重新拉取源文件，回执不明时保留核实状态，避免重复发布。

## 旧数据升级与回退

在隔离 SQLite 副本上运行迁移，再重复运行幂等步骤。与两套客户端的旧格式读取行为作对照。未在真实用户数据上执行降级。

| 升级前 | 升级及重新打开 | 用旧格式读取 |
| --- | --- | --- |
| 仅有原权限的旧令牌 | 原授权不扩大，保存受限策略后，哈希和权限名称带版本标记 | 旧逻辑不能认证受限令牌。损坏的策略不授予默认权限 |
| 等待同意的请求和预览 | 重启后原请求不可批准，原预览不可重放 | 没有可复用的进程内执行上下文 |
| 普通同步和带委托的定时同步 | 普通任务照常载入，受限任务复核令牌及计划 | 旧读取器只载入普通任务 |
| 早期预览版受限下载 | 排队、运行和暂停记录恢复为暂停，发布中的记录转为待核实 | 受限任务不可启动，旧历史清理命中 0 条受限记录 |

回退前停止监听、暂停自动任务并核实租约，保留同一时点的数据库和暂存文件。没有一致备份或无法核实交付时保持停用，在配套新版中处理。完整步骤见[升级验证与安全回退](../../../../docs/networking/mcp-http-server.md#升级验证与安全回退)。

## Linux 桌面托盘实测

在 `FolderSpan` 工作树使用 Corretto 17.0.21 打包。

```sh
CARGO_BUILD_JOBS=2 CMAKE_BUILD_PARALLEL_LEVEL=2 ./gradlew --no-daemon --offline --max-workers=2 --no-configuration-cache -PreleaseVersion=2.1.0 -Pkotlin.compiler.execution.strategy=in-process '-Dorg.gradle.jvmargs=-Xmx4096m -XX:ActiveProcessorCount=4 -Dfile.encoding=UTF-8' -Pcompose.desktop.java.home="$JAVA_HOME" --continue :app:desktopApp:createDistributable
```

将本次生成的 `app/desktopApp/build/compose/binaries/main/app/FolderSpan` 放入隔离目录。通过 `unshare --user --map-root-user --mount --net` 建立仅回环可用的测试环境，使用独立 HOME、Xvfb、D-Bus、临时密钥环和 GTK StatusNotifier 宿主。以隔离数据预置引导、协议及三小时令牌，在应用工具箱开启 MCP。未验证令牌编辑页。关闭主窗口后，窗口不再映射，托盘图标仍可点击，监听仅在本机。

测试客户端在端口 52137 向 `/mcp` 和 `/mcp/stateless` 发送 JSON-RPC 请求。无凭据返回 401，两个端点均接受 `initialize` 和 `notifications/initialized`。本次授权的 `tools/list` 在两端各返回 24 个工具。以下省略鉴权头和会话标识。

| 操作 | 隔离环境结果 |
| --- | --- |
| `folderspan_sync_create`，每分钟更新 | 任务 `1` 自动触发运行 `1797705271346`，成功 1/1，传输 43 字节。`test/out/hello.txt` 和源文件 SHA-256 均为 `924025ac995312346a9038eb96c7f8eb53d829954d4893a72c3e727550a573f9` |
| `folderspan_files_copy` 写入只读挂载 | 任务 `1796285035052` 报 `io_error`。通过有状态端点查询失败项，解除只读后用无状态端点执行 `folderspan_tasks_retry`。操作 `17324b59…` 从排队到成功。`test/copy-target/retry.txt` 和源文件 SHA-256 均为 `ecbf7c60ae628b6b02d12a8b9068ccb047e1032a24b7b4a9229946172cb2d848` |
| `folderspan_plugins_manage`，同一签名者的测试插件 | 安装 1.0.0 后，两端用相同请求号申请升级，只产生一条待办 `988b3073…`。取消增权后仍为 1.0.0，未授予权限。重新在托盘提交 `eda78994…`，点击托盘、通知中心批准一次，再确认 `storage` 后，另一端查询成功。应用中 2.0.0 已启用，授权 1/1 |

首轮发现初始化固定回报 1.0，取消业务增权被记为内部错误。已接入构建版本并区分明确拒绝和其他失败。操作与审计只保留允许的错误码，未知内容按内部错误处理。

重新打包后，两个端点的 `initialize.serverInfo.version` 均回报 `2.1.0`。在托盘中再次提交操作 `ac6a7187…`，这次申请卸载测试插件。通知中心批准一次后，在原卸载确认对话框取消。另一端查到 `status=denied`、`details.code=denied`，2.0.0 仍启用且保留原有授权。首次测试的历史记录保持原样。

## 工具清单与权限

逐项对照工具注册、所需权限、资源动作和双语工具页。开发版的所有可选实现合计 90 个工具，公开版的相同集合去掉 4 个插件工具后为 86 个。这里合并统计多个平台的实现。旧 WebRTC 名称只作调用别名。插件日志和变更权限在满足请求条件时追加检查。普通版基线保留 34 个旧名称，P2P 增加 2 个。

复制与移动的委托需要源读取和目标写入。撤去 `files.read` 后，即使原规则仍写着可读，受限令牌也不能发现这两个工具。旧令牌的 `files.write` 行为保持兼容。两客户端分别复跑 `McpCapabilitiesTest`、`McpLegacyToolSnapshotTest` 和 `McpLegacyVisibilityTest`，各通过 7 项。

## 模块验证

客户端 Gradle 使用 `--no-daemon --offline --no-configuration-cache -PreleaseVersion=2.1.0`。受并行构建影响，JVM 验证按当前工作树内容建立隔离的源码快照和构建目录。公开版不加载私有插件。

在各自的 Xvfb 环境运行 `./gradlew --no-daemon --offline --max-workers=1 --no-configuration-cache -PreleaseVersion=2.1.0 -PincludeProMain=false -Pkotlin.incremental=false -Pkotlin.compiler.execution.strategy=in-process :core:jvmTest :app:shared:jvmTest --continue`。两次 Gradle 均返回成功。下表依据各自本轮新生成的 JUnit XML，跳过的项目单列。

| 客户端 | 核心通过 | 共享界面通过 | 跳过 | 失败 |
| --- | ---: | ---: | ---: | ---: |
| 开发版 | 2,558 | 508 | 49 | 0 |
| 公开版 | 2,548 | 505 | 49 | 0 |

跳过项包括外部存储和云协议集成、性能、加密验收和 Android 导出配套环境用例。两套全量运行中均没有跳过名称含 MCP 的测试。之前文件写入和下载测试使用虚拟时间等待实际磁盘及网络操作，出现偶发超时。改用实际调度和任务状态后，两个测试类连续三轮各 9 项通过，全量运行也通过。

全量运行按启动时的快照计数。公开版快照早于业务拒绝码和服务版本改动，两套均早于最后的复制、移动权限声明改动。对最新源码单独编译并用 JUnit 复跑两套审批、审计和恢复测试，各 9 项通过。工具清单的补测见上节。版本由新打包的桌面和配套 Web 端点核对。补测与全量测试有重叠，未合并计数。

- `:plugin:jvmTest --tests '*Mcp*'` 通过 6 项，`:proMain:jvmTest --tests '*DefaultConfigurationSnapshotsTest*'` 通过 9 项，`:app:shared:compileKotlinJvm` 通过。插件 SDK 和工具测试通过 8 项。
- Pro 配置下执行 `:core:jvmTest --tests '*P2pMcpTest*' --tests '*McpLegacyToolSnapshotTest*' --tests '*McpCapabilitiesTest*'`，3 个测试类各 2 项均通过。旧别名调用无法绕过授权。
- 公开版 `:core:compileKotlinJs :core:compileKotlinWasmJs` 通过。宿主通过 `mcpLeaseVersion` 协商下载委托能力。普通 Web 管理协议仍为版本 1，缺少租约能力时不能受理 MCP 下载。
- 两个 Rust 宿主均执行 `cargo test --offline --locked --all-targets -j 1 -- --test-threads=1`，再加 `--features pro` 重跑。四组测试均无失败。

| 宿主 | 通过 | 原有忽略 |
| --- | ---: | ---: |
| 开发版 | 126 | 3 |
| 开发版 Pro | 146 | 10 |
| 公开版 | 109 | 2 |
| 公开版 Pro | 148 | 10 |

Rust 格式检查通过。严格 Clippy 在原有 SMB 与云上传代码触发 `manual_is_multiple_of`。仅在验证命令中加入 `-A clippy::manual_is_multiple_of` 后，四组 `-D warnings` 检查通过。

## Android 前台和后台

在独立快照使用 JDK 21 运行 `./gradlew --no-daemon --offline --max-workers=1 -PreleaseVersion=2.1.0 -PincludeProMain=false -Pkotlin.compiler.execution.strategy=in-process :app:androidApp:assembleDebug`。使用独立 ADB 服务和全新 Android 14 模拟器，API 34、x86_64、软件渲染、关闭 Vulkan。初次采用其他渲染配置启动模拟器时崩溃，调整后两轮都正常。复验 APK 的 SHA-256 为 `efff979e69df1424a77c47d9ae97f2ee0e6ceba54b9ecc54ede1c19f793c007b`。

按工作区 `mcp.manage` 入口进入工具箱，启用回环监听，从界面创建最小权限令牌。通过 ADB 转发测试端口 15583 至应用端口 52137。两次安装各完成一轮，结果一致。

| 状态 | 验证结果 |
| --- | --- |
| 前台 | 两端匿名访问 401，带令牌的工具列表均为 200 |
| 离开 MCP 页面，停留在工具箱 | 能调用 `folderspan_capabilities_list`，未授权的 `folderspan_files_list` 返回 `permission_denied` |
| 按 HOME 进入后台 | 两端连接断开 |
| 返回前台 | 旧会话 404，无状态调用成功。新会话初始化、通知、工具列表依次返回 200、202、200 |
| 手动关闭 | 连接断开。测试完毕后删除本次模拟器、端口转发和独立密钥 |

## Web 与 Rust 实机配对

在 `FolderSpanPublic` 执行 `./gradlew --no-daemon --offline --max-workers=2 -PreleaseVersion=2.1.0 -PfolderspanBuildType=release -PincludeProMain=false -Pkotlin.compiler.execution.strategy=in-process :app:webApp:jsBrowserDistribution`，Pro 改为 `-PincludeProMain=true`。使用临时 Gradle 初始化脚本关闭 webpack 压缩。普通版首次压缩未成功。Pro 首轮发现配套的公开版子模块缺少系统、系统版本、架构、设备类型和目录映射，补齐与客户端相同的五项默认字段后通过。

分别与 `FolderSpanHeadlessPublic` 的默认构建及启用 `pro` 的构建配对。核对浏览器入口和主脚本的真实 HTTP 响应与磁盘内容。以下为本轮预览制品的 SHA-256。

| 配对 | webApp.js | Rust 可执行文件 |
| --- | --- | --- |
| 普通版 | `22cc4d6539f7a571d92dfbc3d16d532024b7c16e3ee43c72ed778493d16bb685` | `e4d342bdb73941f776e50bbcec315192a2170de8d7945bbaa292f76fdc6f3f03` |
| Pro | `b0105eb2dc53cb4b61d280bc014cc5c9715a290e085e0658bf030e0de67acf7f` | `52e2c53aac48fc527084419ef7bf0f1dbb7eb4726bfc7c77248f4f80131d9f4a` |

两套宿主的 `Cargo.lock` 与任务迁移时的同版本工作树一致，SHA-256 均为 `34bab02547d22dd8180d8f50e0c8915c2ea38dc407ce51744deb4f883d3a3532`。初始配对的 Web 制品不含正式 `upstream.lock.json`，未生成或改动发布锁。普通版配对早于复制与移动工具清单的最后调整，审批拒绝码在构建期间修改，无法确认是否纳入该制品。Pro 在两项调整后构建。两版均使用 JS，Wasm 只验证了核心编译。

两组均协商管理协议版本 1 和 `mcpLeaseVersion=1`。在本机隔离配置下只公布本机下载目标。用独立管理 WebSocket 客户端分别执行 11 项检查，覆盖延迟启动、重复受理、按 ID 读取、错误代次、扩权、续签、改来源、撤销、撤销后续签与启动以及取消。两个宿主都拒绝越权请求。实际浏览器显示了测试下载的等待与取消状态。

在两个真实宿主上分别使用 1.8 秒测试租约。过期后启动返回 403，原主体重新获准后可续签。将有效期更新为 59 秒后立即重启宿主，再登录时原有效期尚未结束，但恢复记录已经失效。沿用旧租约启动或变更主体均返回 403，原主体和原代次重新签发成功。明确撤销后续签与启动都被拒绝。该流程使用隔离管理协议探针，未访问公网下载源。

在隔离浏览器内通过登录页面进入管理会话，启用本机 MCP 并创建最小权限令牌。两版均实测两个 HTTP 入口，匿名请求返回 401，初始化后仅可使用 `folderspan_capabilities_list`，尝试读取设置得到 `permission_denied`。退出会话后需要重新登录才恢复监听。重新登录后，两版各通过 7 项 HTTP 检查。Pro 在宿主重启后还通过了浏览器重新登录与 MCP 复验。测试结束后关闭两个宿主、测试浏览器和临时会话，清理隔离凭据。

## 双语文档

在相邻的 `folder-span-docs` 内执行 `npm ci --offline --no-audit --no-fund`、`npm run typecheck`、`npm run build -- --no-minify` 和 `npm run check:i18n`。受本机内存限制，构建使用 `NODE_OPTIONS=--max-old-space-size=9216`、低并发及关闭压缩的配置。中英文页面均已生成，最终构建无链接或锚点告警。双语检查覆盖 395 篇文档、688 处文案。

对照注册表与两种语言的生成页面，包含可选模块在内共有 90 个工具名，两个页面均没有遗漏或多列。单个客户端实际可见的工具集取决于构建、运行平台、业务状态及令牌授权。两客户端中英文软件隐私政策的 MCP 段落与对应站点正文一致。

构建后单独补充中英文表格中复制与移动所需的源读取权限。两处表格通过 MDX 解析和权限检查，重新执行 `npm run check:i18n` 通过。

## 验证边界

[实施清单](tasks.md) 中的实测范围限本机隔离环境。Linux 桌面使用测试托盘和临时授权，未在用户日常桌面、Windows、macOS、iOS、Android Pro 或实体手机复验。未使用真实云账号、付费插件账号或生产设备。云端交付与传输中断点保留使用 Rust 测试覆盖。未运行正式发布流程，正式 Web 配套锁需要真实源码提交、版本和制品摘要。
