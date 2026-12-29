# Spec Delta

## MODIFIED Requirements

### Requirement: 唯一 Widget 开发模式与资源边界

宿主 SHALL 只安装和执行 API v1 插件，允许仅声明命令、后台订阅、服务或提供器的无界面插件免注册页面，所有声明界面的入口仍使用 Widget，不支持手写 JSON 树开发模式。所有配置页面 SHALL 默认导出 SDK Widget 类并通过开发工具装配；SDK SHALL 管理页面生命周期、事件绑定和树提交。公开 API SHALL 不提供 ui.render 或页面打开/关闭监听；构建 SHALL 拒绝作者直接导入底层 folderspan 桥接模块。声明页面但缺少 Widget 状态钩子的运行实例 SHALL 被拒绝。已存不支持 API 版本的插件 SHALL 停用且不能重新启用，提示使用新 SDK 重新构建；其用户数据 SHALL 不主动删除。新模式 SHALL 遵守既有执行预算、内存、宿主调用、UI 节点/深度/大小限制和图片来源限制。

#### Scenario: 拒绝不支持的 API 版本
- **WHEN** 用户尝试安装 apiVersion 非 1 的插件，或启动已存不支持版本的插件
- **THEN** 宿主拒绝安装或执行，提示重新构建，原有用户数据保留

#### Scenario: 拒绝手写页面
- **WHEN** 作者默认导出 JSON 对象作为页面，或直接导入底层桥接提交树
- **THEN** 构建失败并说明页面必须使用 Widget SDK

#### Scenario: 未注册 Widget 的包
- **WHEN** API v1 包声明工具箱页面，但运行入口没有注册 Widget 状态钩子
- **THEN** 宿主拒绝该页面实例并给出 Widget 注册诊断

#### Scenario: 纯后台入口
- **WHEN** 合法插件只提供后台命令且未注册页面
- **THEN** 在支持且获准的环境中运行该命令，不申请空白页面或注入界面权限

## ADDED Requirements

### Requirement: 受管嵌入区域

视图、预览和详情区域 SHALL 由宿主提供尺寸、主题、语言、焦点、可访问性和挂载生命周期，允许 Widget 组合、状态更新和异步交互。不得越界绘制、读取其他区域输入或覆盖可信确认框。宿主结束挂载后释放资源并忽略旧回调。

#### Scenario: 更换选中项
- **WHEN** 照片详情异步加载中用户选中下一张并切换主题
- **THEN** 只显示最新对象，遵循新主题，读屏可识别来源，旧请求不覆盖当前内容。
