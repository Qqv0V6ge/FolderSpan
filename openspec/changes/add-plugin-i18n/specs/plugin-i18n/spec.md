## Purpose

定义插件包内独立语言资源、宿主元数据展示及插件运行时翻译的统一契约，使安装确认、管理界面、工具箱、文件菜单、插件页面和后台新消息跟随应用语言，并在翻译缺失时确定回退、在资源非法时明确拒绝。

## ADDED Requirements

### Requirement: 插件语言目录与字典

插件 SHALL 可在包根目录的 `i18n/<locale>.json` 中提供字典。语言文件 MUST 为直接子文件，仅接受语言及可选脚本、地区标签；不接受下划线、路径分隔符、空段和其他文件类型。标签 SHALL 按大小写无关方式比较，规范化重名文件 MUST 被拒绝。

字典 MUST 为合法 UTF-8 的扁平 JSON 对象。键 MUST 非空且不超过 256 个字符，值 MUST 为字符串；嵌套对象、数组、数字、布尔值与 null MUST 被拒绝。普通文案 SHALL 允许空字符串且不得视为缺失。单文件 MUST 不超过 256 KiB，语言原文总量 MUST 不超过 1 MiB，并计入既有包限制。

有语言文件或清单 `i18n` 时 SHALL 启用此契约；默认语言为 `i18n.defaultLocale`，缺省为 `en`，对应字典 MUST 存在。无配置和语言文件的插件 SHALL 在满足当前 API/runtimeModules 契约时有效，MUST 不绕过精确 ABI 检查。

#### Scenario: 两种语言随包分发
- **WHEN** 插件提供有效的 `i18n/en.json` 和 `i18n/zh-Hans.json`
- **THEN** 宿主接受两份字典，并允许缺少部分非默认语言键

#### Scenario: 默认语言目录缺失
- **WHEN** 插件只包含中文语言文件，未声明默认语言，也没有 `i18n/en.json`
- **THEN** 构建和包校验拒绝该插件并指出缺少默认语言文件

#### Scenario: 字典格式或预算非法
- **WHEN** 语言文件含嵌套值、非法 UTF-8、非法文件名、规范化重复语言或超出字节上限
- **THEN** 构建或宿主在执行作者代码前拒绝对应构建或包，并指出文件和原因

### Requirement: 应用语言来源

插件当前语言 SHALL 使用宿主已解析的应用语言完整标签，显式应用语言选择 SHALL 优先于操作系统或浏览器语言；本能力 SHALL 不扩展应用语言选择范围。当前语言 SHALL 在作者入口、Widget 构造或后台事件处理前可用，且无打开页面时仍然可用。默认字典语言 SHALL 不改变报告给插件的当前应用语言。

#### Scenario: 中文系统上选择英语
- **WHEN** 系统语言为中文，用户在 FolderSpan 中选择英语
- **THEN** 插件启动时的当前语言及页面上下文语言均为 `en`

#### Scenario: 后台冷启动
- **WHEN** 应用解析语言为 `zh-Hans`，一个没有打开页面的插件因闹钟启动
- **THEN** 作者入口和闹钟处理中的翻译使用 `zh-Hans`，无需等待页面上下文事件

### Requirement: 确定的逐键回退

消息查找 SHALL 对每个键独立按当前标签、去除地区后的标签和默认字典的顺序回退，并去重候选。回退 MUST 保留显式脚本：`zh-Hant-TW` 可匹配 `zh-Hant`，不得隐式匹配 `zh-Hans` 或未标脚本的 `zh`；没有显式脚本的 `en-US` 可匹配 `en`。显式配置的默认字典 SHALL 始终作为最后一个字典候选。资源损坏 MUST 被拒绝，不能伪装成语言或键缺失。

公开翻译接口在所有候选都缺少键时 SHALL 返回原键。宿主元数据查找在所有候选都缺少键时 SHALL 返回对应清单原文。

#### Scenario: 当前字典缺一个键
- **WHEN** 当前语言为 `zh-Hans`，中文字典缺少 `counter.increment`，默认 `en` 字典包含该键
- **THEN** 该键返回英文，中文字典中的其他键继续返回中文

#### Scenario: 脚本安全与地区回退
- **WHEN** 对语言 `zh-Hant-TW` 查找消息，仅有 `zh-Hant`、`zh-Hans` 和默认 `en` 字典
- **THEN** 依次查找 `zh-Hant-TW`、`zh-Hant` 和 `en`，不选择 `zh-Hans`

#### Scenario: 空值与最终缺失
- **WHEN** 一个普通键在当前字典中存在且值为空，另一个键在所有候选中均不存在
- **THEN** 前者返回空字符串，后者返回原键

### Requirement: 同步翻译与命名参数

`@folderspan/sdk` SHALL 导出 `i18n`，提供只读 `locale: string` 和同步 `t(key: string, params?: Readonly<Record<string, string | number>>): string`，以便直接在同步 Widget 构建和事件处理中使用。键 MUST 满足字典键限制；参数 MUST 为自身属性组成的普通字符串/有限数字字典，非法调用 SHALL 同步抛出带 `code: "invalid_argument"` 的错误。

接口 SHALL 对形如 `{name}` 的占位符进行一次文本替换，参数名由 ASCII 字母或下划线开头、后接字母数字或下划线组成；缺少参数时保留占位符，多余参数忽略，数字使用无地区格式的字符串表示。参数内容 MUST 不再次解释为模板、HTML 或可执行代码，原键兜底结果 MUST 原样返回。

#### Scenario: 带参数的页面文字
- **WHEN** 字典含 `"counter.value": "数量：{count}"`，插件调用 `i18n.t("counter.value", { count: 3 })`
- **THEN** 同步返回 `数量：3`，无需 Promise 或异步重建

#### Scenario: 参数不递归解释
- **WHEN** 模板为 `你好，{name}；{missing}`，参数 `name` 为 `{count}`，未提供 `missing`
- **THEN** 返回 `你好，{count}；{missing}`

#### Scenario: 非法参数
- **WHEN** 调用参数包含对象、NaN、Infinity 或访问器属性
- **THEN** 接口同步拒绝，不执行访问器或产生部分结果

### Requirement: 宿主展示文案与稳定身份

宿主 SHALL 使用以下保留键展示插件来源和贡献点：`plugin.name`、`plugin.description`、`pages.<id>.title`、`actions.<id>.title`。存在的名称及标题翻译 MUST 非空白，描述翻译 SHALL 允许空字符串。语言资源 SHALL 在执行作者代码前供安装确认使用，并用于管理/开发列表、工具箱、页面标题、文件菜单、插件来源授权界面及新通知的来源名称。

宿主 MUST 不把翻译写回清单、签名内容或注册身份；插件 id、页面/动作 id、路由、权限范围及持久化键 MUST 不随语言改变。

#### Scenario: 安装前本地化
- **WHEN** 用户以中文打开一个有效双语插件包的安装确认，插件尚未执行
- **THEN** 确认中的名称和说明使用中文翻译，权限仍来自原始清单

#### Scenario: 宿主文案缺失与空描述
- **WHEN** 所有候选缺少某页面标题键，当前字典的插件描述值为空
- **THEN** 页面显示清单标题，插件说明为空，不回退到其他语言的描述

#### Scenario: 身份不依赖译文
- **WHEN** 切换语言使插件名称和页面标题改变
- **THEN** 现有路由、文件动作、授权和存储记录继续使用相同 id 和键

### Requirement: 运行时语言更新

应用语言改变时，宿主 SHALL 更新所有运行中的正式及开发插件的当前语言，并在新语言对翻译读取生效后投递 `localeChanged` 事件。事件 MUST 包含 `type: "localeChanged"` 和 `language: string`；已打开的 SDK Widget 页面 SHALL 自动重建，保留有效组件状态、导航、控制器和宿主输入状态，不因切换语言停止或重启实例。

同一次同步构建或回调 SHALL 使用一致的语言快照；事件/后续构建 SHALL 观察更新后的语言。新启动实例 SHALL 直接取得最新语言；停用或未运行插件 SHALL 不因语言切换被唤醒。已经发出的通知正文和历史日志 SHALL 保留原文，新消息 SHALL 能使用当前翻译。

#### Scenario: 打开页面时切换语言
- **WHEN** 用户在有输入值和内部导航的插件页面中切换应用语言
- **THEN** 标题和页面文案更新，输入、组件状态、导航与插件实例保持有效

#### Scenario: 无页面的运行实例
- **WHEN** 一个后台运行中的插件收到语言变更
- **THEN** 事件处理读取的新语言与 `event.language` 一致，后续通知可使用该语言

#### Scenario: 切换不启动闲置插件
- **WHEN** 应用语言改变，而某插件已停用或没有运行实例
- **THEN** 宿主展示文案按当前语言更新，插件代码不被启动

### Requirement: 包及实例隔离

语言资源和查找 MUST 仅访问所属插件已验证的包快照，不需要文件、网络或存储权限，不得通过语言标签或消息键访问包外路径。插件之间、正式与开发环境之间的字典、缓存和事件 MUST 隔离。升级或成功开发 revision SHALL 切换到新字典；失败 revision SHALL 保留上一成功字典和页面；实例释放 SHALL 释放其语言资源引用。

#### Scenario: 同键不同插件
- **WHEN** 两个插件定义相同消息键和语言，但译文不同
- **THEN** 各自得到自身译文，不能读到另一插件或开发项目的字典

#### Scenario: 语言文件热重载
- **WHEN** 开发者只修改语言文件并保存，随后构建和宿主更新成功
- **THEN** 新 revision 展示新译文，并按既有状态恢复规则保留可恢复状态

#### Scenario: 失败更新
- **WHEN** 新 revision 的语言 JSON 非法
- **THEN** 更新被拒绝，上一成功 revision 的译文和页面继续可用
