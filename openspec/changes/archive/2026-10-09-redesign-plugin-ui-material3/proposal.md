## Why

现有插件 UI 用简化属性、CSS 样式和企业组件模拟交互，无法提供原生 Material 3 的默认外观、插槽及行为。插件需要完整控制页面并使用与宿主相同的跨平台 Material 3 能力。

## What Changes

- **BREAKING**：插件 UI 协议直接重建，唯一 API 编号为 1，删除旧 UI DSL、企业组件、CSS sx，不提供兼容层。
- 新建强类型组件、命名插槽、Modifier 和状态控制器，覆盖官网 36 类组件及 Expressive 变体。
- 共享渲染器直接使用原生 Material 3，缺失的 Side sheet 按官方规范实现。
- 插件拥有完整 Scaffold；宿主保留返回与统一退出能力。
- 重建组件图库，迁移业务示例，更新协议、SDK、工具与回归测试。

## Capabilities

### New Capabilities

- `plugin-material3-ui`: 完整的原生 Material 3 插件组件协议、页面和验收。

### Modified Capabilities

无。现有运行时和业务能力保持，旧 UI 直接替换。

## Impact

影响 plugin 的协议校验、SDK、打包工具、示例、共享 Compose 渲染器与文档。保留 QuickJS、业务宿主和用户数据，不提供历史版本识别、自动停用或迁移路径。
