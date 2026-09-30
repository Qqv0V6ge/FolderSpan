# FolderSpan 插件开发

插件是由 QuickJS 执行的 ES 模块，通过 `folderspan` 模块访问宿主能力。共享界面由 Material 3 渲染，不需要 WebView。API 版本为 1；支持 ES2023、相对模块导入和顶层 `await`，不提供 `require`、`process`、`fetch`、DOM、QuickJS `std/os` 或 npm 解析。第三方依赖须预先打包成源码模块。

## 从示例开始

示例位于 `plugin/examples/hello-toolbox/`，展示页面、输入、计数器、私有 KV、文件菜单动作、系统通知和闹钟。运行：

```bash
./gradlew --no-daemon :plugin:packageHelloPlugin
```

在工具箱 → 插件 → 从文件安装中选择 `plugin/build/examples/hello-toolbox.fsplugin`，阅读并确认权限。安装不会主动执行插件；打开页面、执行文件动作、点击通知或闹钟到点时才启动。

TypeScript 编辑器可引用 `plugin/sdk/folderspan.d.ts`。编译配置使用 `lib: ["ES2023"]`，不加入 DOM；编译结果使用 ES module 格式。插件包仅包含源码和资源，不允许 QuickJS 字节码。

## 性能测试插件

`plugin/examples/performance-lab/` 提供性能实验室，只申请私有 KV 权限。打包：

```bash
./gradlew --no-daemon :plugin:packagePerformancePlugin
```

安装 `plugin/build/examples/performance-lab.fsplugin`，打开「插件性能实验室」。默认中档、30 秒，手动选择 UI 刷新、计算与序列化、KV 并发读写或混合压力；支持停止，关闭页面也会停止。轻/中/重档分别使用 60/180/360 张复合卡片、500/250/100 ms 刷新间隔、8/32/128 KiB 载荷和 1/4/8 路 KV。重档约 1850 个节点，接近 2000 节点上限。可切换懒列表和全部展开渲染，测试期间可输入文字、选择卡片并滚动，观察界面响应。

计算测试分片执行整数运算，并做排序、JSON、Base64 往返校验；KV 测试每轮并发写入和读取并校验内容。工作轮不会叠加排队，赶不上的刷新时刻记为跳过。页面显示实际轮数/秒、宿主调用/秒、均值、P95、最大耗时和 100 ms 定时器调度延迟，保留最近 512 个样本；最近报告存入 KV，可通过按钮输出 `PERFORMANCE_REPORT` 到插件日志。停止后只删除 `bench.*` 临时键，保留报告。

时间由毫秒级 `Date.now()` 测量；建树与 `ui.render` 提交耗时不包含宿主实际绘制，不能当作 FPS；KV 宿主调用返回时不保证快照已落盘，不能当作磁盘吞吐。高负载下可能触发运行时保护，可在插件详情查看日志并重载。测试不自动运行、不读写用户文件，也不访问网络。

## 插件包与清单

`.fsplugin` 或 `.zip` 是普通 ZIP，根目录包含 `manifest.json`：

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
import { storage, fs, net, notify, alarms, ui, plugin } from 'folderspan';
```

除 `ui.render`、`ui.toast` 与日志外，资源调用返回 Promise。失败是带 `code`、`message` 的 Error。错误码为 `permission_denied`、`not_found`、`invalid_argument`、`conflict`、`not_connected`、`unsupported`、`resource_exhausted`、`io_error`、`network_error`、`timeout`、`cancelled`。实例终止会取消所有在途调用。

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
| `ui` | `render(pageId, tree)`、`toast(message)`；render 同步提交，校验失败保留旧树并记日志 |
| `plugin` | `on(type, handler)` 返回解除监听函数；`encodeBytes(Uint8Array)`、`decodeBytes(base64)` |

`plugin.on` 支持：pageOpen/pageClose（pageId）、fileAction（id、files、directory）、alarm（name、scheduledAt）、notificationClick（id、data）。文件动作每项包含 ref、name、isDirectory、size、updatedAt。文件动作的 `when` 按所有选中条目匹配，扩展名忽略大小写；默认允许文件和目录、只允许单选、只允许 local。每个菜单最多显示 20 个动作。

系统提供 `console.log/info/warn/error`、`setTimeout/Interval`、`clearTimeout/Interval`、`queueMicrotask`。定时器 id 为字符串，仅随实例存活；处理函数异常和所有未处理 Promise 拒绝记日志，实例继续使用。文件动作处理失败还会显示提示。

## 声明式 UI v1

```js
plugin.on('pageOpen', ({pageId}) => {
    ui.render(pageId, {type: 'column', gap: 'md', padding: 'md', children: [
        {type: 'text', text: 'Hello', typography: 'headline'},
        {type: 'button', text: 'Click', onClick: () => ui.toast('Hello!')}
    ]});
});
```

容器：column、row、scroll、list、card（children）。基础节点：spacer、divider、text（text、typography）、icon（icon、contentDescription）、image（src、contentDescription）、progress（可选 0–1 value）。交互节点：button（text、style、icon、onClick）、iconButton（icon、contentDescription、onClick）、listItem（text、supportingText、trailingText、icon、onClick）、textField（label、value、supportingText、onChange）、switch/checkbox（label、checked、onToggle）。交互节点可设置 enabled。

函数属性自动转换为 handler id，无需手工维护。onChange 接收文本、onToggle 接收新布尔值、listItem.onClick 接收 key。textField 本地即时显示输入；下一次 render 提供的 value 为准。`key` 在树内唯一，用于保持节点身份。图片仅为包内 PNG/JPEG/WebP，不允许网络图片。

所有节点可用 key、padding、gap、align、color。间距令牌 none/xs/sm/md/lg/xl 对应 0/4/8/16/24/32dp；align 为 start/center/end；color 为 onSurface/onSurfaceVariant/primary/secondary/tertiary/error；typography 为 headline/title/body/label；按钮 style 为 filled/tonal/outlined/text。禁止任意颜色、像素尺寸或字体。

内置图标：folder、file、home、settings、search、add、remove、delete、edit、save、refresh、close、check、info、warning、error、star、favorite、share、copy、download、upload、play、pause、stop、notification、alarm、language、link、lock、unlock、image、code、terminal、list、back、forward、expand、collapse。未知名称显示默认扩展图标。

页面按宿主主题和窗口渲染，树全量替换；非法节点/属性/令牌、重复 key 或超过限制时保留上一版并记录原因。页面有加载、尚未提交内容、崩溃后重载、已停用状态。相同插件页面不会重复叠加在导航栈中。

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
