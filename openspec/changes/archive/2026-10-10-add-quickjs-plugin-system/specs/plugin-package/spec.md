## Purpose

规定 FolderSpan 第三方插件包 `.fsplugin` 的格式、清单字段和解包时的安全限制，以及插件从侧载安装、升级、启停到卸载的生命周期。各平台行为一致。

## ADDED Requirements

### Requirement: 插件包格式与清单

正式插件包 SHALL 使用唯一 v1 格式，扩展名为 `.fsplugin`；`none` 为完整 ZIP，默认 `embedded-key` 和 `external-key` 为 `FSPKG001` AES-256-GCM 认证封套。清单 MUST 记录实际 `encryption.mode` 并与封套核对。加密模式 MUST 在整包认证完成后才解析 ZIP；外部密钥包 MUST 先选择 `.fsplugin-key` 文件。根目录 MUST 包含 `manifest.json` 和 `signature.json`，全部正式模式 MUST 验证 ECDSA P-256/SHA-256 发布者签名。同一包 SHALL 支持跨设备安装。自带密钥可被持包者提取，不提供针对持包者的代码保密。安装仍需确认来源与权限。

清单字段：
- 必填：`manifestVersion`（当前为 1）、`id`、`name`、`version`、`apiVersion`、`runtimeModules`、`main`、`encryption`。
- 可选：`description`、`icon`、`permissions`、`files`、`network`、`contributes`。

字段规则：
- `id` MUST 为小写反向域名格式，匹配 `^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_-]*)+$`，长度不超过 128。
- `version` MUST 为 semver 2.0。
- `main` MUST 指向包内的 `.js` 或 `.mjs` 模块。
- `runtimeModules` MUST 记录构建实际使用的宿主管理模块及精确 ABI；模块名和 ABI MUST 来自宿主有限集合，且该字段 MUST 被正式签名覆盖。
- `name` 与 `description` MUST 为字符串，不接受本地化对象；`name` MUST 非空白，`description` 可以省略或留空。
- `icon` MUST 是宿主内置图标集中的名称；名称未知时显示默认图标。

出现以下任一情况，系统 SHALL 拒绝该插件包并向用户显示具体原因：清单缺失、不是合法 JSON、缺少必填字段、字段格式非法、`apiVersion` 高于宿主支持的版本，或 `runtimeModules` 含未知模块、非法 ABI 或当前宿主缺失的精确 ABI。

#### Scenario: 合法插件包通过校验
- **WHEN** 用户选择一个模式核对和整包校验成功且包含合法 `manifest.json` 和入口模块的 `.fsplugin` 文件
- **THEN** 系统从已认证的内存内容解析出插件 id、名称、版本、权限与贡献点，并进入安装确认

#### Scenario: 未认证的正式包
- **WHEN** 用户选择错误密钥的包或认证失败的封套
- **THEN** 系统拒绝安装，不解析清单、不申请权限或执行其中的代码

#### Scenario: 缺少入口模块
- **WHEN** 清单 `main` 指向的文件在包内不存在
- **THEN** 系统拒绝安装，并提示入口文件缺失

#### Scenario: 名称或描述使用本地化对象
- **WHEN** 清单 `name` 或 `description` 使用以语言为键的对象
- **THEN** 系统拒绝安装，开发工具也拒绝构建该配置

#### Scenario: 不支持的 API 版本
- **WHEN** 清单 `apiVersion` 大于宿主支持的最高版本
- **THEN** 系统拒绝安装，并提示需要更新应用

#### Scenario: 不支持的运行时模块
- **WHEN** 清单要求当前宿主未提供的受管模块 ABI
- **THEN** 系统在权限确认和作者代码执行前拒绝安装，并提示升级应用或使用兼容 SDK 重建

### Requirement: 解包安全限制

系统 SHALL 在解包时强制执行以下限制。任何一项不满足，整个插件包都会被拒绝，且不留下部分写入的文件：
- 大小：正式密文封套总大小不超过 20 MiB，解压后总计不超过 32 MiB，条目不超过 512 个。
- 条目名：MUST 为相对路径，不得包含 `..` 段、反斜杠、盘符或 NUL，也不得重名（比较时不区分大小写）。
- 压缩方式：只支持 stored 与 deflate。加密条目和符号链接条目一律拒绝。
- 解压过程中，实际字节数一旦超过条目声明大小或总量上限，系统 SHALL 立即中止。

#### Scenario: 路径穿越条目
- **WHEN** 插件包中含名为 `../evil.js` 的条目
- **THEN** 系统拒绝安装，插件目录之外不会写入任何文件

#### Scenario: 压缩炸弹
- **WHEN** 某个条目的实际解压数据超过 32 MiB 总上限
- **THEN** 系统中止解压并拒绝安装

#### Scenario: 大小写重复条目
- **WHEN** 插件包同时包含 `Main.js` 与 `main.js`
- **THEN** 系统拒绝安装

### Requirement: 侧载安装

系统 SHALL 允许用户从本机文件安装插件包。Android、Desktop、iOS 使用应用内文件选择器，Web 使用浏览器文件选择。

安装流程 SHALL 依次为：
1. 读取模式；external-key 选择密钥文件；加密模式认证完整封套，随后校验 ZIP 安全性、真实文件集合签名、清单及实际模式一致，最后比较已安装签名者身份。
2. 展示插件名称、版本、说明和全部申请的权限。
3. 征得用户同意。
4. 原子写入插件存储。

用户拒绝或流程失败时，系统 SHALL 不留下任何安装痕迹。安装完成的插件默认启用。

#### Scenario: 用户同意安装
- **WHEN** 用户在安装确认中查看权限后点击确认
- **THEN** 插件被安装并启用，它贡献的工具箱页面与文件动作立即可见

#### Scenario: 用户取消安装
- **WHEN** 用户在安装确认中点击取消
- **THEN** 插件不被安装，插件存储中没有新增内容

### Requirement: 升级与降级保护

新插件包的 id 与已安装插件相同时，系统 SHALL 按升级处理：
- 签名者公钥 MUST 与已安装记录相同，否则在确认、停止实例或写入前拒绝；不提供强制覆盖。
- 新版本号 MUST 严格大于已安装版本，否则拒绝，并提示不允许降级或重复安装。
- 新版本声明了旧清单以外的权限或扩大访问范围时，SHALL 重新征得用户同意。权限只减少或不变时沿用现有授权及撤销状态，被移除的权限失效。
- 升级 SHALL 保留插件的键值存储与闹钟。
- 升级前正在运行的实例 SHALL 被停止，之后按新版本重新启动。

#### Scenario: 升级新增权限
- **WHEN** 已安装 1.0.0（仅有 `storage` 权限）的插件升级到申请了 `network` 的 1.1.0
- **THEN** 系统展示新增的 `network` 权限并请求同意；用户同意后完成升级，原有存储数据保留

#### Scenario: 拒绝降级
- **WHEN** 用户尝试用 1.0.0 的插件包覆盖已安装的 1.2.0
- **THEN** 系统拒绝，1.2.0 保持不变

### Requirement: 启用、停用与卸载

系统 SHALL 支持停用和重新启用插件。停用后，插件实例被终止，其工具箱页面、文件动作、闹钟与定时器都不再生效，但数据保留。

卸载 SHALL 删除插件包文件、键值存储、闹钟与授权记录。卸载不可撤销，执行前 MUST 经用户确认。

#### Scenario: 停用插件
- **WHEN** 用户在插件详情中停用某插件
- **THEN** 该插件的工具箱页面与文件菜单动作消失，它的闹钟不再触发

#### Scenario: 卸载插件
- **WHEN** 用户确认卸载某插件
- **THEN** 插件及其存储数据被删除，之后重新安装同一插件也不会恢复旧数据

### Requirement: 强制签名及持久身份绑定

正式签名 SHALL 遵循 `docs/product/plugin-signing.md` 的 v1 二进制协议：规范 SPKI DER、ECDSA-P256-SHA256、固定 64 字节 r || s、UTF-8 字节排序和大端整数。根目录 signature.json SHALL 不超过 4 KiB，只有 format、algorithm、publicKey、signature 四字段，二进制字段为规范 Base64。签名 SHALL 覆盖除其自身以外的全部实际文件，并计入已有数量/体积限制。未知格式、算法、无效公钥、缺少或错误签名 SHALL 拒绝正式安装和运行。

首次有效安装 SHALL 将签名者绑定到 id，规范公钥和算法纳入现有 HMAC 认证链。重启 SHALL 重新验证真实存储包的签名并与记录比较，缓存 SHALL 同时绑定摘要和签名者。内部包入口 SHALL 重新计算签名，不信任调用方标记。缺少签名信息的正式包/记录 SHALL 直接拒绝，不添加迁移或补绑。开发入口 SHALL 只接受已配对独立开发仓库的明文包，不修改正式签名者绑定。卸载 SHALL 删除绑定，重装重新确认；本版本 SHALL NOT 实现签名密钥轮换。

#### Scenario: 复制身份冒名升级
- **WHEN** B 复制 A 的 id、名称、图标和权限，提高版本号，并用 B 的密钥签名
- **THEN** 系统在确认和停止 A 前拒绝，显示签名者冲突及双方指纹，A 的版本、数据、权限、闹钟与启停状态保持不变

#### Scenario: 包文件篡改
- **WHEN** 正式包的清单、代码或资源被修改、删除，新增文件或删除 signature.json
- **THEN** 三种加密模式均在用户确认前拒绝，不留下安装写入

#### Scenario: 卸载后重新安装
- **WHEN** 用户卸载 A 后安装同 id、签名有效的 B
- **THEN** 作为新插件确认权限，不继承 A 的绑定、数据或授权
