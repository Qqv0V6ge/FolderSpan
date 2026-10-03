## Context

按用户确认，插件 API 版本统一为 1，Widget SDK 是唯一插件页面开发方式；下列基础现状用于说明迁移起点，不另保留手写 JSON 开发模式。

动机见 [proposal.md](proposal.md)。本变更建立在活跃变更 `add-quickjs-plugin-system` 的已实现代码上：

- `plugin/sdk/folderspan.d.ts` 仅描述底层宿主 API 和 JSON 节点；已移除的早期 `hello-toolbox/main.js` 自行保存打开页面集合，并在事件中手工重新提交树。
- `PluginRepository.install()` 只接受严格增加的正式版本；`PluginRuntimeManager.stop()` 清除树并结束实例。现有“重新加载”只重启已安装包。
- 两个引擎都在启动时读取不可变源码包，当前 SPI 没有对象或模块热替换能力；Web 使用独立 Worker 内的 QuickJS。
- 最初的 JSON 校验器只接受令牌样式，key 在整棵传输树中唯一；渲染器强制添加根滚动布局，这不适合有限高度的 Expanded 布局。
- 宿主能力在每次调用时读取授权，KV、闹钟、通知和故障记录依赖插件身份。开发同 id 的项目必须同时隔离这些路径，不能只换源码。

主规范尚未包含插件基础能力，因此本变更的三份新增规范引用并扩展该基础契约，不伪造针对缺失主规范的 MODIFIED 段。基础变更剩余的验收独立保留。

## Goals / Non-Goals

**Goals:**

- 将复杂度集中到 SDK 和开发工具，插件作者只声明一次元数据，日常保存即可看到真实宿主效果。
- 保留现有沙箱与 Compose 渲染路径，SDK 的页面状态和传输树分层，不让业务依赖 JSON 消息或 Kotlin 类型。
- 给更新、快照、事件和错误明确的构建身份，防止乱序构建及旧回调影响新页面。

**Non-Goals:**

- 引入 Dart VM、Flutter 渲染器、DOM、WebView 或动态 Kotlin 插件。
- 实现任意 JS 对象/闭包/Promise 的热替换、无限长度列表、完整 Flutter 组件全集或任意 CSS。
- 承诺外部文件写入、网络请求和通知副作用可随源码回退而撤销。
- 本轮不增加断点调试器、IDE 插件、插件市场或云构建服务；源码诊断和持续日志覆盖当前开发反馈需求。

## Decisions

### 1. 独立 SDK 与开发 CLI，复用现有引擎

`plugin/sdk/` 提供 npm 包 `@folderspan/sdk`，运行时代码与类型声明一起发布；它的底层只导入已有 `folderspan` 虚拟模块。`plugin/tooling/` 提供 `@folderspan/plugin-tools` 和 `folderspan` 命令。第三方项目安装这些工具即可开发，无需克隆宿主仓库。

创建命令生成 `package.json`、`tsconfig.json`、`plugin.config.json`、`src/pages/main.ts`、可选的 `assets/` 和忽略规则。模板包含默认计数页面和脚本：

```text
folderspan create my-plugin
cd my-plugin
npm install
npm run dev        ← 首次选择宿主和配对，此后只保存文件
npm run build      ← 输出 dist/<id>-<version>.fsplugin
```

选择 JSON 配置作为唯一元数据来源：页面项同时包含 `id`、`title`、`entry`，文件动作项同时包含公开元数据和处理模块入口。工具据此生成 manifest 贡献点和模块装配，不在创建配置时执行用户页面代码。默认模板只有一个页面，不加入额外业务层或状态框架。

备选：只包装 `ui.render()` 为便捷函数。这不能解决生命周期、状态、配置重复和发布循环，因此不采用。SDK 自建渲染引擎也不采用，布局和绘制仍由现有 Compose 实现。

### 2. 单类状态组件与自动挂载

对外保持本次讨论确认的 API 形态；以下为设计样例，不是现有可执行 API：

```ts
import { StatefulWidget, Column, Text, Button } from '@folderspan/sdk';

export default class CounterPage
    extends StatefulWidget<{ count: number }> {
    state = { count: 0 };

    build() {
        return Column({
            children: [
                Text(`计数：${this.state.count}`),
                Button({
                    text: '加一',
                    onPressed: () => this.setState(() => {
                        this.state.count++;
                    }),
                }),
            ],
        });
    }
}
```

`Widget` 是页面描述，`StatelessWidget` 用于纯组合，`StatefulWidget<S>` 保存显式 `state`。`S` 限于 JSON 可表示的数据；修改通过同步 `setState()`，同一微任务批次只标记一次脏页面。SDK 管理 pageOpen/pageClose、实例挂载、函数回调和内部树提交。公开 API 只保留 ui.toast；页面通过工具生成的 Widget 注册代码挂载，构建拒绝作者直接导入底层 folderspan 桥接模块。宿主对声明页面但未注册 Widget 状态钩子的包拒绝执行页面。一个插件实例内仍可管理多个打开页面，各页面状态隔离。

初始化钩子 `initState(context)` 和释放钩子 `dispose(reason)` 只在挂载/释放时执行，普通 `build()` 不执行副作用。实例重建时先恢复 state，再以 `context.restored = true` 调用初始化，旧实例以 reload 原因释放；这便于重新接入定时器或订阅。文档明确初始化可能因实例重建再次执行，业务写入应放在用户动作中，不能宣称与 Flutter 热重载跳过初始化的语义相同。关闭后的状态更新被忽略并提供开发诊断，异步异常进入统一错误通道。

备选：照搬 Flutter 的 StatefulWidget/createState/State 两类样板。当前没有要求类型系统或绘制引擎完全等价，一个类即可实现已确认的写法，减少模板。

### 3. Widget 状态身份与传输节点身份分开

SDK 为组件保存稳定类型身份，开发编译使用源码相对路径与类/导出名生成身份；不使用源码内容哈希、源码行号或压缩后类名作为身份。页面入口由生成代码提供身份，自定义有状态组件由 TypeScript 编译步骤补充稳定类型标记，不要求作者逐一注册。

组件状态按 `(pageId, parentIdentity, widgetType, localKey 或 siblingIndex)` 匹配。公开 key 只要求同级唯一，SDK 将路径编码为整树唯一的 wire key，复用宿主树安全校验。无 key 的重排按位置匹配；需要状态跟随项目时使用 key，与通常的 Widget 习惯一致。

快照包含快照格式版本、页面/类型/局部身份、组件状态版本与 state；默认状态版本为 1，改变数据结构时作者显式增加 `stateVersion`。开发构建描述包含稳定类型及声明的状态版本，供宿主比较已存在类型的快照。快照总量上限 512 KiB，拒绝循环引用、非 JSON 对象、非有限数值和超限状态。同一类型的状态版本不兼容时提示重启，不静默丢弃状态；类型改变按新组件处理，被移除的组件状态正常释放。

不增加通用对象序列化器或自动字段迁移。业务持久化继续使用原有 KV，热重启只清空 UI 临时状态。

### 4. API v1 Widget 布局契约，继续使用 Compose

沿用现有 `apiVersion` 字段，将当前 Widget API 统一编号为 1，不另加布局版本配置。宿主清单解析仅接受 1，正式与开发构建均生成 1。页面统一使用 Widget 的允许属性集合与有界根布局，不保留手写 JSON 渲染分支。

基础范围如下：

| SDK 能力 | 宿主行为 |
|---|---|
| Column / Row / Expanded | 有限主轴约束与剩余空间 weight；校验直接父子关系和正整数 flex |
| Container / Padding / SizedBox | 明确逻辑 dp 尺寸、边距、最小/最大约束和对齐 |
| Stack | 叠放及对齐，不加入任意绘制回调 |
| ListView / GridView | Compose 懒列表/网格，稳定 wire key，受限完整数据树 |
| 现有文本、输入、按钮、图片等 | 沿用 Material 3 组件、主题角色和无障碍语义 |

数字布局值需为有限数，尺寸非负、最大不超过 16384dp，最小值不大于最大值；flex 为 1–100 的整数。宿主还需验证 Expanded 在真实有限主轴下使用，不把“数值合法”当作布局一定合法。根可用宽高由页面 scaffold 扣除后提供，滚动仅由页面显式声明。列表仍受 2000 节点、32 层、512 KiB 限额约束；懒渲染不等于无限数据协议。

`BuildContext` 提供页面可用宽高、主题模式、语言和 restored 标志。宿主仅在这些上下文实际变化时投递新上下文；SDK 合并重建，避免尺寸反馈循环。第一版提供页面级响应式上下文，不增加嵌套测量回调协议。

宿主为有身份的输入和滚动组件保存 view state，Widget 输入使用能保留选择范围的状态。交互携带构建 generation、wire key、事件名称和序号；旧回调编号不能直接解释为新实例函数。受控值显式改变时才覆盖本地输入；事件确认与渲染序号防止晚到结果覆盖更新输入。

### 5. 开发环境复用现有服务，但命名空间独立

为开发项目建立独立的环境装配，复用 `PluginRepository`、`PluginRuntimeManager`、`PluginHostApi` 与相同引擎，不复制一套文件/网络权限实现。持久化开发项目身份使用随机 projectId，与用户可编辑的插件 manifest id 分开。

一个 projectId 对应一个受限前缀存储 `development/<projectId>/`，在其下复用包、KV 和开发注册表布局。基础仓库的启动清理需识别并保留 development 前缀，由开发环境管理其内部清理。通知系统身份、点击路由、闹钟调度、日志和页面 routeKey 同时包含环境/projectId，不能只靠 manifest id。正式安装的存储布局和版本检查不变。

开发仓库具有专用的 revision 更新入口；只在已验证、已配对的开发环境使用，仍调用原有包读取、路径验证和权限同意。不能给正式 `install()` 增加任意调用者都可打开的“忽略版本”选项。授权在开发项目中保存；比较新增权限及范围，拒绝后保持旧构建，收窄时立即撤销对应能力。清除开发数据不触碰正式注册表。

开发实例沿用引擎限额和故障阈值；故障只暂停对应开发环境。新成功 revision 或主动重启可清除开发故障暂停，反复失败的相同 revision 不自动循环重试。

### 6. 一个开发服务，宿主主动连接

CLI 使用 Node 的 `http`/`https` 和文件监听，宿主使用已有 Ktor 客户端主动连接，不新增宿主监听端口。选择 HTTP 长轮询通知构建更新，避免在 Node 增加 WebSocket 服务依赖；新构建产生时立即结束长轮询，不按固定间隔刷新页面。

最小传输包含：

- 配对、项目身份验证和能力协商。
- `updates?after=<revision>` 长轮询，返回最新完整成功构建的描述和开发控制命令。
- 按 revision 下载不可变 `.fsplugin` 源码包，宿主验证字节大小与摘要后解包；普通保存时包生成和下载由工具执行，作者不接触文件安装流程。
- 有界批次上传日志、原始异常、应用结果与连接状态；开发服务返回源码映射后的诊断。

CLI 生成并保存 projectId 及配对材料，放在被 gitignore 的 `.folderspan/`，私密文件限制本机读取权限。首次用带过期一次性配对码的连接链接完成宿主审批；链接支持已注册的原生开发入口和 Web 开发入口，缺少自动打开能力时提供一次性的复制入口。审批后项目凭据持久化，重启 CLI 复用身份和端点配置，后续自动验证、连接和打开页面。终端不打印持久凭据，用户可从宿主撤销配对。

默认只监听 loopback。移动设备或远程宿主需要显式启用局域网端点，并使用受信任 HTTPS；Web 同时限制允许的 Origin，预检不授予执行权限。工具提供一次性端点/证书接入指引并保存配置；不承诺浏览器或 iOS 可访问任意明文局域网端点，不引导关闭平台保护。关闭开发模式后不继续发现或连接端点。

凭据验证先于包/日志处理，端点只提供本项目构建，不充当任意文件服务器；消息、请求体、排队和日志仍有边界。数据通道只传编译源码与开发控制，不开放 JS 调试器任意执行入口。

### 7. 同一构建管线负责类型检查、装配和发布

工具依赖 TypeScript、esbuild 和 fflate：TypeScript 做严格检查与稳定组件身份注入；esbuild 打包；fflate 写兼容现有 ZIP 解包器的 stored/deflate 包。Node 标准库没有 ZIP 写入 API，不为去掉这一依赖重新实现归档格式。应用不新增这三个运行依赖。

TypeScript 配置采用 strict、ES2023 lib、isolatedModules 和 ESM。SDK 类型不包含 DOM 或 Node；esbuild 使用 ESM 输出与 QuickJS 支持的语法目标，仅 `folderspan` 作为外部虚拟模块，SDK 和其余依赖进包。组件身份注入保留原始源码范围，TypeScript 输出映射与打包映射连续衔接，不能将插入标记后的行号误报为原始行号。检查产物 import、Node 内建模块及动态加载，不能将 Node 平台的 polyfill 自动带入插件。

文件监听忽略输出、node_modules 和 `.folderspan`，覆盖页面源码、配置、资源的新建/修改/删除及编辑器原子保存。监听不支持或事件丢失时对这些输入的有界扫描补偿，不监听整个硬盘。构建串行化且合并待处理保存，每次捕获一致输入；完成时若输入已改变，不发布过时结果。首次构建与保存触发构建走同一代码路径。

只有类型检查、打包、配置与资源检查全部通过才发布 revision。`build` 从同一内存产物原子写最终包，版本保留配置中的 SemVer；开发 revision 是传输身份，不写成正式版本。正式包移除开发凭据、绝对路径、快照及开发映射，不注入开发端点。

### 8. 状态恢复采用可回退的实例重建

```text
保存 → 检查/编译 → 最新成功 revision → 配对宿主
                                             │
                           校验包、权限及可恢复快照
                                             │
                          排空已接收交互，保存状态
                                             │
                         结束旧实例、启动新源码实例
                                             │
                          恢复 state / view state
                                             │
                           首个有效页面树接管显示
```

包、权限、快照检查失败时旧实例继续运行。切换期间保留旧树作为视觉占位，交互按稳定节点身份暂存；新版首树校验成功后接管，旧 generation 的 handlerId 作废。可映射到新树的暂存交互按顺序投递；被移除节点的交互不投递给其他节点。

宿主保留上一成功源码包及切换前的快照。启动、恢复或首树失败时，停止失败实例，以之前包和快照重建旧实例并恢复交互，显示更新错误。设置有限启动/首树期限，未产生有效首树的构建不能无限挂住开发会话。旧实例任意闭包和已完成外部 IO 不属于回退内容，文档和错误提示须说明边界。

新构建若移除当前页面，切换到仍存在的默认页面或开发项目入口，不残留幽灵 route。断线不卸载项目，指数退避重连，CLI 重新启动后 epoch 改变，先重建传输会话再取当前最新成功 revision；不把前一服务进程的 revision 数值直接用于跨 epoch 比较。

备选：JS 同实例模块热替换。当前引擎不提供稳定对象替换和模块缓存失效契约，且跨平台行为难一致。有限 JSON 快照与实例重建覆盖已确认验收，完整对象热替换保留为后续独立需求。

### 9. 开发诊断从源码映射和组件路径开始

开发包保留 JS 文件名及构建身份，源码映射保存在开发服务，终端使用 Node `SourceMap` 将原始 QuickJS 行列映射回相对 TypeScript 路径。宿主上传原始异常后接收相同诊断供页面展示；断线时至少展示原始错误和组件路径，连接恢复后补充能匹配的源码位置。

SDK 在 build 和事件边界附加 pageId、组件身份和阶段，prelude 传输结构化错误及 stack，不只序列化成 console 文本。仅解析两种实际引擎已验证的 stack 格式；无法映射的帧保留原始信息，不伪造位置。CLI 保存当前及上一成功构建的映射，有界保留诊断；不能把旧错误套用新映射。

宿主开发页显示连接/构建状态、源码错误、重新加载、热重启和开发数据重置；终端提供 `r` 重载、`R` 热重启和连接状态操作。普通更新成功后清除对应错误，不将开发诊断散落到普通用户页面。

### 10. 插件内部页面栈

SDK 为每个打开的工具箱入口维护独立栈；BuildContext 提供 pageId、arguments 和 navigator.push/pop/canPop。push 返回结果 Promise，pop 或宿主返回解出 JSON/null。目标必须是本插件已声明的 Widget 页面，栈最多 16 层，参数/结果分别最多 16 KiB。相同 pageId 的不同栈项使用独立递增 id；根项 id 为 0，保留原根页面组件身份路径，后续路径增加栈项 id。

沿用 render 消息，一次提交树、可见页面 id 和栈项 id 列表；宿主一起校验并发布，首次提交失败会回退。Compose 按栈项 id 保留 PluginViewState，全入口事件序号保持单调。现有 NavigationBackHandler 与顶栏返回先发送带 generation 和栈项 id 的 pageBack，重复/旧事件被忽略；根页返回由 AppNavigator 退出入口。被覆盖页面的实例继续保存，旧用户回调和 navigator 不作用于当前页面。

格式 1 状态快照增加可选 navigation 字段，包含栈项 id、pageId 与参数；pages 中保存各栈项组件记录。重载重建所有栈项，只提交最上层树；旧快照按单根页恢复，移除目标页面时在第一个失效项处截断。切换期间暂存的返回事件只在新树仍对应同一栈项时重放。热重启清空栈；关闭入口释放所有实例并取消等待（push 返回 null）。未完成 Promise 沿用现有不恢复边界。

采用内部栈，因为宿主顶层路由切换会释放原插件页面；无需新增依赖、宿主路由类型或宿主能力 RPC。

页面配置和 PluginPage 元数据增加 showInToolbox 布尔值，默认 true，兼容已有页面。所有页面仍通过现有 contributes.toolboxPages 声明、校验和注册；visibleToolboxPages 统一过滤正式/开发工具箱入口以及开发默认打开、手动打开和移除页面后的入口选择。隐藏页面仍可作为 navigator.push 目标，不作为自动默认入口。同一个插件 id 和包中包含全部页面。

## Risks / Trade-offs

- [实例重建会执行新模块初始化] → 默认模板把状态与副作用分开，提供 restored 标志，明确只保留声明状态；不承诺全局对象和外部 IO 回滚。
- [全量树在大页面上仍有传输成本] → 合并 setState 和上下文重建、懒渲染并保留既有节点/字节限制；本轮不加入另一套增量 diff 协议。
- [输入与更新同时发生可能丢失交互] → 切换前排空事件、采用 generation 与序号、暂存稳定节点事件并覆盖连续输入验收。
- [开发和正式环境遗漏一条身份路径] → 以同 id 共存测试覆盖包/KV/权限/闹钟/通知/路由/崩溃和清理，复用能力检查而非开发豁免。
- [浏览器或移动平台阻止本地端点] → 首次配对保存支持的 HTTPS/Origin 配置，单独验收原生与两种 Web 宿主；失败提供操作指引。
- [开发环境永久保存敏感状态] → 快照只用于当前会话恢复，不作为业务数据持久化；凭据和开发目录可从宿主撤销或清理，正式包排除开发材料。

## Migration Plan

1. 先完成 Widget 校验与渲染、Widget SDK 和 CLI 离线构建，使用真实 QuickJS 验证新模板正式包。
2. 接入独立开发环境、配对传输及自动打开页面，再增加状态恢复、日志和源码诊断。
3. sdk-showcase 作为唯一正式 TypeScript Widget 示例，正式包通过统一工具生成；基础计数页面放在 tooling/test/fixtures/widget-project，仅供自动化测试。旧示例源码和专属打包任务移除，不主动删除已安装插件或其数据。
4. 验证 Desktop、Android、iOS 和 JS/Wasm 开发连接与页面流程；支持列表以真实引擎及平台验收为准，不能以构建通过替代交互证据。
5. 更新开发指南和文档索引。发生开发通道回归时关闭开发模式即可停用该通道；正式插件也仅支持 Widget SDK。宿主与工具统一使用 API 版本 1，未知版本仍被拒绝。

技术依据：[Flutter 状态与热重载边界](https://docs.flutter.dev/tools/hot-reload)、[esbuild TypeScript 类型检查边界](https://esbuild.github.io/content-types/#typescript)、[Node SourceMap](https://nodejs.org/api/module.html#class-sourcemap)、[fflate ZIP](https://github.com/101arrowz/fflate)、[浏览器混合内容限制](https://developer.mozilla.org/en-US/docs/Web/Security/Defenses/Mixed_content)。
