# Spec Delta

## Purpose

让插件在文件管理器与应用全局的稳定位置提供操作、数据或交互视图，让用户能够识别来源、调整展示并在扩展不可用时继续使用宿主。

## ADDED Requirements

### Requirement: 文件管理器扩展位置

宿主 SHALL 接受 file.contextMenu、directory.contextMenu、file.toolbar、file.details、file.badges、file.columns、file.preview、file.openWith、file.thumbnail、file.views、file.filters、file.sorters 的声明。菜单与工具栏关联命令，角标、列、缩略图、筛选和排序接收受限批量数据，视图、详情、预览允许受管 Widget。

#### Scenario: 照片扩展
- **WHEN** 用户在已授权目录同时启用评分列、筛选、排序和拍摄参数
- **THEN** 列表按评分筛选和稳定排序，缺少评分的数据保持确定次序，详情只展示当前选择。

### Requirement: 应用级位置与条件

宿主 SHALL 支持 navigation.items、sidebar.views、home.widgets、toolbox.pages、settings.pages、search.providers、commands、shortcuts、statusBar.items、tasks.actions、devices.actions、share.targets。按选中类型、数量、扩展名、来源和宿主状态匹配有限条件，禁止脚本谓词。展示前只读取声明，执行前复验条件。

#### Scenario: 菜单冷启动
- **WHEN** 装有多个仅贡献菜单的插件，用户浏览不匹配的目录
- **THEN** 无插件被唤醒，伪造条件或越权选择不可执行。

#### Scenario: 平台缺少状态栏
- **WHEN** 同一命令另有工具箱入口
- **THEN** 状态栏位置报告不支持，工具箱仍可操作。

### Requirement: 扩展点由用户控制

宿主 SHALL 标明插件和本地化标题，允许按位置隐藏、禁用、恢复或调整顺序。快捷键冲突须显式选择，保留系统快捷键。禁止覆盖原生安全提示或冒充系统入口。

#### Scenario: 冲突后禁用
- **WHEN** 两个插件声明相同快捷键，用户只启用其中一个
- **THEN** 每次按键只调用选中项一次，其余手动入口保持可用。

### Requirement: 有界渲染与降级

宿主 SHALL 按可见区域批量查询，限制并发、字节、等待时间与缓存。列表滚动不得逐条同步调用插件。对象、授权、提供器或语言变化后使相应缓存失效。

#### Scenario: 迟到的角标
- **WHEN** 快速滚动、替换文件后旧批次返回或超时
- **THEN** 旧结果不覆盖新文件，原生列表仍可用，失败可诊断。
