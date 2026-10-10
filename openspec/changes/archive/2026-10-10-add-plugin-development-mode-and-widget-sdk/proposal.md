## Why

插件作者目前需要手写组件树、维护页面生命周期和刷新调用，再打包、提高版本号、重新安装才能看到修改；这些重复步骤妨碍页面和业务开发。需要把日常开发收敛为“一次启动，写 TypeScript 并保存”，提供 Flutter 风格的 Widget、`build()` 和 `setState()`。

## What Changes

- 提供 TypeScript Widget SDK：自定义组件、受管理的页面状态、生命周期、自动事件绑定与合并刷新；页面可以在一个类中完成声明和状态管理。
- 支持插件内部页面栈、JSON 传参、返回结果及返回后的输入/滚动保持，接入宿主返回操作与开发重载恢复。
- 页面配置支持 showInToolbox，可隐藏同一插件的详情等内部页面，只展示选定的工具箱入口。
- 完善 API v1 的 Widget 布局契约，支持尺寸约束、`Modifier.weight`、Box 叠放、懒列表/网格和响应式页面上下文；沿用宿主 Material 3 主题、无障碍与安全校验，**BREAKING**：插件页面只接受 Widget SDK/API v1，移除手写 JSON 页面模式。
- 提供创建项目、`npm run dev` 和 `npm run build` 工作流，自动生成清单及页面注册代码，开发者只声明一次元数据，无需 Kotlin 仓库或 Gradle。
- `@folderspan/sdk` 继续提供 npm 类型、编译元数据和测试支持，但受管 SDK 运行时代码由宿主版本化模块注册表提供；开发与正式构建只打包作者代码、允许的第三方依赖和插件专属资源。
- 宿主开发页直接提供配对表单与项目列表，不显示开发模式开关；进入页面准备连接，首次配对和授权后自动连接、打开页面并接收源码构建；开发构建以 revision 更新，不要求修改正式版本号或重新安装。
- 保存后自动刷新并恢复 SDK 管理的可序列化页面状态及有效节点的输入/滚动状态；同时提供清空临时页面状态的热重启。明确这是状态恢复式重载，不承诺 Dart VM 式对象热替换。
- 编译失败保留可用页面；运行错误显示源码位置和组件路径，终端持续接收宿主日志，断线后自动重连到最新成功构建。
- 开发会话与正式插件的包、数据、授权、通知和故障记录隔离；开发代码仍经过相同的权限、安全边界与资源限额。

按用户确认的范围，所有插件页面必须使用新 Widget 模式。插件 API 版本统一为 1，不再区分历史未发布的接口编号。未知 API 版本仍被拒绝，已存不支持版本的包停用且保留用户数据。

核心验收：计数到 5 后修改按钮文字并保存，页面自动更新且仍为 5；引入编译错误时旧页面可继续操作，修正并保存后自动恢复。

## Capabilities

### New Capabilities

- `plugin-widget-sdk`：TypeScript Widget/状态/生命周期 API、自动渲染、Widget 布局协议、响应式上下文和唯一 Widget 开发契约。
- `plugin-development-mode`：宿主开发会话、配对授权、revision 更新、状态恢复、失败处理、重连与环境隔离。
- `plugin-developer-tooling`：项目创建、单一配置来源、监听编译、源码诊断与日志、正式插件包构建。

### Modified Capabilities

（无。插件基础能力仍位于活跃变更 `add-quickjs-plugin-system`，尚未进入主规范；本变更新增独立能力，并显式定义与该基础契约的衔接。）

## Impact

- 基于已实现的 `add-quickjs-plugin-system`；其尚未完成的平台验收继续保留，本变更不替代验收或归档。
- `plugin/sdk/` 从类型声明扩展为 npm 作者 SDK 与宿主同源运行时模块；新增 `plugin/tooling/` 提供开发者 CLI、项目模板、宿主 SDK external 和构建流程。
- `:plugin` 的清单版本校验、UI 树校验、消息协议、运行时管理和存储装配接入 API v1 与开发会话；复用现有 QuickJS 引擎、权限和宿主 API。
- `:app:shared` 的插件管理页、页面导航和渲染器接入开发模式、开发状态、布局上下文与错误反馈；Android、Desktop、iOS、Web JS/Wasm 使用相同的插件源码和会话语义。
- 开发工具使用 Node.js 标准库处理监听和本地服务，增加 TypeScript 类型检查、esbuild 打包和 fflate ZIP 写入依赖；应用继续复用现有 Ktor 客户端，不引入 Flutter、Dart 或 WebView。
- 更新插件开发指南、示例、验证说明和 `md_descriptions_paths.md`。
