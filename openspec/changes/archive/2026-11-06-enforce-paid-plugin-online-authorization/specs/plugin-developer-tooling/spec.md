## MODIFIED Requirements

### Requirement: 单一配置来源

插件 id、名称、正式版本、权限范围、页面 id/标题/入口和文件动作元数据、许可模式 `licensing.mode`、可选 `i18n.defaultLocale` SHALL 在项目配置中各声明一次。工具 SHALL 从该配置生成最终 `manifest.json`、页面和动作装配代码，开发者 SHALL 不需要同时维护清单贡献点和手写注册列表。构建 SHALL 校验重复 id、缺失入口、不支持的权限、非法资源路径和相互矛盾的元数据，并定位到配置或入口文件。页面 SHALL 使用默认导出的 SDK Widget 类，作者源码 SHALL 不直接导入底层 folderspan 桥接模块或提交 JSON 页面。

项目未选择在线许可时工具 SHALL 明确生成 standalone；选择 account-online 时 SHALL 将声明纳入作者签名，拒绝未知值或与送审用途冲突的配置。输出的正式清单 MUST 包含该字段。

#### Scenario: 新增页面
- **WHEN** 开发者添加默认导出的 Widget 文件并在项目配置中声明页面
- **THEN** 下一成功构建自动生成清单贡献点和页面装配，showInToolbox 为 true 或未填写时宿主出现新入口

#### Scenario: 配置入口不存在
- **WHEN** 页面配置引用不存在的源码文件
- **THEN** 构建失败并显示对应配置项，不发布不完整构建

#### Scenario: 默认语言配置生成清单
- **WHEN** 作者在项目配置中声明 `i18n.defaultLocale` 并提供对应字典
- **THEN** 构建将其写入清单，同时保留名称、描述和贡献点标题的兜底字符串

#### Scenario: 在线许可声明被修改
- **WHEN** 成功构建后修改生成清单的 licensing.mode
- **THEN** 正式验签失败，不能凭修改字段获得独立使用能力

### Requirement: 一条命令生成正式包

`npm run build` SHALL 使用相同项目配置及源码，按许可用途生成 `.fsplugin`；standalone 生成三种模式之一的独立正式包：明文 ZIP `none`、默认自带密钥 `embedded-key`、外部密钥 `external-key`。配置 SHALL 支持 `encryption: { mode, keyFile? }`，CLI `--encryption`、`--key` SHALL 覆盖配置；`keygen` SHALL 独占生成随机 32 字节密钥文件。两种加密模式 SHALL 完整 AES-256-GCM 加密并认证封套元数据，清单 SHALL 记录实际模式，密钥路径和外部密钥文件 SHALL NOT 入包。开发构建 SHALL 固定明文 ZIP 且不读取正式密钥。正式版本 SHALL 使用配置 SemVer，失败 SHALL 保留原输出。

account-online 本地构建 SHALL 生成私有送审材料，并在命令输出中显著标明不能直接作为买家正式包安装。其商城候选只允许 none/embedded-key；买家受控包由平台生成，CLI 不包含平台私钥，不发放或导出买家运行密钥。

#### Scenario: 正式打包后安装
- **WHEN** 一个成功开发过的 standalone 项目执行正式构建并从文件安装产物
- **THEN** 撤销该项目的开发配对后，Widget 页面仍通过正式安装独立运行，安装沿用原有同意和版本规则

#### Scenario: 构建失败保护产物
- **WHEN** 正式构建在编译或资源校验阶段失败
- **THEN** 命令返回失败，不将半成品标记为可安装的最新包

#### Scenario: 构建在线付费候选
- **WHEN** 项目以 account-online 构建成功
- **THEN** 输出明确标为送审材料，提示审核后从商城取得受控包，不宣称已经获得正式运行授权
