# 文档描述与路径索引

- scripts/ci / Preview 与 Release 的源码修订安装版本、Android/Windows/Apple 编号、发布标签基线、平台上限、旧产物与签名兼容、完整历史和渠道覆盖范围中英文说明：scripts/ci/README.md

本文件用于汇总仓库中的专项 Markdown 文件及其路径；同步范围排除根目录其他通用文档和 `server/`，`openspec/` 仅登记主规范、活跃变更与已归档变更；描述按“目录名 + 文档内容”生成。

- openspec/changes/expand-plugin-sdk-platform / v2.1 插件扩展平台目标、当前接入范围与配套仓库提案：openspec/changes/expand-plugin-sdk-platform/proposal.md
- openspec/changes/expand-plugin-sdk-platform / 提案基线与隔离执行、在线许可、任务恢复、批量计划、双端目录授权及独立宿主设计：openspec/changes/expand-plugin-sdk-platform/design.md
- openspec/changes/expand-plugin-sdk-platform / P0 至 P4 插件平台实现、双语资料与待复验任务清单：openspec/changes/expand-plugin-sdk-platform/tasks.md
- openspec/changes/expand-plugin-sdk-platform / 插件平台历史验收记录及搜索、系统服务、正式存储和跨插件契约复核：openspec/changes/expand-plugin-sdk-platform/verification.md
- openspec/changes/expand-plugin-sdk-platform/specs/headless-management-api / Pro 后台能力协商、授权与管理增量规范：openspec/changes/expand-plugin-sdk-platform/specs/headless-management-api/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/headless-plugin-execution / 独立执行资格、许可与资源限制增量规范：openspec/changes/expand-plugin-sdk-platform/specs/headless-plugin-execution/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/headless-runtime / 普通版与 Pro 的启动及进程边界增量规范：openspec/changes/expand-plugin-sdk-platform/specs/headless-runtime/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-automation / 事件目录、工作流与持久订阅增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-automation/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-commands / 命令上下文、逐跳委托和幂等回执增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-commands/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-data-storage / 分区存储、凭据和数据清理增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-data-storage/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-developer-tooling / 扩展契约、工程模板与兼容报告增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-developer-tooling/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-endpoint-sdk / 文件来源、设备双端授权与逐段验证增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-endpoint-sdk/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-extension-points / 文件及全局原生扩展位置增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-extension-points/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-file-actions / 文件动作兼容与一次性访问入口增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-file-actions/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-file-processing / 流式访问、搜索、批量计划和媒体处理增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-file-processing/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-navigation / 窗口、路由、启动参数与返回值增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-navigation/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-network-services / 网络请求、实时通信与接收方范围增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-network-services/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-package / 签名贡献、入口和包完整性增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-package/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-permissions / 权限审阅、临时文件授权与撤销增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-permissions/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-providers / 提供器的发现、默认选择与降级增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-providers/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-quickjs-runtime / 按需启动、在线许可共享与实例清理增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-quickjs-runtime/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-runtime-info / 按操作和资源查询能力增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-runtime-info/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-services / 跨插件服务发现、版本协商与调用增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-services/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-system-services / 宿主环境、设备、系统分享回执与敏感交互增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-system-services/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-tasks / 独立任务逐批授权、停止、检查点和重启后复核增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-tasks/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-virtual-filesystems / 动态来源与虚拟文件系统增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-virtual-filesystems/spec.md
- openspec/changes/expand-plugin-sdk-platform/specs/plugin-widget-sdk / 受管 Widget 与资源边界增量规范：openspec/changes/expand-plugin-sdk-platform/specs/plugin-widget-sdk/spec.md

- openspec/specs/plugin-standalone-containers / 四端独立容器启动、单入口聚焦复用、进程级保活、异常兜底与网页同源协同主规范：openspec/specs/plugin-standalone-containers/spec.md
- openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers / 插件页面在移动端独立 Activity 与模态控制器、桌面端二级窗口、网页端新标签页统一独立打开提案：openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers/proposal.md
- openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers / 进程级运行时保活、窗口级交互路由、四端容器形态与 Web 同源会话存储开发连接协同设计：openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers/design.md
- openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers / 跨端独立插件容器、同源多标签同步及全平台验证任务清单：openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers/tasks.md
- openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers/specs/plugin-standalone-containers / 四端独立容器启动、单入口聚焦复用、进程级保活、异常兜底与网页同源协同规范：openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers/specs/plugin-standalone-containers/spec.md
- openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers/specs/plugin-toolbox-pages / 工具箱插件入口独立容器打开与聚焦复用增量规范：openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers/specs/plugin-toolbox-pages/spec.md
- openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers/specs/plugin-development-mode / 开发项目独立容器打开、浏览器异步弹窗降级入口与多标签单连接协调增量规范：openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers/specs/plugin-development-mode/spec.md
- openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers/specs/plugin-directory-access / 多窗口与独立插件容器下的动态目录申请弹窗归属增量规范：openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers/specs/plugin-directory-access/spec.md
- openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers/specs/plugin-file-picker / 多窗口与独立插件容器下的安全文件选择器归属增量规范：openspec/changes/archive/2026-12-06-open-plugins-in-standalone-containers/specs/plugin-file-picker/spec.md

- openspec/changes/archive/2026-12-09-add-plugin-video-preview / Nucleus 全平台插件视频预览、文件授权、Compose ABI 与移动模拟器、桌面应用实播验收提案：openspec/changes/archive/2026-12-09-add-plugin-video-preview/proposal.md
- openspec/changes/archive/2026-12-09-add-plugin-video-preview / Nucleus 与 Tao 宿主、媒体数据源、撤权生命周期、ABI 配套及验收范围设计：openspec/changes/archive/2026-12-09-add-plugin-video-preview/design.md
- openspec/changes/archive/2026-12-09-add-plugin-video-preview/specs/plugin-video-preview / 本地视频预览、前台容器隔离和移动模拟器、桌面各架构与 Web 播放验收规范：openspec/changes/archive/2026-12-09-add-plugin-video-preview/specs/plugin-video-preview/spec.md
- openspec/changes/archive/2026-12-09-add-plugin-video-preview/specs/plugin-host-api / 异步预览接口与统一宿主错误增量规范：openspec/changes/archive/2026-12-09-add-plugin-video-preview/specs/plugin-host-api/spec.md
- openspec/changes/archive/2026-12-09-add-plugin-video-preview/specs/plugin-runtime-info / 视频预览支持状态与授权独立增量规范：openspec/changes/archive/2026-12-09-add-plugin-video-preview/specs/plugin-runtime-info/spec.md
- openspec/changes/archive/2026-12-09-add-plugin-video-preview / Nucleus 接入、Compose 升级、模拟器及可运行桌面应用实播和跨仓联验任务：openspec/changes/archive/2026-12-09-add-plugin-video-preview/tasks.md
- openspec/changes/archive/2026-12-09-add-plugin-video-preview / 签名候选、模拟器和桌面实播、Web 隔离、iOS/Web 首次定位读取、Headless 配套、桌面验收历史与用户实测确认：openspec/changes/archive/2026-12-09-add-plugin-video-preview/acceptance.md
- openspec/specs/plugin-video-preview / 已授权本地视频预览、前台交互、各平台与架构交付和资源释放主规范：openspec/specs/plugin-video-preview/spec.md

- openspec/specs/plugin-docs-viewer / 插件使用文档入口、页面导航、Markdown 渲染与图片及可见性规则：openspec/specs/plugin-docs-viewer/spec.md
- openspec/changes/archive/2026-12-09-add-plugin-docs-wiki / 插件使用文档（Wiki）跨仓库提案：客户端只读查看、两个入口、渲染安全与可见性：openspec/changes/archive/2026-12-09-add-plugin-docs-wiki/proposal.md
- openspec/changes/archive/2026-12-09-add-plugin-docs-wiki / 第三方 Markdown 渲染库验证、入口判定、页内历史栈与图片缓存设计：openspec/changes/archive/2026-12-09-add-plugin-docs-wiki/design.md
- openspec/changes/archive/2026-12-09-add-plugin-docs-wiki / 依赖基线、数据层、文档页、入口文案与联合验收任务：openspec/changes/archive/2026-12-09-add-plugin-docs-wiki/tasks.md
- openspec/changes/archive/2026-12-09-add-plugin-docs-wiki/specs/plugin-docs-viewer / 文档入口、宽窄屏目录、正文布局、互链、重试与返回历史、图片与外链及渲染安全：openspec/changes/archive/2026-12-09-add-plugin-docs-wiki/specs/plugin-docs-viewer/spec.md
- openspec/changes/archive/2026-12-09-add-plugin-docs-wiki/specs/manage-plugins / 已安装插件详情页文档入口与非 Pro 构建隐藏规则增量规范：openspec/changes/archive/2026-12-09-add-plugin-docs-wiki/specs/manage-plugins/spec.md

- openspec/specs/manage-url-downloads / 全平台下载管理、分段续传、目标交付和平台入口：openspec/specs/manage-url-downloads/spec.md
- openspec/changes/archive/2026-12-01-add-cross-platform-download-manager / 全平台 URL 下载管理、可写数据源目标与交付范围：openspec/changes/archive/2026-12-01-add-cross-platform-download-manager/proposal.md
- openspec/changes/archive/2026-12-01-add-cross-platform-download-manager / 下载检查点、目标安全写入、平台后台、宿主归属和 WebRTC 目标恢复：openspec/changes/archive/2026-12-01-add-cross-platform-download-manager/design.md
- openspec/changes/archive/2026-12-01-add-cross-platform-download-manager / 下载管理实现顺序、跨平台验收、设备和 Pro 云盘交付及桌面浏览器交接验证记录：openspec/changes/archive/2026-12-01-add-cross-platform-download-manager/tasks.md
- openspec/changes/archive/2026-12-01-add-cross-platform-download-manager/specs/manage-url-downloads / 队列、动态分段、恢复与本机、设备和网络目标写入：openspec/changes/archive/2026-12-01-add-cross-platform-download-manager/specs/manage-url-downloads/spec.md
- openspec/changes/archive/2026-12-01-add-cross-platform-download-manager/specs/headless-runtime / 宿主持久下载、会话释放与断点恢复：openspec/changes/archive/2026-12-01-add-cross-platform-download-manager/specs/headless-runtime/spec.md
- openspec/changes/archive/2026-12-01-add-cross-platform-download-manager/specs/headless-management-api / 下载能力声明、显式鉴权、任务归属与幂等受理：openspec/changes/archive/2026-12-01-add-cross-platform-download-manager/specs/headless-management-api/spec.md
- openspec/changes/archive/2026-12-01-add-cross-platform-download-manager/specs/headless-gui-feature-parity / Web 共享界面与宿主权威下载状态：openspec/changes/archive/2026-12-01-add-cross-platform-download-manager/specs/headless-gui-feature-parity/spec.md
- openspec/changes/archive/2026-12-01-add-cross-platform-download-manager/specs/web-management-client / Web 下载记录、宿主重连、目标切换和导出：openspec/changes/archive/2026-12-01-add-cross-platform-download-manager/specs/web-management-client/spec.md

- openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization / 付费插件持续在线授权、原包防转发、切号停止与显著提示提案：openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/proposal.md
- openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization / 三个月凭证、四秒运行预算与一秒终止、可信包及账号会话隔离、具体提示、隔离模拟资金验收与跨仓责任设计：openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/design.md
- openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization / 包与工具链、账号/设备授权、正式安装、共享执行守卫、材料生命周期、停止预算及各平台编译回归验收；含五档窗口和读屏语义实际渲染、期限调整与免费重签、成果保留及下架和作者注销语义的联合验收，含桌面无窗口CLI稳定状态和明确原因验收，已完成文档中英文实页与 Android/JVM/iOS/JS/Wasm 真实服务和引擎链路验收，资金隔离模拟，并完成中断、挂起恢复、旧回调丢弃及成果保留核对的任务：openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/tasks.md
- openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/paid-plugin-online-authorization / 账号设备购买校验、退出切号、退款断网五秒停用与持久可访问提示规范：openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/paid-plugin-online-authorization/spec.md
- openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/plugin-package / 签名许可模式、平台受控包与全部正式安装入口的购买校验规范：openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/plugin-package/spec.md
- openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/plugin-quickjs-runtime / 在线实例启动及持续执行授权、活动定时器不得阻止停用、免费独立运行规范：openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/plugin-quickjs-runtime/spec.md
- openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/manage-plugins / 插件列表、安装和详情中的明确授权原因、持久阻断与恢复动作规范：openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/manage-plugins/spec.md
- openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/plugin-marketplace-acquisition / 购买前显著披露联网条件、正式安装授权及凭证到期不重复收费规范：openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/plugin-marketplace-acquisition/spec.md
- openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/plugin-developer-tooling / CLI签名许可配置、独立正式包与私有在线送审材料边界规范：openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/plugin-developer-tooling/spec.md
- openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/account-lifecycle-client-access / 退出切号及账号截止撤销付费运行能力、保留独立本地成果规范：openspec/changes/archive/2026-11-06-enforce-paid-plugin-online-authorization/specs/account-lifecycle-client-access/spec.md

- openspec/changes/archive/2026-10-18-add-cli-plugin-publishing / 本机终端账号登录、固定私有源码及签名包商城送审、审核状态和中断恢复的 CLI 提案，19 项完成及验证边界：openspec/changes/archive/2026-10-18-add-cli-plugin-publishing/proposal.md
- openspec/changes/archive/2026-10-18-add-cli-plugin-publishing / 原有账号与 HMAC 协议、受保护凭据、完整源码清单、独占工程房间与版本围栏、不可变包和资料、幂等恢复及分发边界设计：openspec/changes/archive/2026-10-18-add-cli-plugin-publishing/design.md
- openspec/changes/archive/2026-10-18-add-cli-plugin-publishing / CLI 请求和账号、源码与工程同步、资料签名送审、恢复查询、安装副本及真实环境联合验收任务清单，19 项完成及保留的证据边界：openspec/changes/archive/2026-10-18-add-cli-plugin-publishing/tasks.md
- openspec/changes/archive/2026-10-18-add-cli-plugin-publishing / CLI 实施范围、Node 22 工作区及隔离提交副本回归、Linux/macOS/Windows 实机验证、分发包摘要、Studio 与文档互操作、真实双账号/网关恢复、宿主安装运行升级及归档校验边界：openspec/changes/archive/2026-10-18-add-cli-plugin-publishing/implementation.md
- openspec/changes/archive/2026-10-18-add-cli-plugin-publishing/specs/plugin-developer-tooling / 终端登录、会话隔离、认证请求、固定安全源码、明确工程绑定、房间同步、商城送审、媒体资料、幂等恢复和真实审核状态增量规范：openspec/changes/archive/2026-10-18-add-cli-plugin-publishing/specs/plugin-developer-tooling/spec.md

- openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery / 运行端作者公开插件浏览、四类运行端登录设备安装目标、逐插件记录及复用 Pro 同设备插件清单与数据恢复的变更提案：openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery/proposal.md
- openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery / 作者查询与商城状态复用、Web精确运行端设备类型白名单、逐键意愿和离线待写、同一候选密文重试、来源账号门控与混合数据保护、正式安装、加密插件快照、容量限制与恢复失败保护设计：openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery/design.md
- openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery / 作者入口与筛选返回、运行端设备类型来源限制、逐插件安装记录、离线重试、插件快照接入、同设备恢复及跨平台联合验收实施任务：openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery/tasks.md
- openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery/specs/plugin-marketplace-author-catalog / 运行端作者公开插件入口、组合筛选分页、详情返回、迟到响应隔离及复用购买安装规范：openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery/specs/plugin-marketplace-author-catalog/spec.md
- openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery/specs/plugin-device-task-execution / 共用设备设置安装记录、Web仅选择Android/IOS/JVM/JS运行端设备、安全补装、主动卸载、离线待写与账号隔离规范：openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery/specs/plugin-device-task-execution/spec.md
- openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery/specs/plugin-device-recovery / 同设备插件清单和数据备份、软件重装恢复、主动卸载与完整性失败保护规范：openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery/specs/plugin-device-recovery/spec.md
- openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery/specs/sync-pro-configuration-settings / 将插件快照接入既有设置 API 与历史配置恢复流程的增量规范：openspec/changes/archive/2026-10-21-add-plugin-device-task-recovery/specs/sync-pro-configuration-settings/spec.md

- 根目录 / 插件市场已选 App Store 目录及 BottomSheet 筛选的视觉对照、修正记录、真实 Compose 截图与验证边界：design-qa.md
- openspec/changes/archive/2026-10-21-add-plugin-marketplace / FolderSpan 商城独立页面范围、历史初稿、已选 App Store 风格目录与 BottomSheet 筛选、窗口和安装状态以及 Studio 跨产品边界：openspec/changes/archive/2026-10-21-add-plugin-marketplace/visual-directions.md

- openspec/changes/archive/2026-10-21-add-plugin-marketplace / 领域契约、10% 平台抽成与订单冻结、客户端真实扫码/debug 模拟支付及 2026-10-20 假数据验收范围、桌面 Preferences 键长约束及原单恢复、权限及跨仓实现设计：openspec/changes/archive/2026-10-21-add-plugin-marketplace/design.md（管理员功能依赖 FolderSpanAdmin 的 add-plugin-marketplace-management 提案，用户侧不提供管理入口）
- openspec/changes/archive/2026-10-21-add-plugin-marketplace / FolderSpan 商城职责、跨仓接口依赖与独立页面设计提案：openspec/changes/archive/2026-10-21-add-plugin-marketplace/proposal.md（管理员功能依赖 FolderSpanAdmin 的 add-plugin-marketplace-management 提案，用户侧不提供管理入口）
- openspec/changes/archive/2026-10-21-add-plugin-marketplace/specs/plugin-marketplace-acquisition / plugin-marketplace-acquisition 增量需求、支付渠道/动作、平台存储键限制、幂等重试绑定、权益及生命周期恢复场景规范：openspec/changes/archive/2026-10-21-add-plugin-marketplace/specs/plugin-marketplace-acquisition/spec.md
- openspec/changes/archive/2026-10-21-add-plugin-marketplace/specs/plugin-marketplace-catalog / plugin-marketplace-catalog 增量需求与场景规范：openspec/changes/archive/2026-10-21-add-plugin-marketplace/specs/plugin-marketplace-catalog/spec.md（管理员职责已移交 FolderSpanAdmin，用户侧不提供管理入口）
- openspec/changes/archive/2026-10-21-add-plugin-marketplace / 36/36 完成与归档、真实审核和正式安装、模拟支付与冻结订单、桌面存储修复及原始验收记录：openspec/changes/archive/2026-10-21-add-plugin-marketplace/tasks.md（后台审核与账务联调通过，用户侧不提供管理入口；实机与用户指定 mock 支付范围已完成，真实资金交易未执行）

- openspec/changes/archive/2026-10-21-add-cloud-plugin-development / 平台开发 URL、设备证明、有限租约、跨网络构建与现有 DevTools 适配的宿主提案，承接 Studio 平台总提案中的宿主待办：openspec/changes/archive/2026-10-21-add-cloud-plugin-development/proposal.md
- openspec/changes/archive/2026-10-21-add-cloud-plugin-development / 可信 origin、Ed25519 内存身份、租约停止、WSS 与构建归属、语言和敏感内容边界及跨仓任务映射设计：openspec/changes/archive/2026-10-21-add-cloud-plugin-development/design.md
- openspec/changes/archive/2026-10-21-add-cloud-plugin-development / 宿主云端开发入口、证明、租约、热重载、调试反馈和真实跨网络验收实施与验证清单，可信链接/证明/构建复用及可控时钟、传输、迟到响应验证，含编译测试、同 ID 真云隔离与 Studio 商业链路证据、20/21 按用户要求归档及公网跨网络 5.2 未验边界：openspec/changes/archive/2026-10-21-add-cloud-plugin-development/tasks.md
- openspec/changes/archive/2026-10-21-add-cloud-plugin-development/specs/plugin-cloud-development / 平台链接显式确认、设备身份、撤销、有界中继、构建验证和真实能力规范：openspec/changes/archive/2026-10-21-add-cloud-plugin-development/specs/plugin-cloud-development/spec.md
- openspec/changes/archive/2026-10-21-add-cloud-plugin-development/specs/plugin-development-mode / 保留本地 CLI 重连并增加云端租约、epoch 失效停止与重新配对的增量规范：openspec/changes/archive/2026-10-21-add-cloud-plugin-development/specs/plugin-development-mode/spec.md

- .codex/skills/folderspan-plugin-docs-sync / 仅同步影响插件开发者的公开契约、开发流程与限制，含教程全量检查、操作步骤与示例、Mermaid 图表、编译配置变更后的服务重启与实际预览验收及可配置教程目录：.codex/skills/folderspan-plugin-docs-sync/SKILL.md

- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p / 原生 P2P 设计：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/design.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p / 原生 P2P 提案：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/proposal.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/connect-browser-device-webrtc / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/connect-browser-device-webrtc/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/connected-device-messaging / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/connected-device-messaging/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/device-session-over-webrtc / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/device-session-over-webrtc/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/headless-management-api / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/headless-management-api/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/headless-runtime / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/headless-runtime/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/host-device-file-streams / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/host-device-file-streams/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/native-p2p-transport / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/native-p2p-transport/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/web-management-client / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/web-management-client/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-data-channel-file-transfer / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-data-channel-file-transfer/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-device-bookmark-rpc / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-device-bookmark-rpc/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-device-file-rpc / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-device-file-rpc/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-device-file-transfer-performance / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-device-file-transfer-performance/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-device-path-rpc / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-device-path-rpc/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-device-rpc / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-device-rpc/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-ice-connectivity / 原生 P2P 规格差异：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-ice-connectivity/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/account-lifecycle-client-access / 跨网会话与账号撤权：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/account-lifecycle-client-access/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/device-tls-session-transport / 设备监听和传输反馈边界：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/device-tls-session-transport/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/file-utility-access-control / 原生设备文件权限：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/file-utility-access-control/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/handle-device-share-requests / 跨网分享保存：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/handle-device-share-requests/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/http-file-transfer-status / 设备流控和 HTTP 分享边界：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/http-file-transfer-status/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/manage-file-operation-tasks / 文件流暂停与取消：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/manage-file-operation-tasks/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/mcp-automation-tools / 自动化设备查询与审批：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/mcp-automation-tools/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/refresh-device-scan / Web 设备发现：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/refresh-device-scan/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/share-to-device-device-copy / 设备分享与复制通道：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/share-to-device-device-copy/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/streaming-small-file-archive-transfer / 原生会话 FSAR2 归档：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/streaming-small-file-archive-transfer/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-signaling-server / 官方房间的原生对等协商：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/specs/webrtc-signaling-server/spec.md
- openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p / 原生 P2P 实施、交付与性能验收任务：openspec/changes/archive/2026-12-18-replace-webrtc-with-native-p2p/tasks.md
- openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms / Pro 官方跨网房间的变更目的和交付范围：openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/proposal.md
- openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms / Pro 模块、官方网关、设备传输、成员与跨实例信令设计：openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/design.md
- openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms / 官方跨网房间和按仓库交付的验收任务：openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/tasks.md
- openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms / 官方房间的验收证据与本轮验证记录：openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/verification.md
- openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/specs/official-webrtc-rooms / 个人房间、房间分享、成员审批与批量操作、数量与通知、撤权：openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/specs/official-webrtc-rooms/spec.md
- openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/specs/view-webrtc-settings / Pro 房间入口、界面称呼和旧配置处理：openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/specs/view-webrtc-settings/spec.md
- openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/specs/drawer-webrtc-server-connections / Pro 侧边栏、官方房间和设备可见性：openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/specs/drawer-webrtc-server-connections/spec.md
- openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/specs/connect-browser-device-webrtc / 通过 JVM Runtime 认证的浏览器官方信令：openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/specs/connect-browser-device-webrtc/spec.md
- openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/specs/webrtc-ice-connectivity / 官方房间的直连与 TURN 路径：openspec/changes/archive/2026-12-18-add-direct-invites-and-shared-webrtc-rooms/specs/webrtc-ice-connectivity/spec.md

- openspec/specs/manage-network-drives / 网络新增编辑、内容加密无分隔线的单密码框与1024字符安全密码生成、独立于连接字段的草稿、离线预设保存和联网验证主规范：openspec/specs/manage-network-drives/spec.md



- docs/delivery / EFAB、顶栏紧接首卡片、移除其他本机目录入口，复制目标资源聚合卡片内边距、来源增删、目录批量 Dialog、位置移除、来源清单、旧设备兼容、跨平台验证证据及检查限制：docs/delivery/add-copy-destination-page.md
- openspec/specs/copy-destination-selection / 复制目标页主规范：资源与保存位置多选、EFAB、来源编辑、失效恢复和实时发现：openspec/specs/copy-destination-selection/spec.md
- openspec/specs/unified-storage/multi-storage / 多目标复制身份、一次性受理、独立重试、部分失败与读写授权边界主规范：openspec/specs/unified-storage/multi-storage/spec.md
- openspec/changes/archive/2026-11-10-add-copy-destination-page / EFAB、顶栏紧接首卡片、移除其他本机目录入口，Material 3 资源聚合卡片、来源增删、目录批量 Dialog、位置移除、来源清单、主目录多选、追加目录与普通后台任务提案：openspec/changes/archive/2026-11-10-add-copy-destination-page/proposal.md
- openspec/changes/archive/2026-11-10-add-copy-destination-page / EFAB、顶栏紧接首卡片、移除其他本机目录入口，主目录默认值、紧凑卡片内边距与实时资源状态、来源增删、目录批量 Dialog、位置移除与 Material 3 瀑布网格、来源 BottomSheet、目录追加、准确任务及发布兼容设计：openspec/changes/archive/2026-11-10-add-copy-destination-page/design.md
- openspec/changes/archive/2026-11-10-add-copy-destination-page / EFAB、顶栏紧接首卡片、移除其他本机目录入口，资源默认目录、资源聚合卡片、来源增删、目录批量 Dialog、位置移除、来源清单、目录批量选择、位置移除、空清单与提交锁定、窗口移除、旧设备协议兼容与分层验收实施任务：openspec/changes/archive/2026-11-10-add-copy-destination-page/tasks.md
- openspec/changes/archive/2026-11-10-add-copy-destination-page/specs/copy-destination-selection / EFAB、顶栏紧接首卡片、移除其他本机目录入口，资源主目录、紧凑卡片与实时资源状态、来源增删、目录 Dialog、瀑布网格、来源文件清单、追加目录、Material 3 交互、失效移除与后台任务增量规范：openspec/changes/archive/2026-11-10-add-copy-destination-page/specs/copy-destination-selection/spec.md
- openspec/changes/archive/2026-11-10-add-copy-destination-page/specs/unified-storage/multi-storage / 跨类型目标快照、一次性受理、重复提交保护及读写授权分离增量规范：openspec/changes/archive/2026-11-10-add-copy-destination-page/specs/unified-storage/multi-storage/spec.md
- openspec/changes/archive/2026-11-11-extend-network-content-encryption / 十种可写网络协议的通用内容加密、同密码跨设备恢复及简化表单提案：openspec/changes/archive/2026-11-11-extend-network-content-encryption/proposal.md
- openspec/changes/archive/2026-11-11-extend-network-content-encryption / 可移植密码位置、独立认证提交、元数据与对象验证分层、有界批量读取、并发冲突、Runtime 隔离与开发态交付边界设计：openspec/changes/archive/2026-11-11-extend-network-content-encryption/design.md
- openspec/changes/archive/2026-11-11-extend-network-content-encryption / 密钥、提交记录、共享访问、Web、表单及十协议与移动端实际验收的实施任务：openspec/changes/archive/2026-11-11-extend-network-content-encryption/tasks.md
- openspec/changes/archive/2026-11-11-extend-network-content-encryption/specs/unified-storage/encryption / 密码恢复、跨后端认证提交、完整性与初始化保护增量规范：openspec/changes/archive/2026-11-11-extend-network-content-encryption/specs/unified-storage/encryption/spec.md
- openspec/changes/archive/2026-11-11-extend-network-content-encryption/specs/manage-network-drives / 默认持久保存、紧凑加密控件、密码弹窗及首次保存生命周期增量规范：openspec/changes/archive/2026-11-11-extend-network-content-encryption/specs/manage-network-drives/spec.md
- openspec/changes/archive/2026-11-11-extend-network-content-encryption/specs/access-network-drives / 十种可写协议的加密访问、稳定逻辑身份与普通文件兼容增量规范：openspec/changes/archive/2026-11-11-extend-network-content-encryption/specs/access-network-drives/spec.md
- openspec/changes/archive/2026-11-11-extend-network-content-encryption/specs/web-management-client / Runtime 密码处理、受保护通道、上下文失效及诚实错误状态增量规范：openspec/changes/archive/2026-11-11-extend-network-content-encryption/specs/web-management-client/spec.md
- openspec/specs/share-to-device-device-copy / 设备分享审批、设备复制传输与 BottomSheet 多设备批量发送规范：openspec/specs/share-to-device-device-copy/spec.md
- openspec/changes/archive/2026-11-06-share-to-multiple-devices / 多设备分享与统一确认提案：openspec/changes/archive/2026-11-06-share-to-multiple-devices/proposal.md
- openspec/changes/archive/2026-11-06-share-to-multiple-devices / Material 3 默认外观、BottomSheet 多选排版与原有单设备提交复用设计：openspec/changes/archive/2026-11-06-share-to-multiple-devices/design.md
- openspec/changes/archive/2026-11-06-share-to-multiple-devices / 多设备分享实现和验证任务：openspec/changes/archive/2026-11-06-share-to-multiple-devices/tasks.md
- openspec/changes/archive/2026-11-06-share-to-multiple-devices / 多设备分享、Material 3 默认外观与 BottomSheet 排版测试、窗口截图及完整检查限制：openspec/changes/archive/2026-11-06-share-to-multiple-devices/verification.md
- openspec/changes/archive/2026-11-06-share-to-multiple-devices/specs/share-to-device-device-copy / BottomSheet 多选发送、确认返回与原有单设备行为一致性规范：openspec/changes/archive/2026-11-06-share-to-multiple-devices/specs/share-to-device-device-copy/spec.md
- docs / 跨模块文档分类、主题索引与维护约定：docs/README.md
- docs/delivery / App Store 普通版中英文上架准备、Apple 隐私清单、Mac 商店沙盒目录书签、本机库加载适配、签名打包命令、各平台检查结果与生产验收边界，含可跳过协议的本地模式、功能解锁与 Web 执行设备边界：docs/delivery/appstore-preparation.md
- docs/delivery / 普通版 iOS 与 macOS 的法国销售状态、加密实现清单、ANSSI 申报、Apple 文稿关联与恢复法国供应待办：docs/delivery/app-store-france-launch.md
- docs/delivery / FolderSpan CI 单 Pro 单格式与本地多格式打包、私有 Pro 固定的 Pro 与插件子模块和分别授权的只读令牌、Android、桌面端（含 macOS 中英文原生安装器、签名公证、双架构 Linux 与 Windows ARM64 便携包、Nucleus/Tao 原生库、Linux GStreamer 视频依赖、Linux x64 EGL 和 Windows x64 BGRA 重建锁）、原生 FolderSpanHeadless 的启动与无内置界面、JS/Wasm 便携打包、iOS 普通版与 Pro 版及网页端发布版打包命令、Apple CI 自动签名与版本覆盖、JS/Wasm 独立分发与可选兼容合包、体积优化与字体回退、网页端编译内存、签名准备及产物位置：docs/delivery/release-packaging.md
- docs/delivery / FolderSpan master 分支持续集成与预览触发、私有 Pro 与插件子模块及各自的只读访问令牌配置、共享 Linux 虚拟显示与音频测试环境、macOS 原生安装器测试与打包、Apple 商店签名与官网公证工作流入口、X11 输入扩展运行库及分支缓存、正式网关与网页端内存/超时配置、JS/Wasm 独立目标、Pro 单版本与每个平台架构单格式构建矩阵、客户端发布工作流及标签、公开 Headless 普通版与私有 Pro 构建、跨平台 Bash 打包、独立发布草稿、Android 临时签名密钥配置、私钥解密排查及源码/R8 配置、多平台产物和故障排查：docs/delivery/ci-cd-pipeline.md
- docs/delivery / 既有 build-release 工作流内的 Apple CI/CD、统一手动与标签发布入口、固定 Pro 商店构建、iOS 主应用及分享扩展 IPA 签名导出、Mac App Store 单架构 PKG、官网双架构 Developer ID 签名公证与票据装订、证书及描述文件 Secrets、版本构建号、渠道开关与临时钥匙串清理：docs/delivery/apple-ci-cd.md
- app/desktopApp/installer / macOS 原生中英文安装器、复制与替换保护、路径隔离、最低系统版本同步、预览测试、Gradle 与持续集成接入和签名公证：app/desktopApp/installer/README.md
- docs/networking / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/网页端与断点续传）、开发态密码位置、认证追加提交、目录元数据与对象完整验证边界、有界批量读取、逻辑文件/目录操作矩阵、普通文件混用、临时空间及原生能力限制：docs/networking/network-protocol-requirements.md
- docs/networking / iOS 原生网络依赖（FTP/SFTP/SMB）：docs/networking/ios-native-libs.md
- docs/networking / 设备 HTTP 路由客户端 requestId、batchId 请求取消说明（远程分享使用会话，不在此范围）：docs/networking/http-client-request-cancel.md
- docs/networking / MCP 流式 HTTP 服务，覆盖监听生命周期、回环与局域网 HTTPS、旧令牌 17 项权限与普通版 34 个及 Pro 额外 2 个工具的兼容快照、P2P 别名、v2.1 资源规则与迁移、单次审批、设置读写、实际监听控制、调用跟踪与审计、数据去向、两套协议入口、按业务入口的操作与验收对照、文件保护、终态清理、同步预览、回退保护与隔离数据对照：docs/networking/mcp-http-server.md

- openspec/specs/paid-plugin-online-authorization / 正式付费插件当前账号设备授权、退出切号、退款断网五秒停止、凭证免费续签与显著可访问提示规范：openspec/specs/paid-plugin-online-authorization/spec.md
- openspec/specs/headless-management-api / WebSocket 管理与 HTTP 正文服务、宿主设备帧与直接文件流、客户端业务归属、同源与可信来源白名单、完整文件名与冲突原因、轻量递归目录统计、文件符号链接边界及资源生命周期主规范：openspec/specs/headless-management-api/spec.md
- docs/networking / 同账号设备局域网自动连接（含本机默认关闭开关、五分钟可信快照、严格身份字段、显式授权模式、发现/连接签名证明、防重放与临时授权撤销）：docs/networking/account-device-lan-auto-connect.md
- docs/networking / 官方跨网房间、设备会话、ICE 候选与双栈 TURN 验收：docs/networking/device-session-over-webrtc.md
- docs/networking / 唯一 FSAR2 小文件流格式、编解码器能力协商、会话/WebRTC/链接分享映射、设备分享会话边界与跨平台回滚说明：docs/networking/fsar-stream-transfer.md
- docs/product / 各平台权限检查、显式申请与设置入口、Android 通知总开关及拒绝恢复、iOS/macOS 局域网、Windows/Linux 通知和防火墙引导、网页站点与文件授权说明、未知状态及可选高级权限：docs/product/permissions.md
- docs/product / 通知开发说明、各平台权限、跨平台原生动作和前后台分发策略、账号通知 Markdown 与路由、公开公告及应用更新客户端，以及 SyncRun 任务通知的确认/详情路由、去重、级别和脱敏边界、组运行快照模式与实际目标提示：docs/product/notifications.md
- docs/product / 本地/设备/会话分享/网络/WebRTC 任务传输与状态提示文本说明（含目录创建路径、扫描速度/并发与传输剩余时间）；含异常残留路径与占用空间提示、取消自动清理、重启核对、终态删除及清理失败重试/直接删除文案，含同步实时速度、实际文件并发和设备/接收/退避等待：docs/product/transfer-task-status-texts.md
- docs/product / 设置与数据同步白名单（含逐插件安装意愿、加密业务快照、同设备恢复与容量边界、远端覆盖、访问密钥、同步分类与凭据包装密钥、单项上传及失败补推、设备 ID 与动态名称边界，同步任务四模式、参与集合及当前对象引用、本机记录/基线/待确认/恢复/时区数据与临时产物归属隔离、版本限制，以及“自动连接我的设备”、公告已读水位线等本机排除项）、本机固定目标/源绑定与实际参与端排除、分类计数及分页回收/恢复明细均排除在快照外、内容加密单密码框及1024字符生成密码的独立草稿不持久化、离线待验证意图与本机密钥边界：docs/product/settings-sync-whitelist.md
- data/main / DiskMenuPermission：core/src/commonMain/kotlin/com/folderspan/data/main/DiskMenuPermission.md
- docs/product / 同步任务四模式、普通及多目标参与范围、手动添加备份目录与移除推荐入口、旧推荐任务保留执行和编辑确认、模式编辑、更新模式可选冻结预览与通知、删除阈值、回收和中断恢复路径、定时与补跑、设备连接与网络去抖事件、条件等待与本次手动覆盖、最大文件并发、字节调速、共享会话预算和可取消等待，以及元数据比较与校验边界、旧推荐目标本机固定、账户变化重确认、历史实际参与端、分类结果分页和回收/恢复路径、Android唯一系统排程及停止重试、Android16系统执行许可与中断重试：docs/product/sync-tasks.md
- ui/components/drawer / 抽屉展开/收起：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/README.md
- service/http / 代理指南（HTTP 客户端、原始 HTTP 路由及无兼容回退的独立设备分享审批 TLS 端点规范）：core/src/commonMain/kotlin/com/folderspan/service/http/AGENTS.md
- service/operation / 代理指南（通用操作遍历/文件执行并发与端点策略组件）：core/src/commonMain/kotlin/com/folderspan/service/operation/AGENTS.md
- proMain / 代理指南（独立 Pro Kotlin Multiplatform 模块、com.folderspan.pro 源码位置、分层、网络会话、普通用户文案与界面状态规范）：proMain/AGENTS.md
- ui/screen/network/form / 原有网络添加、编辑页面共用的协议表单、统一存储字段及授权状态：app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/network/form/README.md
- ui / 界面开发代理指南概览：app/shared/src/commonMain/kotlin/com/folderspan/ui/AGENTS.md
- ui/components / 组件规范：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/README.md
- openspec/changes/archive/2026-10-04-cleanup-unfinished-task-data-on-delete / 取消后删除任务的半成品清理、完成成果保护与失败弹窗变更提案：openspec/changes/archive/2026-10-04-cleanup-unfinished-task-data-on-delete/proposal.md
- openspec/changes/archive/2026-10-04-cleanup-unfinished-task-data-on-delete / 独立残留清单、端点归属与交付、取消收尾、共享删除协调、失败选择及兼容迁移设计；含 v1.0.0 发布核对及各端点实施能力矩阵：openspec/changes/archive/2026-10-04-cleanup-unfinished-task-data-on-delete/design.md
- openspec/changes/archive/2026-10-04-cleanup-unfinished-task-data-on-delete / 清单持久化、产物生命周期、删除清理、共享弹窗、MCP 和跨平台验证实施任务：openspec/changes/archive/2026-10-04-cleanup-unfinished-task-data-on-delete/tasks.md
- openspec/changes/archive/2026-10-04-cleanup-unfinished-task-data-on-delete/specs/manage-file-operation-tasks / 残留归属、取消后清单保留、终态清理范围、失败弹窗与多入口一致性增量规范：openspec/changes/archive/2026-10-04-cleanup-unfinished-task-data-on-delete/specs/manage-file-operation-tasks/spec.md
- openspec/changes/archive/2026-10-04-cleanup-unfinished-task-data-on-delete/specs/mcp-automation-tools / MCP 终态任务删除的残留清理、失败错误、重复请求和活跃任务保护增量规范：openspec/changes/archive/2026-10-04-cleanup-unfinished-task-data-on-delete/specs/mcp-automation-tools/spec.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads / 复用既有分享入口、URL 元数据进入侧栏来源与粘贴确认下载的变更提案：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/proposal.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads / 移除独立导入桥接、URL 文件浏览与目标交付、延迟分享、任务数据映射及成功清理设计：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/design.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads / 分享入口复用、URL 交付与任务清理、桥接移除回归及跨端编译、验收范围、用户确认收尾和归档记录：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/tasks.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/open-clipboard-items / URL 元数据文件列表、复制粘贴下载确认与隐私日志增量规范：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/open-clipboard-items/spec.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/paste-clipboard-files / 多平台剪贴板文件优先及非编辑态文字转交增量规范：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/paste-clipboard-files/spec.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/pasted-url-downloads / 主动粘贴 URL 下载任务、响应检查、重试、请求头、线程、通用任务数据映射、结果交付与成功任务清理规范：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/pasted-url-downloads/spec.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/share-list-drop-import / 外部文件分享导入、URL 系统分享文件列表、下载结果合并与资源生命周期规范：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/share-list-drop-import/spec.md
- openspec/changes/archive/2026-10-10-add-quickjs-plugin-system / 随 Pro 提供的全平台 QuickJS 第三方 JS 插件系统、宿主 SDK 三来源模块解析、侧载安装、权限、工具箱页面与文件动作变更提案：openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/proposal.md
- openspec/changes/archive/2026-10-10-add-quickjs-plugin-system / 跨平台 QuickJS 架构、宿主版本化 SDK 模块、私有桥接、唯一 v1 三种正式包模式、独立认证分桶与原子换桶设计：openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/design.md
- openspec/changes/archive/2026-10-10-add-quickjs-plugin-system / 跨平台 QuickJS 插件、签名 runtimeModules、宿主模块加载、三种模式安装、独立认证注册记录、宿主 SDK 协调及 Desktop/Web 手工验收完成、61/61 收尾任务：openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/tasks.md
- openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/plugin-package / 插件包与签名 runtimeModules 清单、名称和描述字符串、侧载安装、升级与数据生命周期规范：openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/plugin-package/spec.md
- openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/plugin-toolbox-pages / 工具箱页面入口、标题仅用字符串、声明式组件树与导航规范：openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/plugin-toolbox-pages/spec.md
- openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/plugin-file-actions / 文件动作字符串标题、匹配条件、菜单呈现与调用上下文规范：openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/plugin-file-actions/spec.md
- openspec/changes/archive/2026-10-10-add-plugin-development-mode-and-widget-sdk / API 版本 1、宿主 SDK external、开发页直接配对、保存即刷新、唯一 TypeScript Widget 页面、内部导航与工具箱可见性变更提案：openspec/changes/archive/2026-10-10-add-plugin-development-mode-and-widget-sdk/proposal.md
- openspec/changes/archive/2026-10-10-add-plugin-development-mode-and-widget-sdk / 当前 API 1 Material 3 Widget、宿主 SDK external 与能力握手、统一路由组件身份、完整快照、源码诊断和三种正式包模式设计：openspec/changes/archive/2026-10-10-add-plugin-development-mode-and-widget-sdk/design.md
- openspec/changes/archive/2026-10-10-add-plugin-development-mode-and-widget-sdk / Widget SDK、内存热更新、完整快照、三种模式打包和源码诊断 56/56 完成任务；含 Desktop、Android 真机、iOS 模拟器及完整 JS/Wasm 实测：openspec/changes/archive/2026-10-10-add-plugin-development-mode-and-widget-sdk/tasks.md
- openspec/changes/archive/2026-10-10-add-plugin-development-mode-and-widget-sdk/specs/plugin-widget-sdk / API 版本 1、开发页直接配对与不可用状态、TypeScript Widget、内部导航与传参返回、完整快照拒绝缺项、自动状态与生命周期、组件身份、Material 3 与 Modifier 布局及上下文规范：openspec/changes/archive/2026-10-10-add-plugin-development-mode-and-widget-sdk/specs/plugin-widget-sdk/spec.md
- openspec/changes/archive/2026-10-10-add-plugin-development-mode-and-widget-sdk/specs/plugin-development-mode / 开发页直接配对、显式项目授权与离线撤销、revision 更新、状态恢复与重启、失败恢复、权限及正式环境隔离和重连规范：openspec/changes/archive/2026-10-10-add-plugin-development-mode-and-widget-sdk/specs/plugin-development-mode/spec.md
- openspec/changes/archive/2026-10-10-add-plugin-development-mode-and-widget-sdk/specs/plugin-developer-tooling / TypeScript 工具链、宿主 SDK external、runtimeModules 生成、开发能力握手、源码诊断、强制签名、撤销开发配对后的正式运行与跨设备三种模式发布规范：openspec/changes/archive/2026-10-10-add-plugin-development-mode-and-widget-sdk/specs/plugin-developer-tooling/spec.md
- plugin/wasm / 独立仓库文档链接与宿主构建位置、定制 QuickJS WASM、原生适配层与自有引擎、Windows/macOS JNI 重建入口、拒绝追踪语义和验证命令：plugin/wasm/README.md
- openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/plugin-quickjs-runtime / Pro 专属构建、包内与宿主 SDK 模块解析、私有 folderspan 桥接、跨平台 QuickJS 隔离、资源上限与不可用降级规范：openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/plugin-quickjs-runtime/spec.md
- openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/plugin-permissions / 插件权限声明、同意与撤销、运行时检查与单项申请、按路径文件边界及网络域名白名单规范：openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/plugin-permissions/spec.md
- openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/plugin-host-api / 可信宿主 SDK 私有 folderspan 桥接、权限检查与申请、键值存储、文件、网络、通知、闹钟、定时器与日志接口规范：openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/plugin-host-api/spec.md
- openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/manage-plugins / 管理页、三种模式签名安装、外部密钥选择、仅诊断的签名者冲突提示与启停权限日志规范：openspec/changes/archive/2026-10-10-add-quickjs-plugin-system/specs/manage-plugins/spec.md
- openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc / 共享 Session 运行时、一次性审批授权与有界字节通道设计：openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/design.md
- openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc / WebRTC 复用统一 Device Session 的变更提案：openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/proposal.md
- openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/connect-browser-device-webrtc / connect-browser-device-webrtc 增量规范：openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/connect-browser-device-webrtc/spec.md
- openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/device-session-over-webrtc / device-session-over-webrtc 增量规范：openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/device-session-over-webrtc/spec.md
- openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/webrtc-data-channel-file-transfer / webrtc-data-channel-file-transfer 增量规范：openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/webrtc-data-channel-file-transfer/spec.md
- openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/webrtc-device-bookmark-rpc / webrtc-device-bookmark-rpc 增量规范：openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/webrtc-device-bookmark-rpc/spec.md
- openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/webrtc-device-file-rpc / webrtc-device-file-rpc 增量规范：openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/webrtc-device-file-rpc/spec.md
- openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/webrtc-device-file-transfer-performance / webrtc-device-file-transfer-performance 增量规范：openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/webrtc-device-file-transfer-performance/spec.md
- openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/webrtc-device-path-rpc / webrtc-device-path-rpc 增量规范：openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/webrtc-device-path-rpc/spec.md
- openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/webrtc-device-rpc / webrtc-device-rpc 增量规范：openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/specs/webrtc-device-rpc/spec.md
- openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc / 实现任务及全平台验证收尾状态：openspec/changes/archive/2026-10-05-reuse-device-session-over-webrtc/tasks.md
- openspec/specs/lan-device-beacon / 局域网签名广播、未验证设备展示、手动证书指纹信任确认与连接限制规范：openspec/specs/lan-device-beacon/spec.md
- openspec/specs/manage-file-operation-tasks / 文件操作任务恢复、失败项重试、共享自适应调速与多端控制，含运行时文件操作、取消与删除、成果保护、清理失败及拖拽任务交接：openspec/specs/manage-file-operation-tasks/spec.md
- openspec/specs/mcp-automation-tools / MCP 自动化工具的权限和任务归属、书签、收藏、最近记录、网络与跨数据源操作、同步模式、待处理状态与运行检查、终态清理及同 ID 重试；设备、网络、分享、文件任务与同步工具：openspec/specs/mcp-automation-tools/spec.md
- openspec/specs/mcp-http-server / MCP Streamable HTTP 传输、会话、Bearer Token 权限、TLS、Host/Origin 校验与限流规范；认证范围、监听地址与各平台生命周期：openspec/specs/mcp-http-server/spec.md
- openspec/specs/plugin-directory-access / 四类来源精确身份、通配目录、用户修改、动态用途、多窗口独立容器弹窗归属与逐次执行边界规范：openspec/specs/plugin-directory-access/spec.md
- openspec/specs/plugin-endpoint-sdk / Endpoint 来源专用对象、本地/设备标准目录和书签、当前授权及引用衔接规范：openspec/specs/plugin-endpoint-sdk/spec.md
- openspec/specs/device-session-over-webrtc / WebRTC 作为统一 Device Session 载体的建连、有序可靠通道、背压、审批绑定与跨平台行为规范：openspec/specs/device-session-over-webrtc/spec.md
- openspec/specs/connect-browser-device-webrtc / 浏览器经 HTTP 信令建立 WebRTC 并在对等连接上完成 Device Session 后暴露远端能力规范：openspec/specs/connect-browser-device-webrtc/spec.md
- openspec/specs/webrtc-data-channel-file-transfer / WebRTC 测试页用生产 Session 协议传文件、多对等会话与进度展示规范：openspec/specs/webrtc-data-channel-file-transfer/spec.md
- openspec/specs/webrtc-device-bookmark-rpc / WebRTC 承载的 Device Session 远端书签与权限复用规范：openspec/specs/webrtc-device-bookmark-rpc/spec.md
- openspec/specs/webrtc-device-file-rpc / WebRTC 承载的 Device Session 文件操作、权限与复制终态规范：openspec/specs/webrtc-device-file-rpc/spec.md
- openspec/specs/webrtc-device-file-transfer-performance / Session 信用量、持久 DataChannel 与并发流隔离的 WebRTC 传输规范：openspec/specs/webrtc-device-file-transfer-performance/spec.md
- openspec/specs/webrtc-device-path-rpc / WebRTC 承载的 Device Session 远端路径浏览、权限与符号链接边界规范：openspec/specs/webrtc-device-path-rpc/spec.md
- openspec/specs/webrtc-device-rpc / WebRTC 先审批再建连，并用 Device Session 信封承载设备 RPC 的规范：openspec/specs/webrtc-device-rpc/spec.md

- docs/product / 工具箱图片快照、首次页面提交等待与尺寸通知补发、稳定 Canvas 与十四种图表、独立私有插件仓库与可选子模块、v1 包加密与强制签名、API 1 Material 3 Widget、目录授权、Canvas 与十种图表、Compose 语言映射、源码诊断和保留原实例的首帧原子热重载指南；宿主 SDK 外部化、签名模块 ABI、WebSocket DevTools、源码目录树/高亮/基础语法诊断与断连不重放、正式共享及开发独立 Worker、参考目录、Native/Web 有界栈预算及 Android 真机/R8、Apple Keychain、Windows DPAPI 验收范围说明；Windows/macOS 自有 QuickJS JNI 构建、真实图库通过、Darwin 目录 ABI 与构建工具要求、两个 npm 包的静态只读仓库、作用域在线安装与当前开发版本直接替换、统一 HTTPS 仓库、模板 .npmrc 与禁止文件依赖安装；私有文件管理、软件主题与打开自动连接；实际安装快照排查与 Application 右侧独立私有文件主标签；代码区独立滚动、可读选中行与默认软件色板；应用 Logo 与刷新、断线自动恢复；页面服务连接入口、Studio 可信云链接、Ed25519 临时设备身份、双时钟租约失效锁存、离线撤销防迟到响应复活、有界 WSS 与各平台未验收边界；当前开发者服务的工程租约、活跃与回收站分块上传、产物、会话票据、发布及账务接口约定、插件管理与开发页 Snackbar 操作提示；新增开发者发布规范草案入口，含正式插件 KV 账号隔离、云端使用资格、前台同步及容量限制；Compose API 参考统一在文档站查阅；云端开发默认信任 folderspan.com，支持自建来源覆盖；补充正式许可候选与在线执行边界、必填许可示例、显著提示、无界面状态查询的账号隔离、iOS 前后台停止与重新在线验证及实际未验收范围；桌面目标插件无窗口命令、独占资料目录、持续在线、NDJSON 状态与安全退出码：docs/product/plugin-development.md
- plugin/sdk / 受控对话框、系统分享、独立任务、改名预演、文件流、搜索、元数据、批量操作、归档、摘要、编码、PDF 处理、平台支持矩阵、按类型 Provider 外观、受管组件、命令与页面、临时引用、运行环境、授权账号和受限文件选择：plugin/sdk/README.md
- plugin/examples/markdown-preview / 声明 Markdown 打开方式、向隐藏页面交付选择、处理关闭和授权变化的双语示例：plugin/examples/markdown-preview/README.md
- plugin/examples/photo-properties / 受限读取 PNG 与 JPEG 文件头、提交中英文属性、在受管 Widget 切换尺寸和像素总数，处理缺失信息与授权变化：plugin/examples/photo-properties/README.md
- plugin/examples/batch-rename / 通过文件菜单预演一批新名称、修改方案、识别冲突和取消的双语示例：plugin/examples/batch-rename/README.md
- plugin/graphics-api / Compose 图形 API 固定基线、六类平台发布产物与锁定来源核对、可复现的原生标量夹具与同 VM 宿主模块导出检查、原语言映射、默认参数与重载、生成及行为证据范围：plugin/graphics-api/README.md
- plugin/graphics-api / Compose 图形共同闭包的完整声明、参数、返回值与原 Kotlin 签名参考：plugin/graphics-api/reference.md
- plugin/sdk/src/graphics / CanvasWidget 原生承载、页面资源域、输入与显示帧、生命周期和图像编码接口：plugin/sdk/src/graphics/README.md
- plugin/sdk/src/charts / 十四种原生图表的数据、气泡面积与显式分箱/统计/累计、有身份的四种标注、当前布局背景/前景覆盖与稳定绘图回调、控制器、视口与跟随、可访问数据及图像导出接口：plugin/sdk/src/charts/README.md

- plugin/tooling / 快捷键及前台命令、文件属性与无页面模板、离线检查、CLI 构建 SDK 来源、开发配对和显式账号模拟：plugin/tooling/README.md
- plugin/examples/sdk-showcase / 文件菜单显式开页与临时状态、中英多语言课程、逐键回退与语言事件、状态保持和后台消息、保持 1.0.0 的开发示例包；媒体播放课程、合成夹具和生成脚本；插件私有目录免授权读写与 32 MiB 分块文件示例、普通文件目录授权、UI/SDK 独立页面、稳定 Canvas、十四图与滤镜/字体/标注/覆盖/自定义绘制及交互课程、覆盖检查和三种模式签名演示包；宿主 SDK 外部化、签名模块 ABI、Worker 执行与参考目录说明；SDK 与工具使用同一工作树的 0.1.0 配套源码；Compose API 参考统一在文档站查阅，移除应用与示例中的重复参考页：plugin/examples/sdk-showcase/README.md

- docs/product / 全量 Material Symbols 与单 Widget 代码、图标搜索、工具箱图标继承、页面内浮层边界、官网 36 类组件与全部样式、144 个原生工厂、命名插槽、Modifier、主题令牌、按钮、图标按钮与 Card 背景内容色配对及固定高度默认内边距、控制器与唯一 API 1 契约：docs/product/plugin-material3-ui.md
- openspec/changes/archive/2026-10-09-redesign-plugin-ui-material3 / 无兼容层重设计插件 UI、对齐完整 Material 3 与 Expressive 的变更提案：openspec/changes/archive/2026-10-09-redesign-plugin-ui-material3/proposal.md
- openspec/changes/archive/2026-10-09-redesign-plugin-ui-material3 / API 1、UI/SDK 独立工具箱页面、废弃示例清理与测试夹具迁移、页面内浮层、图库全部变体直接展示、原生组件与插槽、控制器协议、插件 Scaffold、删除旧 UI 兼容与迁移及跨平台对照设计：openspec/changes/archive/2026-10-09-redesign-plugin-ui-material3/design.md
- openspec/changes/archive/2026-10-09-redesign-plugin-ui-material3 / Material 3 插件 UI 的实现、UI/SDK 独立页面验证与打包、全量 Material Symbols、单 Widget 代码与布局图库、工具箱图标修复、页面浮层边界、废弃示例与产物清理任务、Linux/Mac/iOS/Android/JS/Wasm 原生对照与输入焦点验收完成、真机操作及全量检查失败范围；Windows 共享 UI 32/32、QuickJS JNI 21/21、真实图库和 Desktop 编译通过，25/25 完成：openspec/changes/archive/2026-10-09-redesign-plugin-ui-material3/tasks.md
- openspec/changes/archive/2026-10-09-redesign-plugin-ui-material3/specs/plugin-material3-ui / 插件 UI/SDK 演示页面分离、Material 3 组件、主题、Modifier、生命周期、控制器、浮层页面边界、全量 Material Symbols 字形、单 Widget 代码及布局同页展示、工具箱图标继承及唯一协议规范：openspec/changes/archive/2026-10-09-redesign-plugin-ui-material3/specs/plugin-material3-ui/spec.md

- plugin/icons / Material Symbols 固定官方修订、Apache-2.0 许可、离线六字形生成与完整码点校验：plugin/icons/README.md

- openspec/specs/plugin-private-storage / 正式包三种加密模式、独立认证分桶、平台包密钥、原子换桶、明文开发与失败关闭主规范：openspec/specs/plugin-private-storage/spec.md
- openspec/changes/archive/2026-10-09-encrypt-plugin-private-storage / v1 三种正式包模式、独立认证分桶与全明文开发提案：openspec/changes/archive/2026-10-09-encrypt-plugin-private-storage/proposal.md
- openspec/changes/archive/2026-10-09-encrypt-plugin-private-storage / AES-GCM 原包密钥与 HMAC 认证分桶索引、独立平台密钥、包摘要、Web 锁、Android/Desktop 文件锁与 iOS 进程互斥、授权变更检测与失败关闭设计：openspec/changes/archive/2026-10-09-encrypt-plugin-private-storage/design.md
- openspec/changes/archive/2026-10-09-encrypt-plugin-private-storage / 唯一 v1 三种模式包、认证分桶、外部密钥选择、攻击回归和冗余清理；Linux/Android/Web 验收、Apple Keychain、Android 真机/R8 与 Windows 真实 DPAPI 和独立 JVM 生命周期补验完成的任务：openspec/changes/archive/2026-10-09-encrypt-plugin-private-storage/tasks.md
- openspec/changes/archive/2026-10-09-encrypt-plugin-private-storage/specs/plugin-private-storage / 唯一 v1 三种模式正式包、独立 HMAC 认证根、明文开发、只导入和重开 AES 包密钥、完整安装包签名与持久签名者校验、失败关闭和保护边界规范：openspec/changes/archive/2026-10-09-encrypt-plugin-private-storage/specs/plugin-private-storage/spec.md

- openspec/changes/archive/2026-10-21-add-plugin-devtools / 仅 npm run dev 接入真实开发实例、六个浏览器检查面板、WebSocket 双向推送、源码目录树/高亮/基础语法检查、全平台断点调试与正式环境隔离的变更提案；私有文件管理、软件主题与打开自动连接；Application 右侧独立私有文件主标签：openspec/changes/archive/2026-10-21-add-plugin-devtools/proposal.md
- openspec/changes/archive/2026-10-21-add-plugin-devtools / 开发服务中转、私有目标协议、开发专用线程与非阻塞 UI 桥接、正式执行隔离、锁定 QuickJS 暂停门槛、开发独立 Worker、WebSocket 推送及同步暂停控制边界、仅开发采集的网络记录归属、有界源码词法分析与诊断及只读目录树设计；私有文件管理、软件主题与打开自动连接；实际安装快照排查与 Application 右侧独立私有文件主标签；代码区独立滚动、可读选中行与默认软件色板；应用 Logo 与刷新、断线自动恢复；页面服务连接入口：openspec/changes/archive/2026-10-21-add-plugin-devtools/design.md
- openspec/changes/archive/2026-10-21-add-plugin-devtools / Native/WASM 暂停、精确异常调试链路、五面板及生产回归完成记录、重连交付验收、分发、教程与严格校验通过、WebSocket 通信与 Sources 目录树/高亮/语法检查验收、55/55 完成、全平台最低调试与实际 SDK Widget/Canvas 验收；私有文件管理、软件主题与打开自动连接；实际安装快照排查与 Application 右侧独立私有文件主标签；代码区独立滚动、可读选中行与默认软件色板；应用 Logo 与刷新、断线自动恢复；页面服务连接入口：openspec/changes/archive/2026-10-21-add-plugin-devtools/tasks.md
- openspec/changes/archive/2026-10-21-add-plugin-devtools / 锁定 QuickJS 基线与候选、生产 Native/WASM 暂停及精确 SDK 未捕获异常策略、最终源码摘要、专用线程与 Canvas 对照、完整五面板真实宿主验收、WebSocket 推送与并发连接生命周期、Sources 高亮/目录树/语法诊断的工具与双浏览器及真实宿主复验、浏览器验收启用方式、新会话重连、资源退出证据及延期平台范围；私有文件管理、软件主题与打开自动连接；实际安装快照排查与 Application 右侧独立私有文件主标签；代码区独立滚动、可读选中行与默认软件色板；应用 Logo 与刷新、断线自动恢复；页面服务连接入口：openspec/changes/archive/2026-10-21-add-plugin-devtools/runtime-spike.md
- openspec/changes/archive/2026-10-21-add-plugin-devtools/specs/plugin-devtools / Console、Elements、Network、Sources、Application 核心检查、源码目录树/语法高亮/基础语法诊断、真实断点单步、目标隔离与有界引用增量规范；私有文件管理、软件主题与打开自动连接；实际安装快照排查与 Application 右侧独立私有文件主标签；代码区独立滚动、可读选中行与默认软件色板；应用 Logo 与刷新、断线自动恢复；页面服务连接入口：openspec/changes/archive/2026-10-21-add-plugin-devtools/specs/plugin-devtools/spec.md
- openspec/changes/archive/2026-10-21-add-plugin-devtools/specs/plugin-development-mode / 仅持续开发会话调试、暂停更新协调、断连清理与离线撤销增量规范：openspec/changes/archive/2026-10-21-add-plugin-devtools/specs/plugin-development-mode/spec.md
- openspec/changes/archive/2026-10-21-add-plugin-devtools/specs/plugin-developer-tooling / npm run dev 工具页面、WebSocket 双向推送及断连不重放、调试能力握手、实际运行构建源码、有界词法/语法分析和访问校验增量规范：openspec/changes/archive/2026-10-21-add-plugin-devtools/specs/plugin-developer-tooling/spec.md
- openspec/changes/archive/2026-10-21-add-plugin-devtools/specs/plugin-quickjs-runtime / 开发调试暂停隔离、Web 调试执行隔离、暂停预算和受信引擎控制增量规范：openspec/changes/archive/2026-10-21-add-plugin-devtools/specs/plugin-quickjs-runtime/spec.md

- openspec/changes/archive/2026-10-21-add-plugin-storage-server-sync / 正式插件 KV 默认双向同步、账号隔离、仅本地大值与卸载恢复的变更提案：openspec/changes/archive/2026-10-21-add-plugin-storage-server-sync/proposal.md
- openspec/changes/archive/2026-10-21-add-plugin-storage-server-sync / 共享 KV 协调、独立账号空间、服务端资格校验、认证快照、逐键映射与删除标记、完整分页、版本确认及前台调度设计：openspec/changes/archive/2026-10-21-add-plugin-storage-server-sync/design.md
- openspec/changes/archive/2026-10-21-add-plugin-storage-server-sync / KV 协调与账号隔离、设置客户端适配、合并与调度、跨平台验收、教程同步实施任务与实测证据：openspec/changes/archive/2026-10-21-add-plugin-storage-server-sync/tasks.md
- openspec/changes/archive/2026-10-21-add-plugin-storage-server-sync/specs/plugin-storage-server-sync / 独立匿名及账号空间与默认自动同步、云端使用资格、离线冲突和删除传播、容量与额度、会话及安装生命周期规范：openspec/changes/archive/2026-10-21-add-plugin-storage-server-sync/specs/plugin-storage-server-sync/spec.md
- openspec/changes/archive/2026-10-21-add-plugin-storage-server-sync/specs/plugin-host-api / 保留现有存储方法与本地容量、补充账号隔离、自动同步、仅本地大值和 Promise 完成语义的增量规范：openspec/changes/archive/2026-10-21-add-plugin-storage-server-sync/specs/plugin-host-api/spec.md

- openspec/changes/archive/2026-10-20-add-plugin-i18n / 插件包独立 i18n 目录、同步翻译与应用语言联动、宿主文案及工具链的变更提案：openspec/changes/archive/2026-10-20-add-plugin-i18n/proposal.md
- openspec/changes/archive/2026-10-20-add-plugin-i18n / 语言字典校验、脚本安全回退、同步 Native/Worker 桥接、SettingsState 语言装配、状态保持与发布依据设计：openspec/changes/archive/2026-10-20-add-plugin-i18n/design.md
- openspec/changes/archive/2026-10-20-add-plugin-i18n / 包与字典、运行时和 SDK、宿主展示、实际 Koin 装配回归、多语言示例课程、自动打包、跨平台验收与教程同步实施任务：openspec/changes/archive/2026-10-20-add-plugin-i18n/tasks.md
- openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-i18n / 语言目录与字典边界、应用语言来源、逐键回退、参数替换、宿主文案、运行时更新与实例隔离增量规范：openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-i18n/spec.md
- openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-package / 可选默认语言配置、原始字符串兜底与安装前语言资源校验增量规范：openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-package/spec.md
- openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-host-api / 同步语言及消息查找桥接、统一错误与后台语言变更事件增量规范：openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-host-api/spec.md
- openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-toolbox-pages / 工具箱本地化标题与排序、页面标题更新及稳定路由增量规范：openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-toolbox-pages/spec.md
- openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-file-actions / 本地化文件动作及插件来源名称、稳定动作匹配增量规范：openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-file-actions/spec.md
- openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-developer-tooling / 双语项目模板、默认语言配置、目录自动打包、签名与失败保护增量规范：openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-developer-tooling/spec.md
- openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-widget-sdk / 应用完整语言上下文、首次构建一致性与语言切换状态保持增量规范：openspec/changes/archive/2026-10-20-add-plugin-i18n/specs/plugin-widget-sdk/spec.md

- docs/product / 插件签名、许可清单、作者候选与平台受控包协议、密文和运行材料边界、持续在线运行守卫、平台生命周期限制及 Paddle 结账构建配置：docs/product/plugin-signing.md
- plugin / 三个独立文件处理示例、扩展工程迁移、受限执行与诊断、独立私有插件仓库结构、SDK 与工具构建、常规 JVM 画刷/着色器、作者 ShaderBrush 九阶段原生对照、Paint 空 Shader 依赖与 Brush 元数据退款及文字缓存/字体更新/720 组布局查询及四种 drawText 原生对照、HTTPS npm 仓库分发、私有文件分块存储和物理路径及可选子模块接入；宿主 SDK 外部化、签名模块 ABI、Worker 执行与参考目录及文档同步资料本地保留说明；Windows/macOS JNI 构建工具、按目标打包及禁止异平台上游库回退、Windows x64 定向构建入口和 macOS 签名核对；Compose API 参考统一在文档站查阅：plugin/README.md

- openspec/changes/archive/2026-10-07-add-plugin-endpoint-sdk / Endpoint 四类来源对象、标准目录、书签与共享入口的变更提案：openspec/changes/archive/2026-10-07-add-plugin-endpoint-sdk/proposal.md
- openspec/changes/archive/2026-10-07-add-plugin-endpoint-sdk / 来源专用 API、标准目录 Session/WebRTC 查询、授权检查及文件引用设计：openspec/changes/archive/2026-10-07-add-plugin-endpoint-sdk/design.md
- openspec/changes/archive/2026-10-07-add-plugin-endpoint-sdk / 四类来源重整、标准目录、SDK、权限与引用测试及教程同步任务：openspec/changes/archive/2026-10-07-add-plugin-endpoint-sdk/tasks.md
- openspec/changes/archive/2026-10-07-add-plugin-endpoint-sdk/specs/plugin-endpoint-sdk / Endpoint 来源专用对象、本地/设备标准目录和书签、当前授权及引用衔接规范：openspec/changes/archive/2026-10-07-add-plugin-endpoint-sdk/specs/plugin-endpoint-sdk/spec.md

- openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts / 方案 A 的稳定 Canvas、十四种图表及滤镜/字体/标注/覆盖/自定义系列与类型交付提案：openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts/proposal.md
- openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts / 方案 A 有限绘图、六项高级能力、十四图、API 31 有界宿主 Path 池、Canvas/Chart/离屏共享头及字体/布局缓存授权与持续计费、模块 ABI 与资源/帧/平台设计及公开类型耦合与冷路径修复后的实际验收上下文：openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts/design.md
- openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts / 稳定 Canvas、六项高级功能与十四图55/55完成任务、现有内核复用、草稿整理与有限八族动态合同、独立默认值及静态CFF OTF实际验收，未验证发布目标按矩阵保留：openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts/tasks.md
- openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts / Any getter 与 Builder 泛型返回冻结、公开 API 限制、正常运行拒绝与冻结源码清单：openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts/draft-audit.md
- openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts / 原完整 Compose 映射 85 项任务及 62/85 冻结状态、范围调整处置与未完成记录：openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts/tasks-full-compose-history.md
- openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts/specs/plugin-canvas-sdk / 稳定 Canvas SDK 形状/路径/文字/图片/图层、Android 有界宿主 Path 借用、Canvas/Chart/离屏共享头与字体/布局缓存持续计费、高级滤镜、授权字体资产及同步/资源规范：openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts/specs/plugin-canvas-sdk/spec.md
- openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts/specs/plugin-canvas-execution / 稳定 Canvas 的同步执行、输入/帧、资源域、导航/重载、权限及预算规范：openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts/specs/plugin-canvas-execution/spec.md
- openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts/specs/plugin-charts / 十四种交互图表、标注/覆盖、自定义系列/类型、统一数据/布局/命中、无障碍及输出规范：openspec/changes/archive/2026-10-11-add-plugin-canvas-and-charts/specs/plugin-charts/spec.md

- openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime / 插件共享 SDK 收归宿主、签名运行时模块 ABI、Compose 分片、参考目录迁移与插件包体积边界变更提案：openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime/proposal.md
- openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime / 三层版本模型、HostSdkRegistry、Native/Web 三来源模块加载、Compose 分片、参考目录和当前开发基线直接切换设计：openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime/design.md
- openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime / 活跃变更协调、宿主模块注册表、清单有效性检查、Native/Web 加载、工具 external、Compose 分片、showcase 精简、跨平台验收及已完成发布前复核与归档任务：openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime/tasks.md
- openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime/specs/plugin-host-sdk-runtime / 可信宿主 SDK 注册表、模块来源边界、按需依赖闭包、跨平台同源与实例隔离规范：openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime/specs/plugin-host-sdk-runtime/spec.md
- openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime/specs/plugin-runtime-module-contract / 签名运行时模块需求、执行前有效性检查、当前开发 ABI、独立版本演进与无需迁移的首次发布基线规范：openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime/specs/plugin-runtime-module-contract/spec.md
- openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime/specs/plugin-sdk-package-boundary / 宿主 SDK external、构建需求证明、开发握手、同源导出、包内容体积和源码诊断规范：openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime/specs/plugin-sdk-package-boundary/spec.md
- openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime/specs/plugin-developer-reference-catalog / 宿主开发参考目录、按需读取、showcase 精简、生成基线一致性和故障隔离规范：openspec/changes/archive/2026-10-09-host-versioned-plugin-sdk-runtime/specs/plugin-developer-reference-catalog/spec.md
- openspec/changes/archive/2026-10-07-restrict-plugin-directory-access / 插件目录白名单、可编辑授权与动态用途申请变更提案：openspec/changes/archive/2026-10-07-restrict-plugin-directory-access/proposal.md
- openspec/changes/archive/2026-10-07-restrict-plugin-directory-access / 目录状态匹配、认证授权、多平台本地目录句柄执行与远端失败关闭设计：openspec/changes/archive/2026-10-07-restrict-plugin-directory-access/design.md
- openspec/changes/archive/2026-10-07-restrict-plugin-directory-access / 目录授权、文件网关、UI/SDK、教程和安全验证实施任务：openspec/changes/archive/2026-10-07-restrict-plugin-directory-access/tasks.md
- openspec/changes/archive/2026-10-07-restrict-plugin-directory-access/specs/plugin-directory-access / 四类来源精确身份、通配目录、用户修改、动态用途与逐次执行边界规范：openspec/changes/archive/2026-10-07-restrict-plugin-directory-access/specs/plugin-directory-access/spec.md
- plugin/ios-host-sdk-test / Apple Silicon 专用 UIKit 测试应用的 Debug/Release 构建、真实 Native/图形运行、冷进程验收与证据清理说明：plugin/ios-host-sdk-test/README.md
- openspec/specs/plugin-material3-ui / 原生 Material 3 插件组件、控制器、页面边界、图库、图标及唯一 API 1 的主规范：openspec/specs/plugin-material3-ui/spec.md

- openspec/specs/plugin-host-sdk-runtime / 可信宿主 SDK 注册表、三来源模块解析、按需闭包、跨平台同源与实例隔离主规范：openspec/specs/plugin-host-sdk-runtime/spec.md
- openspec/specs/plugin-runtime-module-contract / 签名模块需求、执行前 ABI 检查、当前开发基线与首次发布边界主规范：openspec/specs/plugin-runtime-module-contract/spec.md
- openspec/specs/plugin-sdk-package-boundary / SDK 外部化、构建需求、开发握手、同源导出与包体积边界主规范；包含从实际编译 SDK 注册表生成必填构建版本及一致性校验：openspec/specs/plugin-sdk-package-boundary/spec.md
- openspec/specs/plugin-developer-reference-catalog / 文档与测试参考目录归属、应用不编入完整目录、showcase 精简、生成基线与故障隔离主规范：openspec/specs/plugin-developer-reference-catalog/spec.md
- openspec/specs/manage-plugins / 插件管理、市场优先空状态与顶栏入口、更多菜单侧载安装与开发入口、详情分组排版与空间统计清理、权限和日志、当前授权状态、显著持久原因与恢复动作主规范：openspec/specs/manage-plugins/spec.md
- openspec/specs/plugin-file-actions / 定义插件在文件与目录菜单中贡献的动作：插件如何声明适用条件，系统如何在单项菜单和多选批量菜单中匹配这些条件，以及调用时传给插件的上下文。插件借此在文件管理的主流程中直接处理用户选中的条目。主规范；包含动作及来源名称本地化、标题变化保持匹配与稳定身份：openspec/specs/plugin-file-actions/spec.md
- openspec/specs/plugin-host-api / 定义可信宿主 SDK 模块通过私有 `folderspan` 桥接调用的底层宿主接口：键值存储、文件、网络、通知、闹钟、定时器与日志，以及它们的错误码和配额。插件作者通过 `@folderspan/sdk` 使用对应公开能力；所有平台上的底层接口形态与错误语义一致。主规范；包含同步语言与消息桥接、统一错误及后台语言事件；包含正式插件 KV 账号隔离、自动同步、仅本地大值及本地调用完成语义；包含 runtime 与 account 异步宿主命名空间及视频预览调用：openspec/specs/plugin-host-api/spec.md
- openspec/specs/plugin-storage-server-sync / 正式插件 KV 默认同账号双向同步、匿名及账号独立空间、云端使用资格、离线合并与删除传播、容量限制、会话隔离、调度及卸载恢复主规范：openspec/specs/plugin-storage-server-sync/spec.md
- openspec/specs/plugin-i18n / 插件包内语言字典与预算、应用完整语言来源、逐键回退、同步翻译与命名参数、宿主文案和稳定身份、运行时更新及实例隔离主规范：openspec/specs/plugin-i18n/spec.md
- openspec/specs/plugin-package / 插件清单和作者签名、平台受控分发、许可模式、侧载账号设备验证、密文材料与签名身份主规范；包含签名覆盖的必填实际 buildSdkVersion：openspec/specs/plugin-package/spec.md
- openspec/specs/plugin-permissions / 定义插件权限的声明方式、安装和升级时征得用户同意的流程、事后撤销，以及文件路径访问边界、敏感路径排除和网络域名白名单。插件只能使用用户明确同意过的能力。主规范；包含 account.read 三字段资料授权说明与单独撤权：openspec/specs/plugin-permissions/spec.md
- openspec/specs/plugin-quickjs-runtime / 跨平台JavaScript执行、隔离和按需回收、在线实例启动授权、退款断网五秒内停止与免费独立运行主规范：openspec/specs/plugin-quickjs-runtime/spec.md
- openspec/specs/plugin-toolbox-pages / 定义插件在工具箱中贡献页面的方式，以及声明式 UI 协议 v1：插件提交组件树，宿主按应用 Material 3 主题渲染，用户交互以事件形式回传给插件。整个过程不使用 WebView，也不执行插件提供的原生界面代码。主规范；包含工具箱独立插件扩展分区、搜索定位、独立容器打开与聚焦复用、本地化入口与页面标题、按展示名称排序及稳定容器身份：openspec/specs/plugin-toolbox-pages/spec.md

- openspec/specs/plugin-developer-tooling / 插件单一配置、签名许可、独立正式包与在线送审材料、开发构建、商城送审恢复及文档站外部 Agent 提词主规范：openspec/specs/plugin-developer-tooling/spec.md

- openspec/specs/plugin-development-mode / 开发页直接配对、显式授权与撤销、独立容器打开与网页多标签单连接协调、revision 更新、状态恢复与重启、失败回退、正式环境隔离和跨平台连接主规范：openspec/specs/plugin-development-mode/spec.md

- openspec/specs/plugin-widget-sdk / 唯一 TypeScript Widget 页面、内部导航与完整快照、生命周期、稳定组件身份、Material 3 布局、响应式上下文和输入连续性主规范；包含完整应用语言上下文、首次构建一致性与切换语言时的状态保持：openspec/specs/plugin-widget-sdk/spec.md

- plugin/sdk/src/images / 稳定图片创建、授权字节解码、同步像素读写、离屏原子绘制和独立快照、混合、有界编码租约及真实平台验收说明：plugin/sdk/src/images/README.md

- plugin/sdk/src/effects / 有界无环图片滤镜的参数、采样、扩张、顺序、峰值及同步完成和失败债务合同：plugin/sdk/src/effects/README.md
- plugin/sdk/src/canvas / 稳定Canvas有限DTO、opaque路径（Android有费闭边查询副本）/渐变/纹理/虚线、明确纹理采样品质、未预乘颜色矩阵及偏置单位与29混合、异常安全作用域/图层、可选图片模块及Android Canvas/Chart/离屏共享宿主头持续计费合同：plugin/sdk/src/canvas/README.md

- openspec/specs/plugin-canvas-sdk / 稳定插件 Canvas 的有限绘图合同、同步查询、样式、路径、文字、图片、滤镜、字体资产、按需模块与资源预算主规范：openspec/specs/plugin-canvas-sdk/spec.md
- openspec/specs/plugin-canvas-execution / Canvas Widget 的同步执行、连续输入、独立帧、动画、资源隔离、权限预算及导航与开发重载主规范：openspec/specs/plugin-canvas-execution/spec.md
- openspec/specs/plugin-charts / 十四种交互图表的数据和布局、标注、覆盖绘制、自定义系列和类型、主题无障碍、生命周期及输出主规范：openspec/specs/plugin-charts/spec.md

- docs/product / 插件商城（含 Paddle 支付与退款运营说明）作者公开插件入口与筛选返回、仅运行端登录设备可选及JS/Wasm保留、指定设备安装记录和同设备数据恢复，以及 AppBar 返回与页面标题（无登录/账号操作）、App Store 风格目录、BottomSheet 筛选、Material 3 详情分区与独立 Logo 与 Hero Carousel 主图聚焦、鼠标拖动与滚轮切换、位置展示及操作结果 Snackbar、整数价格、Paddle 网页结账、购买绑定、桌面 Preferences 键长修复、幂等重试及权益恢复、短期下载、签名安装、版本更新及中英文验收边界；发布 Logo 懒加载与失败回退、当前 Swagger 路径、pluginId 精确筛选、查询字段、统一 API 封装、公共缓存范围及空分类与空标签的目录和筛选解析修复；补充逐次人工审核、规则草案入口及下架与恶意版本停用边界：docs/product/plugin-marketplace.md



- openspec/specs/plugin-marketplace-acquisition / 商城购买和权益、平台受控下载安装、付款前显著披露联网条件及凭证免费重签主规范：openspec/specs/plugin-marketplace-acquisition/spec.md

- openspec/specs/plugin-marketplace-catalog / 公开发布快照、组合筛选、详情和评论反馈的商城主规范：openspec/specs/plugin-marketplace-catalog/spec.md

- openspec/specs/plugin-device-recovery / 同设备插件清单、加密业务备份及安全恢复主规范：openspec/specs/plugin-device-recovery/spec.md

- openspec/specs/plugin-device-task-execution / 逐插件安装意愿、运行端设备目标、离线待写与生命周期隔离主规范：openspec/specs/plugin-device-task-execution/spec.md

- openspec/specs/plugin-marketplace-author-catalog / 稳定作者身份、组合分页、详情返回和购买安装复用主规范：openspec/specs/plugin-marketplace-author-catalog/spec.md

- openspec/specs/plugin-devtools / 真实目标、六个面板、源码断点、有界引用及跨平台调试主规范：openspec/specs/plugin-devtools/spec.md

- openspec/specs/plugin-cloud-development / 可信云链接、设备证明、有界租约、中继、构建及平台能力主规范：openspec/specs/plugin-cloud-development/spec.md

- openspec/specs/sync-pro-configuration-settings / 设备、角色、网络、任务及本设备插件的配置快照、敏感凭据加密、同步模式与触发设置、本机基线和恢复数据，以及账号生命周期暂停、隔离和恢复：openspec/specs/sync-pro-configuration-settings/spec.md

- openspec/changes/archive/2026-10-21-add-account-deletion-client / 运行端账号注销客户端接入提案：四路本人接口、固定截止、显式撤回及默认关闭边界：openspec/changes/archive/2026-10-21-add-account-deletion-client/proposal.md
- openspec/changes/archive/2026-10-21-add-account-deletion-client / 账号状态与幂等恢复、共享 Compose、本人插件/收益/交易管理、云同步/连接限制、本地保护及语言和安全评估设计：openspec/changes/archive/2026-10-21-add-account-deletion-client/design.md
- openspec/changes/archive/2026-10-21-add-account-deletion-client / 接口/状态/UI、本人插件/收益/交易管理、同步与在线能力的实施测试任务及跨平台、跨仓交付门禁：openspec/changes/archive/2026-10-21-add-account-deletion-client/tasks.md
- openspec/changes/archive/2026-10-21-add-account-deletion-client / 本人条件、密码确认、申请/撤回、本人插件/收益/交易管理与双语可访问交互增量规范：openspec/changes/archive/2026-10-21-add-account-deletion-client/specs/account-deletion-client/spec.md
- openspec/changes/archive/2026-10-21-add-account-deletion-client / 账号云写入、身份代次、到期连接收敛和独立本地成果保护增量规范：openspec/changes/archive/2026-10-21-add-account-deletion-client/specs/account-lifecycle-client-access/spec.md
- openspec/changes/archive/2026-10-21-add-account-deletion-client / Pro 配置冷静期暂停、原账号保留与确认恢复后续传增量规范：openspec/changes/archive/2026-10-21-add-account-deletion-client/specs/sync-pro-configuration-settings/spec.md
- docs/product / 账号注销、固定截止与显式撤回、云端暂停、独立后台监控、按账号及登录代次清理插件凭证并保护本地成果：docs/product/account-deletion.md
- openspec/changes/archive/2026-10-21-add-account-deletion-client / 注销与本人管理契约、幂等恢复、阶段访问及本地清理范围、自动化证据与平台验收矩阵：openspec/changes/archive/2026-10-21-add-account-deletion-client/implementation.md
- docs/product / 发布与交易页面、插件下架确认、销售收益与人工结算记录、交易历史、分页/身份隔离及权威注销条件边界：docs/product/account-management.md
- openspec/specs/account-deletion-client / 本人注销条件、密码确认、固定截止、显式撤回、幂等恢复及本人插件/收益/交易管理主规范：openspec/specs/account-deletion-client/spec.md
- openspec/specs/account-lifecycle-client-access / 账号云能力截止、原身份隔离、在线插件退出切号与到期停止、凭证清理及本地成果保护主规范：openspec/specs/account-lifecycle-client-access/spec.md
- openspec/specs/cross-source-file-drop-copy / 全来源拖拽复制、临时本地落点、固定快照与目录回退、连接等待、多端外部导入和指针预览规范：openspec/specs/cross-source-file-drop-copy/spec.md
- openspec/changes/archive/2026-10-07-add-cross-source-drag-copy / 全来源拖拽复制、会话准备任务交接和移动预览追记提案：openspec/changes/archive/2026-10-07-add-cross-source-drag-copy/proposal.md
- openspec/changes/archive/2026-10-07-add-cross-source-drag-copy / 拖拽会话、目录解析、Task 交接、资源租约与跨端预览设计及验证风险：openspec/changes/archive/2026-10-07-add-cross-source-drag-copy/design.md
- openspec/changes/archive/2026-10-07-add-cross-source-drag-copy / 已实现任务、413项Shared与33项Core专项验证及Core超时和iOS人工验收限制：openspec/changes/archive/2026-10-07-add-cross-source-drag-copy/tasks.md
- openspec/changes/archive/2026-10-07-add-cross-source-drag-copy/specs/cross-source-file-drop-copy / 来源快照、临时本地落点、连接回退、多端外部导入与指针预览增量规范：openspec/changes/archive/2026-10-07-add-cross-source-drag-copy/specs/cross-source-file-drop-copy/spec.md
- openspec/changes/archive/2026-10-07-add-cross-source-drag-copy/specs/manage-file-operation-tasks / 准备连接会话 Task、独立复制 Task 交接删除及任务控制增量规范：openspec/changes/archive/2026-10-07-add-cross-source-drag-copy/specs/manage-file-operation-tasks/spec.md
- openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity / Headless 平台 HTTP 服务与浏览器业务归属变更提案：openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity/proposal.md
- openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity / 平台接口、会话句柄、HTTP 长轮询与目标隔离设计：openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity/design.md
- openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity / 平台 HTTP 服务实现、已完成验证及环境限制登记任务：openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity/tasks.md
- openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity/specs/headless-runtime / 平台能力 HTTP 边界及客户端共享业务增量规范：openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity/specs/headless-runtime/spec.md
- openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity/specs/headless-management-api / 平台能力 HTTP 边界、可信来源白名单、文件符号链接保护及客户端共享业务增量规范：openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity/specs/headless-management-api/spec.md
- openspec/specs/web-management-client / JS/Wasm 共用 WebSocket 管理与 HTTP 正文、客户端业务归属与资源生命周期主规范：openspec/specs/web-management-client/spec.md
- openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity/specs/web-management-client / 平台能力 HTTP 边界及客户端共享业务增量规范：openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity/specs/web-management-client/spec.md
- openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity/specs/headless-gui-feature-parity / 平台能力 HTTP 边界及客户端共享业务增量规范：openspec/changes/archive/2026-10-05-achieve-headless-gui-feature-parity/specs/headless-gui-feature-parity/spec.md
- docs/networking / 平台执行位置、宿主修改时间与同步任务身份、文件安全移动和清理、网络与充电监听、Web 宿主与运行时管理接口、设备直接流与 FSAR 转发、拖拽可写性及任务日志隔离：docs/networking/platform-capabilities.md
- docs/security / 敏感文件与目录清单、平台数据根、Flatpak 存储与自启动隔离、设置清理保留安装密钥及回归检查：docs/security/sensitive-files-and-directories.md
- docs/security / 第十五轮全仓安全审计（FS-49 八个文件变更入口的符号链接与 FS-50 来源/CORS 边界修复、源码核对修正、无旧兼容或迁移的交付约束、47 项回归及 JVM/JS/Wasm 编译证据，保留原有明文 HTTP 风险）：docs/security/2026-10-04-security-audit-round-15.md
- docs/security / 第十六轮全仓安全审计（原 16/17 文件来自同轮扫描，登记 FS-51 / FS-52，本地读入口及 JVM/Android SFTP/SMB 已修复，82 项专项通过，注明 iOS 尚未修复与 SMB 服务端透明解析边界）：docs/security/2026-10-04-security-audit-round-16.md
- openspec/changes/archive/2026-10-05-host-device-file-streams / 宿主直接执行设备文件与 FSAR 正文、浏览器保留任务和审批的变更提案：openspec/changes/archive/2026-10-05-host-device-file-streams/proposal.md
- openspec/changes/archive/2026-10-05-host-device-file-streams / 帧平台接口、流握手、宿主背压、归档逐条目审批及直接分享响应设计：openspec/changes/archive/2026-10-05-host-device-file-streams/design.md
- openspec/changes/archive/2026-10-05-host-device-file-streams / 宿主流实现、复制分享接入与 JVM/JS/Wasm 验证任务：openspec/changes/archive/2026-10-05-host-device-file-streams/tasks.md
- openspec/changes/archive/2026-10-05-host-device-file-streams/specs/host-device-file-streams / 设备正文绕过管理浏览器、任务控制和直接分享响应规范：openspec/changes/archive/2026-10-05-host-device-file-streams/specs/host-device-file-streams/spec.md
- openspec/changes/archive/2026-10-05-host-device-file-streams/specs/web-management-client / 浏览器业务与宿主设备传输职责增量规范：openspec/changes/archive/2026-10-05-host-device-file-streams/specs/web-management-client/spec.md
- openspec/changes/archive/2026-10-05-host-device-file-streams/specs/headless-management-api / 会话所属设备帧、宿主流和直接响应平台能力增量规范：openspec/changes/archive/2026-10-05-host-device-file-streams/specs/headless-management-api/spec.md
- openspec/changes/archive/2026-10-05-web-ui-websocket-transport / WebSocket 管理通信、Runtime 专属管理监听、原生文件行为及目录计数设计：openspec/changes/archive/2026-10-05-web-ui-websocket-transport/design.md
- openspec/changes/archive/2026-10-05-web-ui-websocket-transport / WebSocket 管理通信及 Runtime 专属管理端口变更提案：openspec/changes/archive/2026-10-05-web-ui-websocket-transport/proposal.md
- openspec/changes/archive/2026-10-05-web-ui-websocket-transport / WebSocket 管理、完整文件名与冲突原因、轻量递归目录统计增量规范：openspec/changes/archive/2026-10-05-web-ui-websocket-transport/specs/headless-management-api/spec.md
- openspec/changes/archive/2026-10-05-web-ui-websocket-transport / WebSocket 管理通信契约、设计与实施任务：openspec/changes/archive/2026-10-05-web-ui-websocket-transport/specs/web-management-client/spec.md
- openspec/changes/archive/2026-10-05-web-ui-websocket-transport / WebSocket 管理通信契约、设计与实施任务：openspec/changes/archive/2026-10-05-web-ui-websocket-transport/specs/web-ui-websocket-transport/spec.md
- openspec/changes/archive/2026-10-05-web-ui-websocket-transport / WebSocket 管理通信、原生文件行为及 Runtime 管理端口隔离回归任务：openspec/changes/archive/2026-10-05-web-ui-websocket-transport/tasks.md
- openspec/specs/web-ui-websocket-transport / WebSocket 平台管理连接、回调、取消与宿主进度规范：openspec/specs/web-ui-websocket-transport/spec.md
- openspec/specs/host-device-file-streams / 设备正文绕过管理浏览器、任务控制与直接分享响应主规范：openspec/specs/host-device-file-streams/spec.md
- openspec/specs/headless-gui-feature-parity / 宿主能力执行位置登记、业务单点实现与行为及失败验收主规范：openspec/specs/headless-gui-feature-parity/spec.md
- openspec/changes/archive/2026-10-05-web-ui-websocket-transport/specs/headless-runtime / Runtime 专属 12043 管理监听、Desktop 原有业务与端口隔离增量规范：openspec/changes/archive/2026-10-05-web-ui-websocket-transport/specs/headless-runtime/spec.md
- openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime / HTTP 平台服务、WebSocket 传输、认证、浏览器存储与独立运行时打包设计：openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/design.md
- openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime / Web UI 与无界面运行时分离、浏览器经宿主执行文件操作的变更提案：openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/proposal.md
- openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/access-network-drives / Web UI 与无界面运行时拆分归档：FTP、SFTP、SMB 原生与宿主运行时执行及 Web 平台能力规范：openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/access-network-drives/spec.md
- openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/headless-management-api / Web UI 与无界面运行时拆分归档：无界面运行时管理监听、认证与平台 API 规范：openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/headless-management-api/spec.md
- openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/headless-runtime / Web UI 与无界面运行时拆分归档：独立无界面运行时启动、生命周期与分发规范：openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/headless-runtime/spec.md
- openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/manage-file-operation-tasks / Web UI 与无界面运行时拆分归档：宿主文件操作任务执行、状态与控制规范：openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/manage-file-operation-tasks/spec.md
- openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/mcp-http-server / Web UI 与无界面运行时拆分归档：MCP HTTP 服务在宿主运行时的启停与访问规范：openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/mcp-http-server/spec.md
- openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/store-web-inmemory-files / Web UI 与无界面运行时拆分归档：浏览器文件拖入、上传暂存与宿主运行时文件管理规范：openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/store-web-inmemory-files/spec.md
- openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/web-management-client / Web UI 与无界面运行时拆分归档：浏览器管理客户端、运行时连接与认证规范：openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/specs/web-management-client/spec.md
- openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime / Web UI 与无界面运行时拆分的实现及验证任务：openspec/changes/archive/2026-09-15-split-web-ui-from-headless-runtime/tasks.md
- openspec/specs/access-network-drives / FTP、SFTP、SMB 原生与宿主运行时执行及 Web 平台能力规范：openspec/specs/access-network-drives/spec.md
- openspec/specs/store-web-inmemory-files / 浏览器文件拖入、上传暂存与宿主运行时文件管理规范：openspec/specs/store-web-inmemory-files/spec.md
- docs/product / 插件开发者发布规则0.1草案，身份、内容与版权、最小权限、数据披露、远程代码、固定私有源码、逐次人工审核、收费维护、处置申诉与规则版本；含发布流程图：docs/product/plugin-developer-policy.md
- docs/product / 插件用户使用规则0.1草案，合理使用、授权与隐私、真实反馈入口、风险停用卸载、购买救济及当前保护边界：docs/product/plugin-user-policy.md
- docs/security / 插件商城审核处置0.1草案，固定证据、人工清单、举报与独立复核、恶意包强制停用要求、13项能力缺口及14项规则验收场景：docs/security/plugin-marketplace-review-policy.md
- packaging / 免费渠道打包配方、安装升级与启动验证、候选下载和后续上架事项：packaging/README.md
- third-party / 普通版第三方声明维护、来源核验、运行时源码对应证据和离线生成说明：third-party/README.md
- third-party/maven/okhttp-publicsuffix-source / OkHttp 公共后缀数据与对应来源说明：third-party/maven/okhttp-publicsuffix-source/README.md
- third-party/native / iOS 原生依赖源码与重链接交付要求：third-party/native/IOS-RELINK-REQUIREMENTS.md
- third-party/native/licenses/skia-external/libjpeg-turbo / libjpeg-turbo 上游许可原文：third-party/native/licenses/skia-external/libjpeg-turbo/LICENSE.md
- third-party/native/licenses/webrtc-android / Android WebRTC 上游第三方许可原文：third-party/native/licenses/webrtc-android/WEBRTC.md
- third-party/native/licenses/webrtc-desktop-branch7977/third_party/libjpeg_turbo / 桌面 WebRTC 所用 libjpeg-turbo 上游许可原文：third-party/native/licenses/webrtc-desktop-branch7977/third_party/libjpeg_turbo/LICENSE.md
- openspec/changes/archive/2026-10-29-add-cli-deep-agent / 将 Studio 商业模型接入、任务连续性、验收证据、记忆、差异审查与源码交付契约同步到 CLI，同时保留终端、浏览器预览、真实宿主和移动设备边界的提案：openspec/changes/archive/2026-10-29-add-cli-deep-agent/proposal.md
- openspec/changes/archive/2026-10-29-add-cli-deep-agent / CLI 模型认证与流式校验、只读资料、图检查点、磁盘事务恢复、锁归属、隔离与验证边界设计：openspec/changes/archive/2026-10-29-add-cli-deep-agent/design.md
- openspec/changes/archive/2026-10-29-add-cli-deep-agent / CLI Agent 入口、知识与运行、恢复、交互、构建、文档和验收证据任务：openspec/changes/archive/2026-10-29-add-cli-deep-agent/tasks.md
- openspec/changes/archive/2026-10-29-add-cli-deep-agent/specs/plugin-cli-agent / 终端 Agent 模式、模型、SDK 资料、事务与恢复、历史归属及准确交付增量规范：openspec/changes/archive/2026-10-29-add-cli-deep-agent/specs/plugin-cli-agent/spec.md
- openspec/changes/archive/2026-12-02-add-cli-agent-tui / 终端插件开发 Agent 退役前的模型与 SDK 资料、受约束修改、恢复、审查和验收证据主规范快照：openspec/changes/archive/2026-12-02-add-cli-agent-tui/previous-spec.md
- openspec/changes/archive/2026-12-02-add-cli-agent-tui / 终端 Agent 退役记录及原 TUI 交互、完整正文与滚动、移除累计额度拦截的历史提案：openspec/changes/archive/2026-12-02-add-cli-agent-tui/proposal.md
- openspec/changes/archive/2026-12-02-add-cli-agent-tui / 终端交互、用量拦截删除、原请求身份、模型容量和未知结果保护的历史设计：openspec/changes/archive/2026-12-02-add-cli-agent-tui/design.md
- openspec/changes/archive/2026-12-02-add-cli-agent-tui / 原 CLI 与 TUI 的共用实现、交互、请求保护及双协议验证范围：openspec/changes/archive/2026-12-02-add-cli-agent-tui/implementation.md
- openspec/changes/archive/2026-12-02-add-cli-agent-tui / 原终端交互、用量删除、两协议执行、旧额度恢复与真实 PTY 的验收清单：openspec/changes/archive/2026-12-02-add-cli-agent-tui/tasks.md
- openspec/changes/archive/2026-12-02-add-cli-agent-tui/specs/plugin-cli-agent-tui / 终端交互、无用量额度阻断、旧会话继续及未知请求保护的历史增量规范：openspec/changes/archive/2026-12-02-add-cli-agent-tui/specs/plugin-cli-agent-tui/spec.md
- openspec/changes/archive/2026-12-02-add-cli-agent-tui/specs/plugin-cli-agent / CLI 与 TUI 共用的无累计额度执行、凭据、请求身份及未知结果保护历史增量规范：openspec/changes/archive/2026-12-02-add-cli-agent-tui/specs/plugin-cli-agent/spec.md

- .codex/skills/folderspan-page-design / FolderSpan 客户端页面设计技能，按浏览、编辑、工具与任务选择布局，统一选中反馈与交互：.codex/skills/folderspan-page-design/SKILL.md
- .codex/skills/folderspan-page-design/references / 客户端 Material 3 Expressive 主题、无侧边装饰竖线的选中样式、整行对齐、全宽自适应与页面验收规范：.codex/skills/folderspan-page-design/references/PAGE_DESIGN_GUIDELINES.md
- openspec/changes/archive/2026-08-08-simplify-account-device-lan-auto-connect / 同账号设备局域网自动连接设计及迁移后后端契约基线路径：openspec/changes/archive/2026-08-08-simplify-account-device-lan-auto-connect/design.md
- openspec/changes/archive/2026-08-08-simplify-account-device-lan-auto-connect / 同账号设备局域网自动连接提案及迁移后后端契约基线路径：openspec/changes/archive/2026-08-08-simplify-account-device-lan-auto-connect/proposal.md
- openspec/changes/archive/2026-08-11-add-feedback-ticket / 反馈工单提案与迁移后的后端 Swagger 契约位置：openspec/changes/archive/2026-08-11-add-feedback-ticket/proposal.md

- openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker / 插件运行环境、受限文件选择器与授权当前账号资料的跨项目协作提案：openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/proposal.md
- openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker / 环境快照类型、能力四态、账号白名单及授权选择器数据源和同源构建设计：openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/design.md
- openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker / SDK 清单、环境查询、账号授权、受限选择器及跨平台编译、Linux/Android 双账号本地和云端配对、iOS 原生模拟器实跑、未验证边界及归档桌面测试编译的实施记录：openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/tasks.md
- openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-runtime-info / 可信宿主环境、构建与运行版本、能力状态及自身权限快照增量规范：openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-runtime-info/spec.md
- openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-file-picker / 限定当前授权、文件目录筛选、多选与取消生命周期的选择器增量规范：openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-file-picker/spec.md
- openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-account-profile / account.read 授权下读取 UUID 昵称头像及会话隔离的增量规范：openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-account-profile/spec.md
- openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-host-api / runtime 与 account 可信命名空间及统一错误和取消的宿主接口增量规范：openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-host-api/spec.md
- openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-permissions / 账号资料读取权限声明、明确说明和撤权的增量规范：openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-permissions/spec.md
- openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-package / 必填构建 SDK 版本及原有签名包安全契约的增量规范：openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-package/spec.md
- openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-sdk-package-boundary / CLI 与 Studio 按实际 SDK 元数据生成构建版本的增量规范：openspec/changes/archive/2026-11-08-add-plugin-host-context-and-picker/specs/plugin-sdk-package-boundary/spec.md
- openspec/specs/plugin-runtime-info / 可信宿主环境、构建与宿主 SDK 版本、能力四态（含视频预览）及自身当前权限快照主规范：openspec/specs/plugin-runtime-info/spec.md
- openspec/specs/plugin-file-picker / 当前目录授权内的文件与目录选择、显示和选择筛选、确认校验、多窗口独立容器归属、取消及实例生命周期主规范：openspec/specs/plugin-file-picker/spec.md
- openspec/specs/plugin-account-profile / account.read 明确授权后的三字段当前用户快照、会话隔离、撤权和模拟环境边界主规范：openspec/specs/plugin-account-profile/spec.md
- tools/storage-test-services / NFS、HTTP、自托管云盘和无界面运行时的 Podman 验证服务、性能与请求计数、跨位置故障恢复复现说明：tools/storage-test-services/README.md
- openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities / 普通同步及多目标备份组四模式、删除保护、预览、触发条件与复制调速优化提案：openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/proposal.md
- openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities / 普通与多目标组可校验基线、选中根保护、回收恢复与组索引、更新模式有序冻结计划和回执、预览按需汇总、到期去重、设备反馈时间、共享预算、平台条件监听、无界面事件与探测去抖、私有中转归属核验、MCP模式与本机待处理响应和后台调度、Android16执行许可停止设计及发布依据、推荐目标本机固定与账户变更重确认、分类明细第五张表和失败优先分页：openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/design.md
- openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities / 同步能力优化的 63 项实施与验证清单，当前 63/63；全部任务完成，保留未覆盖平台环境说明：openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/tasks.md
- openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities / 同步模型、四模式、选中范围、恢复、明细分页、触发条件与调速的阶段证据；完整 JVM、JS/Wasm、iOS 编译、Android15/16 和真实 TLS/WebRTC，单独记录 Android 主机 check 失败与未验证范围，进度 63/63：openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/verification.md
- openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities / 最终平台验收、真实协议与性能样本、Android人工复现步骤和153个场景对应表、未具备的物理环境和 Android 主机检查失败：openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/acceptance.md
- openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/device-tls-session-transport / 设备会话可选实时传输反馈与信用流控增量规范：openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/device-tls-session-transport/spec.md
- openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/manage-file-operation-tasks / 普通复制与同步共用自适应调速、退避和会话预算增量规范：openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/manage-file-operation-tasks/spec.md
- openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/manage-sync-tasks / 同步模式编辑、运行预览、删除确认及实时状态增量规范：openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/manage-sync-tasks/spec.md
- openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/mcp-automation-tools / MCP 同步模式、待处理状态及运行前检查增量规范：openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/mcp-automation-tools/spec.md
- openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/sync-pro-configuration-settings / 同步任务新增定义、云盘当前对象引用及本机运行数据隔离增量规范：openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/sync-pro-configuration-settings/spec.md
- openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/sync-task-modes / 四模式、删除保护、选中根与跨任务内部路径保护及文件专用恢复路径规范、推荐目标本机固定与账户变更重确认：openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/sync-task-modes/spec.md
- openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/sync-task-triggers / 同步定时与事件到期合并、运行条件及后台执行规范：openspec/changes/archive/2026-11-06-enhance-sync-task-capabilities/specs/sync-task-triggers/spec.md
- openspec/changes/archive/2026-11-04-fix-sync-task-defects / 同步执行、任务归属、运行结果及快照合并缺陷修复提案：openspec/changes/archive/2026-11-04-fix-sync-task-defects/proposal.md
- openspec/changes/archive/2026-11-04-fix-sync-task-defects / 同步计划、并发重试、设备接管及快照保留设计：openspec/changes/archive/2026-11-04-fix-sync-task-defects/design.md
- openspec/changes/archive/2026-11-04-fix-sync-task-defects / 同步缺陷修复实施与跨平台验证任务清单：openspec/changes/archive/2026-11-04-fix-sync-task-defects/tasks.md
- openspec/changes/archive/2026-11-04-fix-sync-task-defects/specs/manage-sync-tasks / 同步任务执行、过滤、调度与设备归属增量规范：openspec/changes/archive/2026-11-04-fix-sync-task-defects/specs/manage-sync-tasks/spec.md
- openspec/changes/archive/2026-11-04-fix-sync-task-defects/specs/mcp-automation-tools / MCP 同步任务执行设备检查与排队状态增量规范：openspec/changes/archive/2026-11-04-fix-sync-task-defects/specs/mcp-automation-tools/spec.md
- openspec/changes/archive/2026-11-04-fix-sync-task-defects/specs/sync-pro-configuration-settings / 同步任务快照合并与本机运行记录保留增量规范：openspec/changes/archive/2026-11-04-fix-sync-task-defects/specs/sync-pro-configuration-settings/spec.md
- openspec/changes/archive/2026-11-04-fix-sync-task-defects / 同步缺陷修复的自动化、真实 SFTP 界面、平台编译及未验证范围：openspec/changes/archive/2026-11-04-fix-sync-task-defects/verification.md
- openspec/specs/device-tls-session-transport / 设备 TLS 会话、实时传输反馈与有界信用流控主规范：openspec/specs/device-tls-session-transport/spec.md
- openspec/specs/sync-task-modes / 更新、镜像、备份清理、双向与多目标备份组模式及删除保护主规范：openspec/specs/sync-task-modes/spec.md
- openspec/specs/sync-task-triggers / 同步定时、事件、运行条件、错过补跑与平台后台执行主规范：openspec/specs/sync-task-triggers/spec.md
- openspec/specs/manage-sync-tasks / 同步任务四模式、运行预览、删除确认、实际调速状态与任务归属主规范：openspec/specs/manage-sync-tasks/spec.md
- docs/product / 中国区付费转化评估、引导与购买准备度、公开竞品参照、候选定价、持续成本边界和实施验收方案：docs/product/2026-09-13-monetization-assessment.md
- extend-network-content-encryption 实施记录 / 通用密码位置、协议验收、小文件 DAV 批量优化、平台证据与 Google Drive／Dropbox 最终测试环境验收：openspec/changes/archive/2026-11-11-extend-network-content-encryption/implementation.md
- docs/networking / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/网页端与断点续传）、开发态密码位置、认证追加提交、目录元数据与对象完整验证边界、有界批量读取、逻辑文件/目录操作矩阵、普通文件混用、临时空间及原生能力限制：docs/networking/network-protocol-requirements.md
- docs/networking / 无界面运行时网页界面与桌面端原有服务隔离（FolderSpanHeadless 便携部署、旧 JVM 宿主切换、独立状态、无内置界面或 JS/Wasm 制品、终端部署与诊断、多密钥分步授权及重置、端口 12043、统一运行时登录、一次重载切换与旧会话失效、移除 standalone、显式会话令牌、默认跨域访问与可选来源白名单、明文 HTTP 风险、WebSocket 平台协议与 HTTP 正文、宿主设备/FSAR 正文直接传输与分享范围响应、原生目录数量与不可读回退同步、轻量递归统计、完整文件名与冲突原因、受限目录计数边界、符号链接拒绝、有界事件推送、浏览器目标隔离与资源回收、内容密码经受保护通道送当前 Runtime、公开位置引用与解锁上下文隔离、目标切换迟到失效及断线提交核对），含直连邀请和官方房间的访问与数据处理边界，附面向使用者的图文教程与网页练习入口：docs/networking/web-ui.md
- docs/networking / 唯一 FSAR2 小文件流格式、编解码器能力协商、会话/WebRTC/链接分享映射、设备分享会话边界与跨平台回滚说明：docs/networking/fsar-stream-transfer.md
- docs/product / 本地/设备/会话分享/网络/WebRTC 任务传输与状态提示文本说明（含目录创建路径、扫描速度/并发与传输剩余时间）；含异常残留路径与占用空间提示、取消自动清理、重启核对、终态删除及清理失败重试/直接删除文案，含同步实时速度、实际文件并发和设备/接收/退避等待：docs/product/transfer-task-status-texts.md
- docs/product / 设置与数据同步白名单（含远端覆盖、访问密钥、同步分类与凭据包装密钥、单项上传及失败补推、设备 ID 与动态名称边界，同步任务四模式、参与集合及当前对象引用、本机记录/基线/待确认/恢复/时区数据与临时产物归属隔离、版本限制，以及“自动连接我的设备”、公告已读水位线等本机排除项）、本机固定目标/源绑定与实际参与端排除、分类计数及分页回收/恢复明细均排除在快照外、内容加密单密码框及1024字符生成密码的独立草稿不持久化、离线待验证意图与本机密钥边界：docs/product/settings-sync-whitelist.md
- data/main / DiskMenuPermission：core/src/commonMain/kotlin/com/folderspan/data/main/DiskMenuPermission.md
- tools/storage-test-services / NFS、HTTP、自托管云盘和无界面运行时的 Podman 验证服务、性能与请求计数、跨位置故障恢复复现说明：tools/storage-test-services/README.md
- openspec/specs/unified-storage/recommendations / 移除推荐目标与默认上传目标界面、手动选择备份连接和目录、旧推荐任务执行及目标校验保留规范：openspec/specs/unified-storage/recommendations/spec.md
- docs/product / 同步任务四模式、普通及多目标参与范围、手动添加备份目录与移除推荐入口、旧推荐任务保留执行和编辑确认、模式编辑、更新模式可选冻结预览与通知、删除阈值、回收和中断恢复路径、定时与补跑、设备连接与网络去抖事件、条件等待与本次手动覆盖、最大文件并发、字节调速、共享会话预算和可取消等待，以及元数据比较与校验边界、旧推荐目标本机固定、账户变化重确认、历史实际参与端、分类结果分页和回收/恢复路径、Android唯一系统排程及停止重试、Android16系统执行许可与中断重试：docs/product/sync-tasks.md
- openspec/specs/headless-runtime / FolderSpanHeadless 原生启动、配套界面、桌面实例锁、会话资源回收：openspec/specs/headless-runtime/spec.md
- 内嵌音视频 Widget 提案：openspec/changes/archive/2026-12-09-add-plugin-media-widgets/proposal.md
- 内嵌媒体宿主会话、受控读取、离线副本及配套回退设计：openspec/changes/archive/2026-12-09-add-plugin-media-widgets/design.md
- 内嵌媒体授权、控制和七端验收规范：openspec/changes/archive/2026-12-09-add-plugin-media-widgets/specs/plugin-media-widgets/spec.md
- 内嵌媒体实现和验证任务：openspec/changes/archive/2026-12-09-add-plugin-media-widgets/tasks.md
- 迁移前内嵌媒体签名样例和平台实测回执，以及 SDK Showcase 的媒体夹具路径和摘要核对说明：openspec/changes/archive/2026-12-09-add-plugin-media-widgets/acceptance.md
- openspec/specs/plugin-media-widgets / 内嵌音视频 Widget、受控读取与离线副本、同一接口跨端验收主规范：openspec/specs/plugin-media-widgets/spec.md

- openspec/specs/mcp-application-management / 设置、服务、账号及维护控制主规范：openspec/specs/mcp-application-management/spec.md
- openspec/specs/mcp-delegated-access / 按令牌、设备、目录和动作委托及撤权主规范：openspec/specs/mcp-delegated-access/spec.md
- openspec/specs/mcp-download-control / 下载队列、断点恢复与交付核实主规范：openspec/specs/mcp-download-control/spec.md
- openspec/specs/mcp-file-access / 受限文件搜索、批量操作和归档主规范：openspec/specs/mcp-file-access/spec.md
- openspec/specs/mcp-operation-requests / 请求去重、审批接续、操作状态和审计主规范：openspec/specs/mcp-operation-requests/spec.md
- openspec/specs/mcp-plugin-control / 插件管理、权限同意和受限后台动作主规范：openspec/specs/mcp-plugin-control/spec.md
- openspec/changes/archive/2026-12-23-expand-mcp-full-application-control / MCP 后台控制与按资源预授权提案：openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/proposal.md
- openspec/changes/archive/2026-12-23-expand-mcp-full-application-control / MCP 身份传递、预授权、异步确认、任务恢复与迁移设计：openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/design.md
- openspec/changes/archive/2026-12-23-expand-mcp-full-application-control / MCP 分模块接入及跨平台验证任务：openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/tasks.md
- openspec/changes/archive/2026-12-23-expand-mcp-full-application-control / MCP 实测范围、复现命令、测试结果和验证边界：openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/verification.md
- openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-delegated-access / 按令牌、设备、目录和动作委托及撤权：openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-delegated-access/spec.md
- openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-operation-requests / 请求去重、审批接续、操作状态和审计：openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-operation-requests/spec.md
- openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-download-control / 下载队列、断点恢复与交付核实：openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-download-control/spec.md
- openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-plugin-control / 插件管理、权限同意和受限后台动作：openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-plugin-control/spec.md
- openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-application-management / 设置、服务、账号及维护控制：openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-application-management/spec.md
- openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-http-server / 认证范围、监听地址与各平台生命周期：openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-http-server/spec.md
- openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-automation-tools / 设备、网络、分享、文件任务与同步工具：openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-automation-tools/spec.md
- openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-file-access / 受限文件搜索、批量操作和归档：openspec/changes/archive/2026-12-23-expand-mcp-full-application-control/specs/mcp-file-access/spec.md
