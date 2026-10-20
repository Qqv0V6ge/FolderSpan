## Context

动机和范围见 [proposal.md](proposal.md)。当前接入点如下：

- `PluginManifest` 和 `PluginPage`/`PluginFileAction` 保存原始字符串，`PluginConsentRequest` 当前只携带清单等授权信息，安装确认没有语言资源。
- `PluginPackage.readZip` 先解包/验签，再解析清单；存储重开走 `decodePackage`。这些入口都需要相同语言有效性检查，不能只依赖构建工具。
- `PluginModule` 分别装配正式运行时和 `PluginDevelopmentManager`；应用已注册的 `SettingsState.resolvedAppLanguage` 转发内部 `AppLanguageController.resolvedLanguage`，当前标签为 `en` 或 `zh-Hans`。
- `PluginPageScreen` 目前使用 `Locale.current.language`，会丢失脚本且不是应用语言状态的可靠来源；SDK 已有 `WidgetPages.updateContext`、稳定组件身份和状态恢复。
- `buildProject` 仅收集显式 `assets`，但 `captureInputs` 已记录普通资源；创建器的默认页面仍含中英文硬编码。
- Native 和 Web 使用同一可信 SDK 源码，但 Web 的 QuickJS 位于 Worker。Worker 已有所属插件的包快照，同步翻译不能回调页面主线程。
- 另一个活跃变更 `add-plugin-storage-server-sync` 修改 storage；本变更只扩展语言命名空间和展示文案，不改变其存储语义。

## Goals / Non-Goals

**Goals:**

- 翻译在安装前、首次作者入口及无页面后台事件中均可用。
- 复用现有包认证、应用语言流、实例事件队列、Widget 重建和开发 revision 事务。
- Native、Worker、构建工具和宿主展示采用一致的语言规范化、字典校验与逐键回退向量。
- 使用静态语言资源和派生展示信息，避免修改原始清单、签名内容及持久化身份。

**Non-Goals:**

- 自动翻译、远程语言下载、插件独立语言设置、复数/ICU 语法、日期/金额格式化、RTL 布局扩展。
- 翻译文件名、用户输入、插件数据、已有通知正文或历史日志；作者在模块初始化时缓存的译文也不自动改写。
- 新数据库格式、服务器协议、历史 ABI 双轨执行或额外翻译依赖。

## Decisions

### 1. 固定目录与一个可选默认语言配置

项目和成品包均使用固定的 `i18n/`，不提供路径配置。项目配置和生成清单允许 `i18n: { defaultLocale?: string }`，缺省语言为 `en`。启用条件是存在语言文件或声明 i18n；启用后必须有默认字典。完全没有该配置及文件的插件保持原始字符串展示。

首版标签语法限定为语言（2–8 个 ASCII 字母）、可选脚本（4 个 ASCII 字母）、可选地区（2 个 ASCII 字母或 3 个数字）；语言小写、脚本首字母大写、地区字母大写。目录直接子文件使用 `<tag>.json`；输入可接受大小写差异，但同一规范化标签只能对应一个文件。扩展/私有子标签不在首版契约内。

例如：

```text
plugin.config.json
src/pages/main.ts
i18n/en.json
i18n/zh-Hans.json
```

```json
{
  "plugin.name": "Counter",
  "plugin.description": "A small counter",
  "pages.main.title": "Counter",
  "counter.value": "Count: {count}",
  "counter.increment": "Add one",
  "navigation.exit": "Exit plugin"
}
```

```json
{
  "plugin.name": "计数器",
  "plugin.description": "一个简单的计数器",
  "pages.main.title": "计数器",
  "counter.value": "数量：{count}",
  "counter.increment": "加一",
  "navigation.exit": "退出插件"
}
```

保留清单原文字段作为最终兜底，不引入 `%key%` 字符串标记或语言对象。固定元数据键使宿主无需执行作者代码，也避免给每个贡献点添加 titleKey 等配置。普通业务键仍由作者命名。

### 2. 一次校验、按包缓存字典、展示时解析语言

在 `plugin/commonMain` 内增加一个小的语言字典/查找实现，由包读取和宿主展示复用；尽量复用现有路径、JSON、UTF-8 与包预算校验。校验顶层扁平字符串对象、键长度、元数据名称/标题非空白以及默认字典存在。单文件 256 KiB、全部语言原文 1 MiB 的上限约束宿主和 Worker 的解析/保留开销，仍计入 32 MiB/512 条目的包上限。

正式路径必须在整包认证和文件验签之后、安装确认之前校验全部语言文件；开发 ZIP 和存储重开保持同等字典检查。格式错误属于包错误，只有缺少语言/消息键才回退。普通空字符串和空描述是有效翻译；必须按键存在性判断，不能使用真值或非空判断。

字典是由已认证包派生的只读对象，以插件包摘要/开发 revision 为边界保留，更新和卸载沿用现有原子替换与资源释放。不额外落盘翻译缓存，不把翻译值写进 manifest 或 registry。调用查找时选择语言，不因为切换语言重新解包整个插件。

修改安装同意载荷以携带已验证的展示字典或等价的只读展示数据，和原始权限清单分别传递。确认框也观察当前应用语言，使停留在确认期间的切换正常更新；不能为获取名称而先启动插件。

### 3. 唯一的逐键匹配契约

候选根据标签生成，逐键查找并去重：

| 当前语言 | 隐式候选 | 最后候选 |
| --- | --- | --- |
| en-US | en-US、en | defaultLocale |
| zh-Hans-CN | zh-Hans-CN、zh-Hans | defaultLocale |
| zh-Hant | zh-Hant | defaultLocale |
| en | en | defaultLocale |

显式脚本不能被丢弃，因此不会把繁体查找隐式匹配到 zh 或 zh-Hans；作者明确配置的默认字典仍可作为最终候选。当前 `zh-Hans` 应用若需要使用 `zh-CN` 文件，作者应使用约定的 `zh-Hans` 文件名；不维护另一个地区/脚本别名表。

同步公开 API 为 `i18n.locale` 和 `i18n.t(key, params?)`。缺少业务键返回原键；宿主元数据缺少键返回清单字段，不让保留键暴露给普通用户。没有字典的插件调用 t 也返回原键。

占位符只识别 `{name}` 形式，一次替换；缺参保留、多余参数忽略，有限数字用 String 表示。SDK 验证 params 为普通对象（含 null 原型对象）、只有自身数据属性，拒绝访问器、符号键和非字符串/有限数字值；查找对特殊键采用 Map 或自身属性检查，不能触发原型继承。SDK 不替换“未知键返回的原键”，也不重新扫描参数内容。宿主静态元数据不进行参数插值。

备选是引入现成 i18n 库或让每个作者读 assets 并选择语言；前者会增加功能/体积与 QuickJS 适配负担，后者无法统一安装前展示和语言状态。因此只实现当前需要的字典查找与文本参数。

### 4. 私有同步桥接，SDK 统一参数处理

在可信 `folderspan` 桥接中添加 `i18n.getLocale()` 和 `i18n.getMessage(key)`，前者返回运行实例的语言快照，后者返回经回退选中的字符串或 null。公开 SDK 封装只读 locale 与 t，作者仍只从 `@folderspan/sdk` 导入；不提供独立的公开子路径。

Native 引擎在 start 前接收语言快照，直接复用 commonMain 字典查找。Web 在启动请求中携带同一语言及默认字典配置，Worker 从现有已验证包快照解析字典并保持实例局部查找；不得对同步 t 发起主线程 RPC、网络读取或额外文件访问。Kotlin、Worker 和工具只在各自已有运行环境中实现必要检查，共用一组输入/输出回归向量防止漂移；参数替换始终在同一可信 SDK 源码中完成。

同步非法调用沿用带 code/message 的错误形态；更新 Native 的私有模块导出、Web host-sdk 的 bridge 字符串、启动/入站枚举、闭协议校验、类型声明与 SDK host-runtime 生成入口。按既有生成器重建注册表、受影响模块及依赖资源摘要，保留当前生成器的 ABI 标识策略，不手工指定 ABI，也不把受管 SDK 打进业务 main.js。

### 5. 应用流驱动，实例事件边界更新

```text
SettingsState.resolvedAppLanguage
        ├── 宿主展示查找 → 确认/列表/工具箱/标题/菜单/来源
        └── 正式运行时 + 各开发运行时
                ├── 启动前配置语言
                └── 现有实例队列
                        更新语言快照
                        投递 localeChanged
                        SDK 更新页面 context 并重建
```

在应用装配层向正式运行时和每个开发环境注入同一已解析语言状态，生命周期绑定到已有运行时作用域。当前实例把语言变化作为有序入站消息处理，先修改桥接的语言快照，再向 SDK/作者分发事件；不会在同一个同步回调或构建中途改语言。

Koin 和插件界面都从现有 `SettingsState` 获取语言流；`AppLanguageController` 由它内部管理，不单独注入或新建第二个控制器。

SDK 对 `localeChanged` 使用已有页面上下文更新路径，页面重新构建但不重新创建 WidgetPages、路由或 StatefulWidget，也不重复 initState/dispose。首次 pageOpen 默认上下文使用已初始化的 i18n.locale。宿主页面从应用语言流构造 pageContext；SDK 接收几何/主题更新时用当前桥接语言构造 context，避免排队的旧 pageContext 把语言切回旧值。

运行时通知仅面向已有实例，不用会触发启动的普通 send 路径唤醒闲置插件。新启动实例读取最新值；后台实例也收到事件。并发启动/停止和开发替换需要在既有实例互斥及队列内协调，不能给上一 revision 写入新 revision 的字典或事件。

作者应在 build 或消息生成时调用 t；长期缓存的译文应由作者在 localeChanged 中更新。新通知的插件来源名称走宿主展示查找，正文由作者通过 t 生成；已发出通知不批量改写。

### 6. 工具链与宿主调用点完整接通

工具在一次输入快照中收集固定 i18n 目录，与显式 assets 取并集去重，继续执行敏感文件排除、路径检查、签名和包上限。语言新增/修改/删除参与输入指纹；构建失败不覆盖正式输出或发布 revision。模板生成中英文资源，并将标题、计数、按钮和退出按钮的 contentDescription 改成键查找。

宿主统一使用包派生的展示查找，不分别实现字符串替换。调用点包括安装/升级同意、已安装和开发插件列表/详情、工具箱排序/入口、内部页面标题、文件动作标题与来源，以及目录授权和新通知的插件来源。稳定标识仍使用原 id，翻译变化不能改变路由、权限或存储键。

实施时按 `folderspan-plugin-docs-sync/config.json` 解析教程目录，更新 configuration、quick-start、host-api、widgets、development、packaging、troubleshooting 中受影响的章节及示例，不在当前提案阶段宣称接口已实现。

## Risks / Trade-offs

- [Native 与 Worker 字典行为漂移] → 两侧运行同一规范化、空值、缺键、脚本、特殊键及预算向量，增加真实引擎断言。
- [启动/上下文事件错序导致首帧英语或语言回退] → start 前初始化语言，事件在既有队列处理，context 从实例当前语言派生；测试首次构建、后台冷启动及连续切换。
- [语言变化把输入或导航重置] → 只复用现有重建路径；验证 StatefulWidget、控制器、宿主输入和内部路由不重建身份。
- [解析字典增加每插件常驻内存] → 字节预算、按包解析、实例/包替换释放；不复制完整语言文件进 Widget 快照。
- [作者缓存翻译或稀疏字典出现混合语言] → 文档说明调用时翻译、按键回退和事件用法；普通缺失键不导致插件崩溃。
- [当前开发 ABI 改变令未重建产物失效] → 同步构建 SDK、工具、宿主和示例，保留现有明确不兼容诊断，不加历史加载模式。

## Migration Plan

### 发布依据与版本结论

2026-10-12 的只读核对：主仓库及 plugin 子仓库均非浅克隆；主仓库本地只有 v1.0.0，origin 和 folderspan 的远端 tag 列表均为空；plugin 本地和 origin 的 tag 列表均为空。候选应用 tag v1.0.0（b8a624c65b）的 settings.gradle.kts 和 git tree 均不包含 plugin 模块、SDK、工具或插件装配。该应用 tag 不能作为插件契约已发布的证据。

| 对象 | 相关 tag/代码证据 | 兼容判断 | 数据迁移判断 | 版本判断 |
| --- | --- | --- | --- | --- |
| 插件 SDK/工具 | plugin 本地及 origin 无 tag；当前 package.json 均为 0.1.0 | 当前开发基线直接更新，不保留历史 ABI | 不适用 | 保持 0.1.0，按既有策略重建模块、注册表和资源摘要 |
| 插件包/语言契约 | 主仓库唯一候选 tag 不含 plugin，独立子仓库无发布 tag | 无 i18n 的当前格式仍有效；新增可选配置，不新增旧格式读取层 | 只从原包派生字典，无持久化转换 | 保持 manifestVersion 1、apiVersion 1、FSPKG001 |
| 宿主应用语言/装配 | 复用当前 resolvedLanguage；没有包含插件的相关发布基线 | 保持现有语言选择及本机设置语义 | 不改设置或插件私有数据格式 | 不在本变更自动修改应用发行版本，下次发布依既有流程确定 |

实施顺序：先落实字典与测试向量，再扩展 Native/Worker 同步桥接和语言事件，接入 SDK/宿主展示，最后修改工具模板、重建受管 SDK/示例并同步教程。i18n 没有独立持久化状态，原清单/授权/包数据继续由既有容器保存。

回滚以同一开发基线的宿主、SDK、工具和示例成套恢复。已经用新 SDK 构建的开发产物需按回滚基线重建；不静默改写签名包、不丢弃插件数据、不额外增加降级安装通道。

## 归档验收边界

该变更的 iOS 验证按用户要求未执行，不计为平台通过；JVM、Android、JS/Wasm 编译或运行结果不能代替 iOS 设备执行。
