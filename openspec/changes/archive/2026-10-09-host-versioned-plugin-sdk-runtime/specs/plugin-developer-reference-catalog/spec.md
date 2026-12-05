## Purpose

定义完整 SDK、Compose 声明与示例参考目录的宿主和文档归属，使开发者仍可离线检索固定基线，而正式插件包只携带执行所需的插件代码和专属资源。

## ADDED Requirements

### Requirement: 参考目录归属宿主

完整 SDK 与 Compose API 索引、声明详情、来源摘要和生成示例 SHALL 作为应用开发者中心、文档构建或测试夹具资源维护，SHALL NOT 作为普通正式插件的资源目录分发。参考目录 SHALL 标明固定上游版本、生成器版本和内容摘要。

#### Scenario: 用户查看完整 Compose API
- **WHEN** 用户在应用内开发者中心打开固定 Compose 基线的 API 目录
- **THEN** 应用从宿主参考资源按需读取索引和详情，不依赖已安装 showcase 包携带完整目录

### Requirement: 参考资源按需且有界读取

应用内参考目录 SHALL 支持名称、包、类型和声明标识检索，并 SHALL 以分页、分块或等效有界方式读取。打开普通插件页面或启动普通插件实例 SHALL NOT 预加载完整参考目录；页面关闭 SHALL 取消尚未完成的参考读取。

#### Scenario: 普通插件启动
- **WHEN** 用户启动不使用开发参考目录的插件
- **THEN** 应用不读取或解压完整 SDK/Compose 参考数据

#### Scenario: 关闭参考页面
- **WHEN** 用户在目录详情仍在读取时关闭开发者中心页面
- **THEN** 未完成读取被取消，后续结果不再更新已关闭页面

### Requirement: showcase 只携带可运行示例

正式 `sdk-showcase` SHALL 保留真实 Widget、Material 3、Canvas、Charts 与宿主 API 示例及插件专属图标，但 SHALL NOT 携带完整参考索引、SDK 实现或整个 `src` 目录的重复副本。需要展示的插件源码 SHALL 以选择性代码片段或构建时嵌入方式提供。

#### Scenario: 安装正式 showcase
- **WHEN** 用户安装并运行正式 showcase
- **THEN** 所有运行示例使用宿主 SDK 模块，完整 API 检索入口位于开发者中心，包内仅存在示例代码和专属资源

### Requirement: 参考、类型与运行时基线一致

参考目录、npm 类型、宿主 SDK 模块和运行时声明标识 SHALL 从同一固定基线生成。任一侧存在缺失、额外声明、签名差异或摘要不一致时 SHALL 阻止对应应用、SDK 或文档产物发布。

#### Scenario: 参考索引落后于运行时
- **WHEN** 宿主模块新增或变更公开声明但参考目录仍使用旧生成结果
- **THEN** 一致性检查失败，并报告不匹配的模块、声明标识和生成基线

### Requirement: 参考目录故障不影响插件运行

参考目录缺失、损坏或当前平台不可展示时 SHALL 只影响开发者参考功能，SHALL NOT 阻止兼容插件安装、启动或调用宿主 SDK。应用 SHALL 显示独立的参考资源错误，而不是把插件运行环境标记为不可用。

#### Scenario: 参考资源损坏
- **WHEN** 应用无法校验或读取内置 API 参考目录，但宿主 SDK 模块完整可用
- **THEN** 开发者中心显示参考资源错误，已安装兼容插件继续正常运行
