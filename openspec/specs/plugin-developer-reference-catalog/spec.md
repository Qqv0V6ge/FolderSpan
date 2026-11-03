## Purpose

定义完整 SDK、Compose 声明与示例参考目录的文档和测试归属，避免将文档站已有的参考页面与目录重复编入应用或正式插件包。

## Requirements

### Requirement: 参考目录归属文档与测试

完整 SDK 与 Compose API 索引、声明详情、来源摘要和生成示例 SHALL 作为文档构建或测试夹具资源维护，SHALL NOT 作为应用运行时源码、资源或普通正式插件的资源目录分发。参考目录 SHALL 标明固定上游版本、生成器版本和内容摘要。

#### Scenario: 用户查看完整 Compose API
- **WHEN** 用户需要查看固定 Compose 基线的完整声明与示例
- **THEN** 用户在文档站查阅 Compose API 参考，应用开发者中心不提供重复的参考页面

### Requirement: 应用不编入参考目录

应用构建 SHALL NOT 生成或编译完整 API 参考目录的 Kotlin 承载代码。普通插件安装、启动和运行 SHALL NOT 读取、解压或依赖该参考目录。

#### Scenario: 构建应用
- **WHEN** 构建包含插件运行时的应用
- **THEN** 生产源码集不包含 API 参考目录、参考检索器或参考页控制器

#### Scenario: 普通插件启动
- **WHEN** 用户启动兼容插件
- **THEN** 应用只加载实际需要的宿主 SDK 模块，不读取完整 SDK/Compose 参考数据

### Requirement: showcase 只携带可运行示例

正式 `sdk-showcase` SHALL 保留真实 Widget、Material 3、Canvas、Charts 与宿主 API 示例及插件专属图标，但 SHALL NOT 携带完整参考索引、SDK 实现或整个 `src` 目录的重复副本，也 SHALL NOT 提供重复的 Compose API 参考页面。需要展示的插件源码 SHALL 以选择性代码片段或构建时嵌入方式提供。

#### Scenario: 安装正式 showcase
- **WHEN** 用户安装并运行正式 showcase
- **THEN** 所有运行示例使用宿主 SDK 模块，完整 API 参考在文档站查阅，包内仅存在示例代码和专属资源

### Requirement: 参考、类型与运行时基线一致

参考目录、npm 类型、宿主 SDK 模块和运行时声明标识 SHALL 从同一固定基线生成。任一侧存在缺失、额外声明、签名差异或摘要不一致时 SHALL 阻止对应 SDK 或文档产物发布。

#### Scenario: 参考索引落后于运行时
- **WHEN** 宿主模块新增或变更公开声明但参考目录仍使用旧生成结果
- **THEN** 文档或测试的一致性检查失败，并报告不匹配的模块、声明标识和生成基线

### Requirement: 参考目录故障不影响插件运行

参考目录缺失、损坏或文档站不可访问时 SHALL 只影响参考文档与相关文档校验，SHALL NOT 阻止兼容插件安装、启动或调用宿主 SDK。

#### Scenario: 参考资源不可用
- **WHEN** 开发参考目录无法读取，但宿主 SDK 模块完整可用
- **THEN** 已安装兼容插件继续正常运行，应用不因参考资源不可用而显示运行环境错误
