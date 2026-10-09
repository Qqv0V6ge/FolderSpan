## Purpose

规定插件 JavaScript 在各平台的执行环境：Android、Desktop、iOS 与 Web JS/Wasm 上一致的语言与模块语义、插件之间的隔离、资源上限、按需启动与空闲回收、异常终止与自动停用，以及平台不支持时的降级表现。

## ADDED Requirements

### Requirement: 插件随 Pro 构建

插件 SHALL 与 Pro 共用 `includeProMain` 构建开关，不提供独立插件版本。CI/CD SHALL 保持 `pro` 和 `no-pro` 两种版本。

#### Scenario: Pro 包含插件
- **WHEN** `includeProMain` 未设置或为 `true`
- **THEN** 构建包含 Pro、插件模块、QuickJS 引擎及插件接入与资源

#### Scenario: 普通版排除插件
- **WHEN** `includeProMain` 为 `false`
- **THEN** 构建从项目图中排除 `:proMain`、`:plugin` 与 `:plugin:quickjs-patched`，不包含插件入口、文件动作及 QuickJS 资源，Web 清理此前构建残留的插件资源

### Requirement: 跨平台一致的执行环境

系统 SHALL 在 Android、Desktop（Linux、macOS、Windows x64）、iOS、Web JS 与 Web Wasm 上以 QuickJS 引擎执行插件，并提供一致的 ES2023 语言语义和 ES 模块语义。

模块与全局环境：
- 入口模块与它通过相对路径导入的模块均从插件包内加载。
- 清单声明的 `@folderspan/sdk` 及受管子路径从宿主版本化模块注册表按精确 ABI 加载，插件包不能覆盖同名模块。
- 底层宿主 API 通过 SDK 私有虚拟模块 `folderspan` 提供，只有可信宿主 SDK 模块可以导入；作者业务模块直接导入时 SHALL 失败。
- 插件模块 SHALL 可以使用顶层 `await`。
- 除 ECMAScript 内置对象外，系统 SHALL 只提供宿主定义的全局对象：`console`、`setTimeout`、`clearTimeout`、`setInterval`、`clearInterval`、`queueMicrotask`。不提供文件系统、网络、进程或 DOM 等环境对象。

#### Scenario: 导入包内模块与宿主模块
- **WHEN** 插件入口执行 `import { StatefulWidget } from "@folderspan/sdk"` 和 `import { util } from "./lib/util.js"`
- **THEN** 两个导入都能解析，插件在所有平台上行为相同

#### Scenario: 作者直接导入底层桥接
- **WHEN** 插件入口或包内相对模块执行 `import { storage } from "folderspan"`
- **THEN** 模块加载在执行该业务模块前失败，且不能绕过 SDK 的生命周期、状态和资源约束

#### Scenario: 禁止导入包外模块
- **WHEN** 插件尝试导入 `../other/x.js`、绝对路径或网络 URL
- **THEN** 导入失败并抛出模块加载错误，插件包外的内容不可读

#### Scenario: 没有环境对象
- **WHEN** 插件访问 `require`、`process`、`fetch`、`window` 或 `std`
- **THEN** 这些标识符均未定义

### Requirement: 插件隔离

每个启用的插件 SHALL 在独立的引擎实例中运行，与其他插件不共享全局对象、模块或内存。一个插件崩溃、超限或被终止，SHALL 不影响其他插件，也不影响应用本身的界面响应。

在 Web 上，所有插件实例 SHALL 运行在同一个专用 Web Worker 中，不在页面主线程执行插件代码。

#### Scenario: 全局状态互不可见
- **WHEN** 插件 A 设置 `globalThis.token = "x"`
- **THEN** 插件 B 读取 `globalThis.token` 得到 `undefined`

#### Scenario: Web 上死循环不冻结页面
- **WHEN** 某插件在 Web 上执行 `for(;;){}`
- **THEN** 应用页面保持可交互，该插件被终止，其他插件在 Worker 重建后可以继续使用

### Requirement: 资源上限

系统 SHALL 对每个插件实例强制执行以下上限：

| 资源 | 上限 |
|---|---|
| 堆内存 | 32 MiB |
| 调用栈 | Android 512 KiB；Desktop、iOS 与 Web Worker 256 KiB |
| 单次事件处理的连续执行时间 | 250 ms（入口模块首次执行为 1 s） |
| 同时在途的宿主调用 | 16 |
| 待处理事件队列 | 256 |
| 活动定时器 | 64 |

超出内存或执行时间上限时，系统 SHALL 终止该实例，并记录原因。超出在途调用、队列或定时器上限时，对应调用 SHALL 以 `resource_exhausted` 错误失败，实例继续运行。

#### Scenario: 执行超时
- **WHEN** 插件的某个事件处理函数连续执行超过 250 ms
- **THEN** 该实例被终止，插件日志中记录超时

#### Scenario: 内存超限
- **WHEN** 插件分配的内存超过 32 MiB
- **THEN** 该实例被终止，插件日志中记录内存超限

#### Scenario: 在途调用超限
- **WHEN** 插件同时发起第 17 个尚未完成的宿主调用
- **THEN** 该调用立即以 `resource_exhausted` 失败，前 16 个调用不受影响

### Requirement: 按需启动与空闲回收

系统 SHALL 在以下情况按需启动插件实例：打开插件页面、触发插件文件动作、到达插件闹钟时间，或点击插件通知。应用启动时 SHALL 不主动运行插件，除非有待补触发的闹钟。

当插件没有可见页面、没有在途宿主调用、没有活动定时器且持续空闲 10 分钟时，系统 SHALL 停止该实例。停止后再次需要时，实例重新启动，插件键值存储中的数据仍然可用。

#### Scenario: 打开页面时启动
- **WHEN** 用户打开某个尚未运行的插件的工具箱页面
- **THEN** 系统启动该插件并执行入口模块，页面在插件完成首次渲染后显示内容

#### Scenario: 空闲回收
- **WHEN** 插件页面关闭，并且 10 分钟内没有任何在途调用、定时器或事件
- **THEN** 该插件实例被停止并释放内存

### Requirement: 异常处理与自动停用

插件事件处理中未捕获的异常和未处理的 Promise 拒绝 SHALL 记录到插件日志，不终止实例。

实例因超时、内存超限或引擎故障被终止后，系统 SHALL 在下次需要时重新启动它。同一插件在 10 分钟内被异常终止 3 次时，系统 SHALL 自动停用该插件，并提示用户可以在插件管理中查看日志并重新启用。

#### Scenario: 未捕获异常只记录日志
- **WHEN** 插件的按钮点击处理函数抛出 `Error("boom")`
- **THEN** 插件日志记录该错误和堆栈，页面和实例继续可用

#### Scenario: 反复崩溃自动停用
- **WHEN** 同一插件在 10 分钟内因执行超时被终止 3 次
- **THEN** 系统停用该插件，并提示用户插件已被停用

### Requirement: 平台不可用时的降级

在引擎无法加载的平台或环境下（例如缺少原生引擎库的 Windows ARM64，或浏览器不支持 WebAssembly 与 Worker），系统 SHALL：
- 将插件运行环境标记为不可用；
- 在插件管理页显示原因；
- 隐藏插件贡献的工具箱页面和文件动作；
- 保留已安装插件的数据。

应用的其他功能 SHALL 不受影响。

#### Scenario: 缺少原生引擎库
- **WHEN** 应用运行在没有 QuickJS 原生库的 Windows ARM64 上
- **THEN** 插件管理页显示“当前平台不支持插件运行”，应用的其他功能正常
