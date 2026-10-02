# FolderSpan 插件开发

插件必须通过 `@folderspan/sdk` 的 TypeScript Widget 和 `@folderspan/plugin-tools` 开发、构建。运行时由 QuickJS 执行源码 ES 模块，共享界面由 Material 3 渲染，不需要 WebView。当前插件 API 版本为 1，正式包与开发包均由工具自动生成该版本。支持 ES2023、相对模块导入和顶层 `await`，不提供 `require`、`process`、`fetch`、DOM、QuickJS `std/os` 或 npm 解析。第三方依赖须预先打包成源码模块。

## Widget 项目与工具安装

运行工具需要 Node.js 22 或更新版本。SDK 是 `@folderspan/sdk`，CLI 是 `@folderspan/plugin-tools`；插件作者不需要 Kotlin 或宿主仓库。当前仓库提供本地 npm 包入口，尚未发布 npm registry。仓库维护者先生成分发包：

```bash
cd plugin/sdk
npm ci
npm pack --pack-destination /tmp
cd ../tooling
npm ci
npm pack --pack-destination /tmp
```

将两个 `.tgz` 交给插件作者，在任意工作目录执行：

```bash
npx --package /tmp/folderspan-plugin-tools-0.1.0.tgz folderspan create my-plugin
cd my-plugin
npm install /tmp/folderspan-sdk-0.1.0.tgz /tmp/folderspan-plugin-tools-0.1.0.tgz
npm run dev
```

发布到 registry 后可直接 `npx --package @folderspan/plugin-tools folderspan create my-plugin`，再 `npm install`。创建命令拒绝覆盖非空目录。默认模板包含计数页面、严格 TS 配置、dev/build 脚本和忽略 `node_modules/`、`dist/`、`.folderspan/` 的规则。

`plugin.config.json` 是唯一元数据入口，工具生成 `manifest.json` 与页面/文件动作注册代码。例如：

```json
{
  "id": "org.example.counter",
  "name": {"en": "Counter", "zh-Hans": "计数器"},
  "version": "1.0.0",
  "permissions": [],
  "pages": [{"id": "main", "title": "Counter", "entry": "src/pages/main.ts"}],
  "actions": [{"id": "summary", "title": "Summary", "entry": "src/actions/summary.ts", "when": {"targets": ["file"]}}],
  "assets": ["assets"]
}
```

页面默认导出 Widget 类；动作默认导出 `(event: Events['fileAction']) => void | Promise<void>`。可另设 description、icon、files.endpoints、network.hosts；不要同时维护 manifest 或手工注册页面。重复贡献点 id、缺失入口、非法资源路径、类型错误、Node 内建模块和动态模块加载都会使构建失败。依赖须能打包为 ES2023；正式包只包含生成的 manifest、main.js 和显式资源。

插件、页面、文件动作以及 Widget 的 `icon` 支持内置名称或包内图片路径，如 `"icon": "assets/icon.png"`。自定义图标需显式声明 `"assets": ["assets"]`，支持 PNG、JPEG 和静态 WebP，单张不超过 2 MiB、1024 × 1024；保留图片原色。缺失文件、越界路径、SVG/网络 URL、超限图片会在构建或安装时被拒绝；图片损坏或加载失败时显示默认扩展图标。开发重载按 revision 更新图片，同路径替换和正式升级均会重新加载。

## 自动状态与生命周期

```ts
import { StatefulWidget, Column, Text, Button } from '@folderspan/sdk';

export default class CounterPage extends StatefulWidget<{ count: number }> {
    state = { count: 0 };
    build() {
        return Column({ children: [
            Text(`Count: ${this.state.count}`),
            Button({ text: 'Add one', onPressed: () => this.setState(() => { this.state.count++; }) }),
        ] });
    }
}
```

SDK 自动挂载页面、绑定事件、合并同一微任务内的 setState 并提交树；异步事件拒绝和同步异常带页面、组件路径与 stack 进入诊断。`setState` 的修改函数必须同步；异步 IO 完成后再用同步 setState 更新。`build(context)` 应仅描述 UI。Widget 构造函数保持纯净；重建时可能创建被已有实例替代的临时描述对象。

`initState(context)` 在挂载时执行。重载先恢复 state，再以 `context.restored = true` 初始化；业务应重新绑定订阅/定时器，避免再次写入外部资源。`dispose(reason)` 的 reason 为 close、reload 或 removed；清理订阅和资源。实例重建会再次运行模块入口与初始化，模块全局变量、函数、未完成 Promise 和宿主 IO 不属于可恢复状态。

`state` 只允许有限、无循环的普通 JSON；拒绝 undefined、函数、访问器、symbol、特殊对象及非有限数值，整个快照最多 512 KiB、格式版本 1。用 1–2147483647 范围内的整数常量 `stateVersion = 2` 表示不兼容的状态结构改变；不声明时为 1。不兼容时保留旧页面并提示热重启。

工具按源码相对路径加类名生成稳定类型身份，不依赖打包变量名。嵌套组件 props 可以带 key；key 仅在父级范围内唯一，不同父级可重复，同级重复会报错。传输树的 wire key 自动包含页面和父级路径，整树唯一。稳定 key 列表重排保留状态，移除组件释放状态；无 key 时按位置匹配。重命名类、移动文件或改变父级身份会创建新状态。

## 页面跳转与返回

一个插件可以声明多个内部页面。`plugin.config.json` 的每个 pages 项用 `showInToolbox` 控制是否显示为工具箱入口，未填写时为 true；设置 false 的页面仍可跳转和恢复状态。例如只显示主页面：

```json
"pages": [
  {"id": "main", "title": "计数器", "entry": "src/pages/main.ts", "showInToolbox": true},
  {"id": "details", "title": "详情", "entry": "src/pages/details.ts", "showInToolbox": false}
]
```

以上页面都属于同一个插件 id 和安装包。开发配对、手动打开和页面移除后的默认入口选择第一个可见页面；所有页面都隐藏时不会自动打开内部页面。在主页面的用户事件中跳转：

```ts
Button({ text: '查看详情', onPressed: async () => {
    const result = await context.navigator.push<number>('details', { count: this.state.count });
    if (result !== null) this.setState(() => { this.state.count = result; });
} })
```

详情页的 `initState(context)` 或 `build(context)` 通过 `context.arguments` 读取 JSON 参数，`context.pageId` 是当前页面 id。`context.navigator.pop(2)` 返回结果，`pop()` 和宿主返回按钮/系统返回的结果为 null。`canPop` 表示能否返回内部上一页；根页的 pop 返回 false，宿主返回会退出插件页面。

每个工具箱入口有独立的内部页面栈，相同页面 id 可以重复入栈且状态隔离。被覆盖的页面保留 Widget 实例、输入、光标和滚动位置；退栈释放详情页，关闭入口释放整个栈，尚在等待的 push 返回 null。只有当前页面的 navigator 可以发起操作，已隐藏页面的旧事件不会影响当前页。宿主校验目标页面与导航信息，新页面构建或首次树提交失败时退回原页面。

页面栈最多 16 层，参数和返回值分别最多 16 KiB，遵循 state 相同的有限、无循环普通 JSON 规则。开发保存重载会恢复页面栈、参数及所有栈内组件 state，合计仍受 512 KiB 快照限制；被移除的页面及其后续栈项被丢弃。热重启回到根页。未完成的 push Promise 和它的异步回调不跨重载恢复；需要跨重载的业务数据应放在 state 或 storage 中。

## Widget 布局与上下文

组件包括 Column、Row、Stack、ListView、GridView、ScrollView、Container、Padding、SizedBox、Expanded、Card 及 Text/Button/TextField/Switch/Checkbox 等基础控件。`Text('标题', {key: 'title'})`；TextField 用 onChange，Button 用 onPressed。组合组件 children 为 Widget[]，单子组件 child 为 Widget。

Widget 根布局有限，可使用 `Column({children: [Text('标题'), Expanded({child: ListView({children: rows})})]})`。ListView/GridView 使用懒布局并保留滚动位置。Expanded 必须是 Row/Column 的直接子项且主轴有界；不要放在无限滚动主轴中。GridView 的 columns 和 Expanded 的 flex 为 1–100 整数。width/height/minWidth/maxWidth/minHeight/maxHeight、数值 padding/gap 为 0–16384 dp；令牌样式仍可用。大小约束须自洽；新增 sx 支持 CSS 风格样式对象，详见[企业组件与样式](plugin-enterprise-widgets.md)。

`BuildContext` 包含实际页面可用 width/height（dp，扣除宿主顶栏）、dark、language 与 restored。宿主窗口、主题或语言变化会合并重建，保持组件状态。交互用 generation、稳定节点事件及序号隔离旧回调；输入本地即时更新、保留光标，晚到渲染不能覆盖更近输入。热重启和数据重置会重置这些临时视图状态。

## 首次连接与保存刷新

进入工具箱 → 插件 → 插件开发，显式开启默认关闭的开发模式。`npm run dev` 默认监听 `127.0.0.1:39871`，首次成功构建后打印五分钟内有效的一次性 folderspan 链接。原生平台可打开链接，或粘贴到开发页；审批会显示项目 UUID、来源、插件元数据和权限。配对后自动打开默认页面，之后只保存源码、配置或资源。

Desktop 可把链接作为启动参数或粘贴到开发页。Android 已注册 `folderspan://plugin-development`，iOS 已接入 Scene URL；Web 可粘贴，或使用 `https://你的宿主/?pluginDevelopment=<经 URL 编码的 folderspan 链接>`。链接只打开配对页，不自动启用模式或授予权限。

`.folderspan/project.json` 保存项目身份与凭据摘要；宿主私有开发注册表保存该设备的连接凭据。不要提交 `.folderspan/`，不要删除 project.json 后期待沿用原配对。endpoint.json 保存端口、Origin、证书路径，后续 `npm run dev` 可复用。每个项目同时只允许一个开发服务，异常退出留下的锁在旧进程不存在后自动清理；活跃服务不能被新服务覆盖。

服务启动使用新 epoch，成功构建 revision 递增，下载按 epoch/revision 不可变且验证 SHA-256、包和大小限制。源码/资源/配置监听处理编辑器原子保存、增加和删除，合并连续保存；输入变化期间不发布混合构建。类型错误保留现有实例，旧页面仍可操作。启动、恢复或首树失败时重建上一成功代码及快照；切换期间旧树占位并暂存交互，首次有效新树原子接管。完成的文件写入、网络请求和通知不会随代码恢复而撤销。

终端 `r` 重载最新编译成功包并尝试恢复状态，`R` 热重启并清空临时状态，`s` 显示连接状态，Ctrl+C 停止服务与构建子进程。开发页提供相同操作；「重置开发数据」另行确认，清理此项目的 KV、闹钟和临时状态，保留配对/授权。新增权限或扩大范围会再次审批，拒绝后保留原构建；收窄权限立即生效。

开发包、KV、授权、日志、通知、闹钟、崩溃记录和路由均在 `development/<projectId>/` 环境，与同 id 正式安装共存。断线保留旧页面并自动重连；关闭模式或撤销配对停止连接与实例、隐藏贡献点。撤销配对在端点离线时也立即禁止本机执行；再次使用须新配对。故障达到原有限额后暂停，修复后的新 revision 或主动重启可恢复。

终端持续显示有界日志与原始 TS 行列，开发页接收同一映射诊断。映射保留当前及上一构建；较老构建/旧 epoch 无映射时保留原始 stack，不能套用新源码。日志不会输出连接凭据。运行 `npm run build` 原子生成 `dist/<id>-<version>.fsplugin`，不包含配对凭据、快照、源码映射和本机路径。退出开发模式后，正式包仍能通过普通文件安装；正式安装仍拒绝相同或较低 SemVer。

## 传输设置与常见错误

同设备可用 loopback HTTP。手机和局域网须提供与公开地址匹配、由宿主信任的 HTTPS 证书，例如：

```bash
npm run dev -- --host 0.0.0.0 --port 39871 --endpoint https://dev.example.test:39871 --cert /path/cert.pem --key /path/key.pem --origin https://web.example.test
```

不要用 0.0.0.0 作为手机连接地址。使用局域网 DNS/IP 的证书须包含相应 SAN 并安装信任链；保留系统校验。Desktop 使用 JVM 信任库；Android debug 构建允许用户 CA，release 只信任系统 CA；iOS 须在系统设置中完全信任该 CA 并允许本地网络访问。HTTPS 不能重定向到不安全端点。Web 须配置准确的 Origin（含协议、主机和端口），预检不会授予执行权限；安全页面不能连接不安全 LAN HTTP。

配对码过期/已用：重新运行 dev 获取新链接。Identity mismatch：检查是否切换了项目目录或端点，撤销旧配对再接入。CORS/证书/连接失败：检查端点监听地址、可信证书、防火墙和 --origin，开发页保留具体错误及接入指引。状态不可序列化/超限/版本改变：修复 state 或主动热重启。新增权限拒绝：批准所需能力或移除申请。插件运行环境不可用：见平台限制，开发连接不会绕过引擎或文件/网络权限边界。

新的 `plugin/examples/hello-toolbox-widget/` 示例包括计数、连续输入、有限高度列表、详情跳转/传参/结果返回、主题/窗口上下文与源码诊断按钮；hello-toolbox 和 performance-lab 也使用同一 Widget 模式。验证记录见 开发模式验收。

## 从示例开始

完整教学插件见 [插件开发示例](../../plugin/examples/sdk-showcase/README.md)：单一工具箱目录、15 个可搜索分类，涵盖公开组件、完整图标目录、生命周期、页面导航、宿主 API 与开发发布流程。每页提供实际演示和与运行代码同版本的只读源码；执行 `./gradlew --no-daemon :plugin:packageShowcasePlugin` 后安装 `plugin/build/examples/sdk-showcase.fsplugin`。

示例位于 `plugin/examples/hello-toolbox/`，展示页面、输入、计数器、私有 KV、文件菜单动作、系统通知和闹钟。运行：

```bash
./gradlew --no-daemon :plugin:packageHelloPlugin
```

在工具箱 → 插件 → 从文件安装中选择 `plugin/build/examples/hello-toolbox.fsplugin`，阅读并确认权限。安装不会主动执行插件；打开页面、执行文件动作、点击通知或闹钟到点时才启动。

TypeScript 编辑器通过安装 `@folderspan/sdk` 获取类型提示；作者源码直接导入底层 `folderspan` 桥接模块会构建失败。编译配置使用 `lib: ["ES2023"]`，不加入 DOM；编译结果使用 ES module 格式。插件包仅包含源码和资源，不允许 QuickJS 字节码。

## 性能测试插件

`plugin/examples/performance-lab/` 提供性能实验室，只申请私有 KV 权限。打包：

```bash
./gradlew --no-daemon :plugin:packagePerformancePlugin
```

安装 `plugin/build/examples/performance-lab.fsplugin`，打开「插件性能实验室」。默认中档、30 秒，手动选择 UI 刷新、计算与序列化、KV 并发读写或混合压力；支持停止，关闭页面也会停止。轻/中/重档分别使用 60/180/360 张复合卡片、500/250/100 ms 刷新间隔、8/32/128 KiB 载荷和 1/4/8 路 KV。重档约 1850 个节点，接近 2000 节点上限。可切换懒列表和全部展开渲染，测试期间可输入文字、选择卡片并滚动，观察界面响应。

计算测试分片执行整数运算，并做排序、JSON、Base64 往返校验；KV 测试每轮并发写入和读取并校验内容。工作轮不会叠加排队，赶不上的刷新时刻记为跳过。页面显示实际轮数/秒、宿主调用/秒、均值、P95、最大耗时和 100 ms 定时器调度延迟，保留最近 512 个样本；最近报告存入 KV，可通过按钮输出 `PERFORMANCE_REPORT` 到插件日志。停止后只删除 `bench.*` 临时键，保留报告。

时间由毫秒级 `Date.now()` 测量；Widget 建树耗时不包含宿主树提交或实际绘制，不能当作 FPS；KV 宿主调用返回时不保证快照已落盘，不能当作磁盘吞吐。高负载下可能触发运行时保护，可在插件详情查看日志并重载。测试不自动运行、不读写用户文件，也不访问网络。

## 插件包与清单

`.fsplugin` 或 `.zip` 是普通 ZIP，根目录包含由工具生成的 `manifest.json`，作者只维护 plugin.config.json。以下用于说明包格式：

```json
{
  "manifestVersion": 1,
  "id": "org.example.counter",
  "name": {"en": "Counter", "zh-Hans": "计数器"},
  "description": "A persistent counter",
  "version": "1.0.0",
  "apiVersion": 1,
  "main": "main.js",
  "icon": "code",
  "permissions": ["storage", "files.read"],
  "files": {"endpoints": ["local"]},
  "contributes": {
    "toolboxPages": [{"id": "main", "title": "Counter", "icon": "code"}],
    "fileActions": [{"id": "summary", "title": "Summary", "when": {"targets": ["file"], "multiple": true, "extensions": ["md"], "endpoints": ["local"]}}]
  }
}
```

`id` 是最长 128 字符的小写反向域名；首段以字母开头，可含数字、下划线，后续段还可含连字符。`version` 使用 SemVer 2.0；相同 id 仅接受更高版本。`name`、`description` 和贡献点标题可为字符串或仅含 `en`、`zh-Hans` 的本地化对象。`main` 指向包内 `.js` 或 `.mjs`；入口可以相对导入其他源码模块，不能访问包外模块或 URL。

ZIP 只支持 stored/deflate：压缩包最大 20 MiB、解压最大 32 MiB、最多 512 条目。拒绝 ZIP64、加密、符号链接、路径穿越、绝对路径、反斜杠、盘符、NUL 和大小写不敏感重名；解压量超过声明大小即停止。安装采用 staging 和原子注册表切换，失败不会留下部分安装。

## 权限与边界

| 权限 | 能力 |
|---|---|
| `storage` | 插件私有 KV |
| `files.read` | list、stat、readText、readBytes |
| `files.write` | writeText、writeBytes、mkdir、rename、delete、copy、move |
| `network` | HTTPS 请求 |
| `notifications` | 本地系统通知 |
| `alarms` | 持久化进程内闹钟 |

`files.write` 不隐含 `files.read`。每次宿主调用读取当前授权；未声明、未授权或停用插件的调用返回 `permission_denied`。管理页可以逐项撤销或恢复权限；恢复需要同意。没有同意对话框宿主时拒绝安装/授权。

文件引用是 `{endpoint, path}`，端点为 `local`、`device:<id>`、`share:<id>` 或 `network:<id>`。路径须为端点内的绝对路径；`files.endpoints` 默认仅 `local`。应用私有数据、缓存、数据库、安全存储、插件目录、平台敏感路径、穿越段与指向受保护位置的符号链接均不可访问。远端还受连接状态和端点自身权限约束。

申请网络权限时声明 `network: {"hosts": ["api.example.com", "*.example.org"]}`。通配只匹配子域，不匹配裸域。禁止 IP、localhost、`.local`、`.localhost` 和无点主机。请求及每一跳重定向须为无 userinfo 的白名单 HTTPS URL；最多 5 跳。客户端独立，不携带应用令牌、设备密钥或 Cookie；Web 使用 `credentials: omit`。跨主机重定向移除 Authorization。禁止 Cookie、Host、Proxy-Authorization、Connection 和 Content-Length 请求头。

升级保留 KV、闹钟与启停状态；增加权限或扩大端点/域名范围时再次征求同意。停用终止实例和定时器，但保留数据；卸载须确认，并删除包、KV、授权和闹钟。

## 宿主 API

```js
import { storage, fs, net, notify, alarms, ui, plugin, type Events } from '@folderspan/sdk';
```

除 `ui.toast` 与日志外，资源调用返回 Promise。失败是带 `code`、`message` 的 Error。错误码为 `permission_denied`、`not_found`、`invalid_argument`、`conflict`、`not_connected`、`unsupported`、`resource_exhausted`、`io_error`、`network_error`、`timeout`、`cancelled`。实例终止会取消所有在途调用。

| 命名空间 | 调用与返回 |
|---|---|
| `storage` | `get(key)`、`set(key, JSON值)`、`remove(key)`、`keys()`、`clear()`；不存在的值返回 null |
| `fs` 读取 | `list(ref)`、`stat(ref)`；`readText/readBytes(ref, {offset, length})` 返回 text/Uint8Array，以及 totalSize、offset、returnedLength、hasMore |
| `fs` 写入 | `writeText/writeBytes(ref, 内容, {mode, expectedSize, expectedUpdatedAt})`；mode 为 overwrite（默认）或 append；返回 entry、bytesWritten |
| `fs` 变更 | `mkdir(ref)`、`rename(ref, name)`、`delete(ref)` |
| `fs` 传输 | `copy/move(sources, targetDir, {conflict})`，conflict 为 error（默认）、skip、overwrite、rename；任务加入应用任务列表，可暂停/取消，结束后 Promise 返回 taskId、succeeded、skipped、failed |
| `net` | `fetch(url, {method, headers, body, timeoutMs, responseType})`；method 默认 GET、body 为文本、responseType 默认 text，可为 bytes；返回 status、headers 和 text/Uint8Array |
| `notify` | `show({id, title, body, data})` 显示/更新通知；`cancel(id)`；通知标题带插件名前缀 |
| `alarms` | `set(name, {at 或 delayMs, periodMinutes?})`；at 为 Unix 毫秒时间；`clear(name)`、`list()` |
| `ui` | `toast(message)`；页面由 Widget SDK 自动提交，校验失败保留旧树并记日志 |
| `plugin` | `on(type, handler)` 返回解除监听函数；`encodeBytes(Uint8Array)`、`decodeBytes(base64)` |

`plugin.on` 支持 fileAction（id、files、directory）、alarm（name、scheduledAt）、notificationClick（id、data）。页面打开/关闭与上下文由 SDK 管理，不提供手工监听。文件动作每项包含 ref、name、isDirectory、size、updatedAt。文件动作的 `when` 按所有选中条目匹配，扩展名忽略大小写；默认允许文件和目录、只允许单选、只允许 local。每个菜单最多显示 20 个动作。

系统提供 `console.log/info/warn/error`、`setTimeout/Interval`、`clearTimeout/Interval`、`queueMicrotask`。定时器 id 为字符串，仅随实例存活；处理函数异常和所有未处理 Promise 拒绝记日志，实例继续使用。文件动作处理失败还会显示提示。

## 组件与主题

使用 SDK 的 Text、Button、IconButton、ListItem、TextField、Switch、Checkbox、Image、Progress 和布局构造函数。按钮事件为 onPressed，文本输入为 onChange，开关为 onToggle；SDK 自动绑定回调并生成稳定传输身份。相同身份的输入和滚动状态按事件确认与受控值规则保持。

间距令牌 none/xs/sm/md/lg/xl 对应 0/4/8/16/24/32dp；align 为 start/center/end；color 为 onSurface/onSurfaceVariant/primary/secondary/tertiary/error；typography 为 headline/title/body/label；按钮 style 为 filled/tonal/outlined/text。原有令牌保持兼容；sx 开放类型化布局、十六进制颜色、字体细节、边框、圆角、阴影、状态与响应式覆盖。背景设置 `sx.backgroundColor`，支持主题 token 或十六进制颜色；width/height 会按 min/max 限制目标尺寸。支持表单、表格、树、导航和弹层，完整接口与示例见[组件与样式](plugin-enterprise-widgets.md)。图片仍仅为包内 PNG/JPEG/WebP。

内置图标：folder、file、home、settings、search、add、remove、delete、edit、save、refresh、close、check、info、warning、error、star、favorite、share、copy、download、upload、play、pause、stop、notification、alarm、language、link、lock、unlock、image、code、terminal、list、back、forward、expand、collapse、extension。未知名称显示默认扩展图标 `extension`。安装「插件开发示例」后进入「图标目录」，可查看全部实际图标、搜索名称与用途，以及选择复制对应 TypeScript 用法。

页面按宿主主题和窗口渲染；非法节点、属性、重复传输身份或超限会保留上一有效树并记录原因。相同插件页面不会重复叠加导航。页面没有注册 Widget 状态钩子时，宿主拒绝执行该页面实例；修改清单版本不能替代 Widget 页面注册。

## 限额与平台限制

| 资源 | 上限 |
|---|---|
| 引擎堆 / 栈 | 32 MiB / 256 KiB |
| 时间片 / 首次入口执行 | 250 ms / 1 s |
| 在途宿主调用 / 事件队列 / 定时器 | 16 / 256 / 64 |
| UI 树 | 2000 节点、32 层、512 KiB |
| KV | 单值 1 MiB，总量 5 MiB；200 ms 防抖快照，停止时写盘 |
| 文件读 / 写 | 单次 1 MiB / 512 KiB，读取用 offset 分段 |
| 网络 | 响应 4 MiB，最多 4 并发，超时默认 30 s、最长 60 s |
| 通知 / 闹钟 | 每分钟 10 条 / 每插件 16 个，周期至少 1 分钟 |
| 定时器 / 日志 | 最小间隔 10 ms / 最近 500 条，每条 4 KiB |

超时、OOM 或引擎故障终止实例；下次需要时重建。10 分钟内 3 次异常终止会自动停用，可在管理页看日志并重新启用。无可见页面、无调用、无定时器且空闲 10 分钟时释放实例。

Web 的所有插件在一个专用 Worker 内执行，有引擎中断与主线程看门狗。Worker 故障会使所有实例失效，随后重建，页面保持可交互。Web 请求受浏览器 CORS 限制；浏览器不能暴露的重定向返回 network_error，不绕过白名单。

Android、Linux/macOS/Windows x64、iOS 使用 quickjs-kt 1.0.15 原生库。Windows ARM64 没有该版本原生库，显示运行环境不可用并隐藏插件贡献点，保留数据。iOS/Android 真机、release R8 与 macOS/Windows 分发仍需各平台验收。WASM 与 Kotlin 适配层补丁的重建说明见 `plugin/wasm/README.md`。

闹钟不是系统后台服务，只在应用进程运行期间触发；iOS/Web 后台挂起时不执行。应用关闭期间错过的闹钟在下次启动时只补一次，周期不逐次补发。插件升级、实例重建或应用重启不会清除 KV。
