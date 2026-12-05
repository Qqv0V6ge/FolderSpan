## Context

动机见 proposal.md。协议模块不依赖 Compose；SDK 将 Widget 树交给 QuickJS 桥接，宿主通过 commonMain 渲染。现有 Material3 1.12.0-alpha03 已包含多数 Expressive API。

## Goals / Non-Goals

目标是完整原生 UI 契约；不修改业务宿主、QuickJS 引擎或主应用主题。

## Decisions

- 协议以原生组件名称、类型化属性、命名 slots、children、Modifier 操作和控制器描述表达。删除 CSS sx 与企业组件，避免两套默认值。
- SDK 使用原生命名的组件工厂，沿用 Widget 生命周期和同步 setState。命名插槽纳入稳定路径与节点预算。
- 控制器通过递增命令序号和状态事件桥接；原生执行动画和手势。命令及回调绑定页面、组件与运行时 generation，禁止跨页面复用及过期调用。
- 插件子树使用 MaterialExpressiveTheme；原生组件负责默认主题、焦点、输入和语义。Side sheet 在 commonMain 补齐。
- 独立窗口浮层替换为插件页面内的层。保留原生 AlertDialog override、BottomSheet 和组件内容，菜单与提示复用公开 Material 3 默认值；根布局统一裁剪，遮罩仅作用于插件页面，锚点位置随布局变化重算。
- 图库分类页用懒列表直接列出全部工厂与样式的组合，各样例使用稳定 key、独立 StatefulWidget 和控制器。尺寸／宽度／分体样式的选择按钮删除，源码在同页追加展示。
- 演示插件使用两个独立工具箱页面：main 为 UI 图库，只列组件、布局和图标；sdk 为功能教程，只列生命周期、导航和宿主 API。两个目录各自搜索和保存状态，子页返回所属目录；不拆分 SDK npm 包。
- 正式示例只保留 sdk-showcase；删除 hello-toolbox、hello-toolbox-widget 和 performance-lab 及专属打包任务与测试。状态恢复、导航、源码诊断和开发服务仍使用独立 Widget 测试夹具；文件权限回归保留，生成器清理旧示例产物。
- 插件自行构建 Scaffold，宿主保留返回协调及 navigator.exit；Insets 在 Scaffold 内容边界消费一次。
- 唯一 apiVersion=1；直接替换 UI 协议，不提供旧 UI 适配层、历史版本识别、自动停用或迁移。工具、正式包、开发包和所有保留示例使用同一编号；其他 API 编号直接拒绝。

## Risks / Trade-offs

- alpha API 变化 → 锁定当前版本并直接检查缓存源码签名。
- UI 协议与 SDK 漂移 → 组件清单、严格校验和覆盖测试共同校验。
- 跨平台输入差异 → 以各目标原生组件为对照，macOS 上单独验证 iOS。
- 全量覆盖易漏项 → 图库覆盖矩阵与分项任务保持未验证状态，直到实际验收通过。

## Implementation Order

先建立协议和 SDK，再原生渲染与控制器、页面边界，迁移示例并删除企业组件，最后执行差分和跨平台验证。不实现旧 UI 的兼容或迁移路径。
