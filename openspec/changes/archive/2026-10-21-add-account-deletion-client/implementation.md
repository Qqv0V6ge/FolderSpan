# 实施与验收记录

## 协议与恢复

只消费 `/api/v1/user/account-deletion` 的四个本人接口，使用既有 Bearer、设备身份、语言头和原始字节签名。查询没有响应缓存或离线成功回退；协调 POST 使用 630 秒请求与 socket 预算，覆盖后端约 605 秒的上限，用户可以停止等待。

客户端申请 UUID、服务端申请 UUID、撤回 operation UUID 各自独立。最小恢复记录保存在 `account.deletion.<sha256(origin + NUL + userUuid)>`，包含版本、来源、UUID、三种操作标识、意图发出前的 revision、最近阶段/revision/截止及待确认标志。记录只用于恢复线索；重新启动后必须查询，缓存中的 active 不授予写权限。记录不含密码、令牌或其他业务正文，且不在设置同步白名单中。损坏或不可写时不伪造持久化成功，也不自动生成替代申请。

同一意图复用原标识。密码错误保留登录和意图，不刷新或重放密码。申请响应丢失且查询仍为 active 时，结果继续保持未知；只有用户重新输入密码才能手动重试。旧申请的 withdrawn/blocked/failed 历史不能确认新申请的未知结果，必须观察到高于意图起点的 revision，或收到本次操作的直接结果。撤回只有权威 active 才解除限制，withdrawing 不算完成。

## 阶段与访问

| 阶段或错误 | 展示与访问 |
| --- | --- |
| active | 权威确认后允许既有账号写入；申请还需条件通过 |
| preparing / cooling_off / withdrawing | 暂停主动云写入和账号派生在线能力；保留查询、安全操作与撤回 |
| pending_deletion / deleting | 账号失效，不能声称物理删除完成 |
| deleted | 显示服务端确认完成 |
| identity_failed | 清空密码，保留登录与申请意图 |
| restricted | 立即暂停对应账号写入，刷新权威状态 |
| expired / 已知截止到达 | 立即拒绝主动操作，停止账号连接并清理登录能力 |
| disabled | 禁止新申请，不取消已有申请或关闭撤回 |
| unconfirmed / conflict / 未知契约 / 非法字段 | 查询与重试；不能伪造 active 或解除已有暂停 |

状态以来源、UUID 和会话代次隔离，使用原子状态比较更新，拒绝旧代次、较低 revision 和同 revision 的不同投影。相同 UUID 重新登录也必须重新确认生命周期；旧代次不能授予临时信任或保留官方 WebRTC 连接。截止保留服务端 UTC 瞬间；同一申请同时保留已观察到的单调时间上限，设备时钟回拨不能延长它。页面离开时停止协调等待与有界轮询，账号运行时继续独立关注截止；返回前台重新获取系统时区，只改变显示，不改变服务端 UTC 截止。

## 阻断处理入口

逐项显示全部阻断。按用户明确扩展的范围，新建本人插件下架、销售收益/人工结算记录及订单历史页；工单沿用既有页面。下架使用当前公开快照及持久幂等 UUID，付款和提现不在既有本人 API 中，因此呈现平台记录及联系支持，不伪造相关动作。返回注销页重新读取权威条件。

## 接入与本地保护

请求发送前的统一业务入口判断覆盖资料/头像/偏好、设置、插件开发与发布、交易、举报/工单及账号 WebRTC。必要的安全控制、历史查询和显式撤回保留。后台设置与插件同步另在读取候选、写入及提交结果处检查原会话，保持已有加密和候选版本边界。

共享配置用 `account.sync.localOwner` 记录来源和 UUID。换账号不会把原配置队列交给新 UUID；出现跨账号本地修改时保留内容并隔离自动上传。插件候选继续沿用已有逐账号恢复记录、密文、版本和摘要，不重建候选。

清理范围为访问/刷新凭据、登录资料、当前凭据对应的资料/设备响应缓存、账号临时信任及官方 WebRTC 连接；本地文件、书签、插件业务数据、未同步配置、解密密钥和独立文件分享密钥保留。历史响应缓存本身以凭据摘要隔离并受原 TTL 约束，旧凭据清除后不能被新账号读用。

运行端当前没有独立 Agent 对话业务入口，也没有以本机登录凭据持有的插件开发长连接。已有云开发扫码配对使用独立设备能力和租约，不能据本机账号假定它属于该用户；其准备/到期终止由所属后端会话裁决。客户端不新增这些业务入口、不把独立配对绑定到未经证明的本机 UUID、不关闭本地插件开发或人工 LAN 连接。

## 发布判断

| 对象 | 发布证据 | 兼容、迁移、版本决定 |
| --- | --- | --- |
| Pro 用户接口与会话 | 本地 `v1.0.0` 为 `b8a624c`，含 `proMain`；origin 的远端 tag 列表为空，folderspan 的 `v1.0.0` 为 `4fafc640`，远端对象与本地 tag 不同 | 保持原方法和返回结构兼容，新增失败字段有默认值；不替换旧接口。精确远端发布基线未确定，不据此自动改版本 |
| 注销恢复记录 | 本次独立新 key，未修改已有数据库或缓存格式 | 无旧格式迁移或兼容层，不新增依赖 |
| 本地密钥 | 既有密钥直接保留 | 不转换密文；退出仅收敛账号凭据，避免本地解密能力丢失 |

本次不创建发布 tag、不发布应用、不修改后端开关或参与域登记。

## 本人管理页面

本人插件列表复用 submissions 分页，逐项校验 authorId，并读取当前公开快照，未知上架状态禁止下架。下架标识保存在 `account.unpublish.<sha256(origin + NUL + UUID + NUL + pluginId + NUL + snapshotId)>`，刷新或重启不改标识；409 冲突显示失败，重新读取快照后由用户确认。客户端不删除插件、买家权益或收益。

收益、人工结算记录和订单沿用既有本人查询。仅明确的 HTTP 404、业务码 40400、`common.not_found` 组合视为空列表；其他错误仍显示失败。金额以整数分显示，费用/净额的 null 保留为“尚未核算”，不按当前费率重算历史收益。本人 API 没有付款、提现、人工结算登记或关闭订单动作，页面只展示权威记录和联系支持。订单的“已支付”与“已完成”分别显示，付款成功不能代替权益交付。来源、UUID、会话代次隔离分页结果与下架操作。

## 自动化证据对应

| 覆盖范围 | 测试 |
| --- | --- |
| 四路协议、原字节签名、设备/语言头、错误码与协调预算 | AccountDeletionApiTest |
| 阶段与缺字段、UTF-8 边界、密码不可打印 | AccountDeletionTest |
| 来源/UUID 恢复、存储损坏与不可写 | AccountDeletionRecoveryStoreTest |
| 条件阻断、响应丢失/取消/重启、固定操作标识、旧历史与旧会话 | AccountDeletionControllerTest |
| revision、会话代次、截止边界与时钟回拨 | AccountLifecycleAccessTest |
| 入口矩阵、真实 Ktor 请求前拦截、restricted 后续写拒绝 | AccountLifecycleRequestPolicyTest、AccountLifecycleGateTest |
| 设置/插件同步暂停、旧结果不提交、同账号续传与密文保持 | DeviceSettingsSyncServiceTest、PluginDeviceSettingsSyncTest、AccountSyncOwnershipTest |
| 账号临时信任与在途刷新竞争 | AccountDeviceTrustCoordinatorTest |
| 有界轮询及页面停止 | AccountDeletionViewModelTest |
| 双语、多窗口、短屏滚动、申请/撤回/下架确认与未核算金额 | AccountDeletionComposeTest、AccountManagementComposeTest |
| 本人管理分页、冻结金额、精确空结果、下架幂等/冲突及迟到历史 | AccountManagementContractTest |
| 退出保留本地解密与独立分享密钥 | AuthSessionEmailTest |

## 验证矩阵

| 目标 | 已运行 | 结果及验收边界 |
| --- | --- | --- |
| JVM / Desktop | `:proMain:jvmTest :app:shared:compileKotlinJvm` | 470 项全量测试通过，最终修正后两组 Compose 界面测试 12 项再次通过，均为 0 失败/错误/跳过；Pro 与共享应用编译通过。未启动真实 Desktop 应用联调 |
| Android | `:proMain:compileAndroidMain :app:shared:compileAndroidMain` | 最终 Pro 与共享应用编译通过；无实体设备或模拟器运行记录 |
| Web JS | `:proMain:compileKotlinJs :app:shared:compileKotlinJs` | 最终 Pro 与共享应用编译通过；无浏览器真实会话联调 |
| Web Wasm | `:proMain:compileKotlinWasmJs :app:shared:compileKotlinWasmJs` | 最终 Pro 与共享应用编译通过；无浏览器真实会话联调 |
| iOS | 未运行 | 当前 Linux 环境没有 Xcode，未进行 iOS 编译或真机验收 |
| Compose 界面 | 中/英各 360×800、640×360、720×900、1024×768、1366×900、1600×900 | 注销与管理页共 24 张截图，覆盖五类宽度和短窗口；640×360 使用深色，其余亮色。确认、滚动、分页与状态转换测试通过 |
| 资源与规范 | 双语键一致性、`openspec validate add-account-deletion-client --strict`、`git diff --check` | 73 个新增资源键成对；严格规范及空白检查通过 |

Gradle 命令统一使用 `./gradlew --no-daemon --no-configuration-cache --max-workers=1 -Pkotlin.compiler.execution.strategy=in-process '-Dorg.gradle.jvmargs=-Xmx8g -Dfile.encoding=UTF-8'`。先前默认多目标并行编译曾触发 Kotlin daemon 4 GiB 堆的 GC overhead/OOM，已停止该次进程；改为单 worker、进程内编译并逐平台运行，不改仓库构建配置。配置缓存关闭用于避开现有插件构建的配置缓存问题。最终 Android/JS/Wasm 六个编译目标在同一命令中以单 worker 串行完成，日志为 `/tmp/account-deletion-final-platforms.log`（BUILD SUCCESSFUL）；首次 Wasm 编译因付款状态文案修正主动停止，该次 wrapper 和 daemon 均已退出。最终三轮构建对应的 wrapper/单次 daemon/测试 worker 也已确认退出，未启动或遗留应用与开发服务器。

470 项全量日志为 `/tmp/account-deletion-final-jvm.log`，对应 XML 另存 `/tmp/account-deletion-full-jvm-470-o4epna_8/jvmTest`；最终时区及付款状态界面回归日志为 `/tmp/account-deletion-final-ui-jvm.log`（`--tests '*AccountDeletionComposeTest*' --tests '*AccountManagementComposeTest*'`）。界面截图位于 `/tmp/account-deletion-ui/` 和 `/tmp/account-management-ui/`，可由对应 Compose 测试重新生成。

隔离夹具没有连接真实用户或执行真实清理，不代替 FileManagerAdmin 清理、Studio 跨客户端并发、真实支付与云端协调验收。不执行真实账号注销、注销域外部通知投递、支付或云对象清理；未进行移动软键盘、系统屏幕阅读器及真实设备休眠的现场验收。后端新申请开关保持关闭。
