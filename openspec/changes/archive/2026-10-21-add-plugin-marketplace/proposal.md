> 2026-10-14 管理职责调整：管理员审核、强制下架、评论审核、补核算、人工结算和更正统一归 [FileManagerAdmin 提案](/home/webb/PhpstormProjects/FileManagerAdmin/openspec/changes/add-plugin-marketplace-management/proposal.md)；用户服务对应管理实现已撤回，本提案仅保留作者/消费者能力和对后台结果的依赖。下方历史验收记录不代表当前仍提供管理入口。

## Why

FileManager 已有插件商城界面及基础查询，但获取按钮、付费购买与正式安装尚未形成可用闭环。首版需要同时支持免费和付费插件，让用户能够发现已审核插件、取得下载资格并在真实宿主中安装和更新。

## What Changes

- 在指定 FileManager 工作树内完善商城列表、搜索、分类与标签筛选、详情、版本信息、权限说明和评分；移除上线页面中的演示数据及空操作。
- 仅展示开发者平台已审核且已上架的资料和版本，统一按平台与宿主能力筛选可安装版本。
- 免费插件提供获取与安装；付费插件复用订单和支付服务，区分待支付、支付成功但权益处理中、已解锁及安装失败，支持恢复查询。
- 下载前由服务端重新校验发布状态与购买权益，签发短期下载凭证；客户端校验包摘要、包内身份、签名和权限后复用正式安装器。
- 展示已安装版本和可用新版本；同一插件身份与签名的更高版本按宿主规则更新，安装失败保留原可用版本。
- **BREAKING**：消费与包内 manifest.id 一致的插件标识及整数金额契约，直接替换尚未上线的旧接口，不保留 UUID 插件标识、旧下载地址或价格浮点字段的兼容逻辑。
- 复用现有中英文文案、统一鉴权和评论敏感检测；不把开发者描述或用户评论自动翻译。
- 本提案只负责用户侧商城。云端源码、开发 URL、发布审核操作和开发者收益由 [开发者平台提案](/home/webb/WebstormProjects/folderspan-plugin-studio/openspec/changes/add-plugin-developer-platform/proposal.md) 负责。

## Capabilities

### New Capabilities

- `plugin-marketplace-catalog`：已发布插件的发现、筛选、详情、版本与评分展示，以及用户侧状态和本地化。
- `plugin-marketplace-acquisition`：免费获取、付费下单与权益恢复、受控下载、真实安装和插件新版本更新。

### Modified Capabilities

无。复用现有 `multilingual-support`、`sensitive-content-checking`；支付渠道和跨服务履约沿用活跃变更 `add-wechat-alipay-payments`，不复制其规格。

## Impact

- 后端权威工作副本：`/home/ubuntu/file-manager`，分支 `plugin`；涉及 `services/plugin` 的读取、评分、下载授权，`services/order` 的插件下单及发布快照，已有 `services/payment` 的消费接入，以及 user-api AuthRules。
- 商城客户端：`/home/webb/IdeaProjects/FileManager/.claude/worktrees/add-quickjs-plugin-system`，涉及 `proMain` 商城、会话和网络层，`app/shared` 导航与正式安装接入；复用 `plugin` 模块安装和权限能力。
- 依赖：开发者平台提供唯一的插件身份、已审核发布快照和私有安装包；订单/支付提供权威付款状态；OSS 提供授权对象下载。
- 实施时同步 API/RPC、网关、`docs/swagger`、`http`、YAML/Nacos、相关测试及客户端文档索引。只有实际代码或配置差异才触发容器更新评估。
- 当前仅创建规划文档，不改业务代码、不部署。插件业务没有已上线数据，不安排兼容层、数据迁移或服务升级任务。
- 首版消费一次性购买权益，复用已有微信 Native 与支付宝当面付扫码能力；手机同机支付体验与退款运营政策在实施前确认，不暗中扩大为新的真实支付渠道或退款系统。用户于 2026-10-14 明确授权独立开发 mock 渠道，成功概率 2/3、失败概率 1/3；不替代真实支付与退款运营验收。

## 提案迁移与页面设计（2026-10-14）

- 商城提案、任务和设计保留在当前 FileManager 工作树；开发者平台提案及页面设计位于独立的 [Studio 项目](/home/webb/WebstormProjects/folderspan-plugin-studio/openspec/changes/add-plugin-developer-platform/proposal.md)。
- 商城使用 Compose Multiplatform Material 3，实现浏览、购买、权益恢复、下载、权限确认和正式安装。开发者工程、编辑器、发布管理与收益页面不放入商城。
- 两个产品可沿用 FolderSpan 品牌颜色与通用组件风格，导航、路由、页面状态和验收分别设计；跨产品入口如保留，应作为外部跳转，不作为商城内嵌工作台。
- 当前商城设计参考与页面范围见 [商城视觉记录](visual-directions.md)。上一轮跨产品的三选一不再作为视觉选择依据，尚未选定实现方案。
- 外部教程站源码同步已取消；真实微信/支付宝与退款运营暂缓，独立开发 mock 支付按成功 2/3、失败 1/3 联调。既有任务和验收状态保持不变。


## 2026-10-20 验收范围调整

用户本轮确认支付使用假数据模拟。任务 6.4 改为在既有开发 mock 渠道验证客户端和订单/权益流程，不再以真实商户配置作为本轮功能验收前提。模拟成功、失败、取消、过期及重复请求必须可复核；手机同机交互与退款运营说明仍需记录。模拟不扣款、不生成真实渠道付款凭证、不进入作者可结算收入，也不表示真实微信/支付宝或退款已经验收。正式付费开放条件保持原有产品边界。
