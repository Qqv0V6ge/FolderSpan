## Purpose

定义插件对本地、设备、分享和网络连接的目录访问申请、通配符语义、可编辑授权与动态申请，确保所有文件执行和元数据入口都受当前用户授权约束，无法建立实际目录边界时明确失败关闭。

## Requirements

### Requirement: 目录清单与通配规则

清单 SHALL 使用 `files.endpoints` 类型列表和 `files.directories` 规则列表。规则 SHALL 只包含 `endpoint`、`pattern` 及 device/share/network 的精确 `id`；`endpoint` 仅接受 local/device/share/network，后三者 MUST 携带非空精确 `id`，local MUST 不携带 id。文件操作的读取和写入 MUST 分别受全局 `files.read`、`files.write` 控制，目录规则 MUST 只限定范围，不得重复声明读写能力。类型 MUST 包含在 files.endpoints 中。

目录规则 MUST 为绝对路径，禁止穿越、NUL、设备路径别名和全盘规则。`*` SHALL 只匹配一个路径段内字符，独立段 `**` SHALL 匹配零层或多层目录。匹配目录及子树 SHALL 获得对应授权，包括后续新增的匹配目录。未声明或未确认 SHALL 默认拒绝。匹配开销 MUST 有界。

#### Scenario: 单层通配
- **WHEN** 用户授权 `/data/projects/*/exports`，且插件已获 `files.read`
- **THEN** `/data/projects/a/exports/report.txt` 可读，`/data/projects/a/private/report.txt` 和 `/data/projects/a/b/exports/report.txt` 被拒绝

#### Scenario: 缺少远端身份
- **WHEN** device/share/network 规则缺少 id 或使用通配 id
- **THEN** 清单被拒绝

### Requirement: 用户编辑与授权生命周期

用户 SHALL 能逐项修改并确认目录和远端 id，并在详情中新增、编辑、撤销。修改后的规则 SHALL 成为最终授权，申请原路径不再自动有效。授权 MUST 存入认证注册记录。升级 MUST 保留用户修改并限制在仍声明的能力和端点类型内，不自动加入新目录。开发更新失败回滚 MUST 保留最新用户撤权/编辑/停用，且不得重新安装已卸载的插件。

#### Scenario: 修改路径
- **WHEN** 用户把申请的 `/A` 修改为 `/B` 后同意
- **THEN** 仅 `/B` 成为授权范围，SDK 返回实际批准的规则

### Requirement: 动态目录申请

SDK SHALL 提供 `fs.requestAccess(ruleWithReason)` 和 `fs.getAccess()`。动态请求 MUST 携带非空、最多 512 字符的 `reason`，授权界面 SHALL 展示插件身份、原因、来源、目录规则、全局文件权限状态与通配动态覆盖说明。规则无需事先包含在 directories 中，但能力和端点类型 MUST 已声明。申请 SHALL 返回实际批准规则或 null；重复已覆盖请求 SHALL 不重复弹窗。

请求 SHALL 由前台用户操作触发，后台、无对话框宿主或限频请求 SHALL 不授予权限。申请入口 SHALL 验证插件身份而不要求已获得目标权限；恢复已声明但已撤销的目录授权 MUST 征得同意，动态目录申请不得恢复已撤销的全局 `files.read` 或 `files.write` 权限。确认提交时 SHALL 再验证插件状态和请求未过时。

#### Scenario: 说明申请用途
- **WHEN** 插件申请读取设备导出目录，reason 为“读取导出的报表以生成汇总”
- **THEN** 宿主弹窗展示原因，并仅在用户确认后保存实际批准规则

#### Scenario: 缺少申请原因
- **WHEN** requestAccess 缺少 reason 或 reason 为空白
- **THEN** 返回 invalid_argument，不显示授权弹窗

#### Scenario: 全局读取权限已撤销
- **WHEN** 插件重新申请目录范围并获得用户确认，但其全局 `files.read` 已被撤销
- **THEN** 目录规则保存而全局读取权限保持撤销，后续读取返回 permission_denied

### Requirement: 全路径执行边界

所有目录发现、文件事件、文件 I/O、递归子项和任务 SHALL 验证当前授权。复制 MUST 源可读、目标可写；移动还 MUST 源可写；改名 MUST 验证新旧路径。授权根 SHALL 不可删除或改名。敏感路径拒绝 MUST 优先于授权，链接/硬链接别名和路径替换 MUST 不逃出边界。

实际网关 MUST 提供安全执行能力，否则 SHALL 返回 unsupported。远端角色/分享范围 MUST 与插件授权取交集；不得降级为整个端点访问。撤销 SHALL 阻止后续 I/O。失去可信插件执行上下文的任务恢复/重试 MUST 不使用普通宿主网关执行。

#### Scenario: 撤销复制任务的读权限
- **WHEN** 复制进行中用户撤销源目录授权
- **THEN** 后续读取和写入被停止，任务不能通过普通重试重新取得访问权限

#### Scenario: 无安全远端网关
- **WHEN** 已匹配目录规则但远端不提供实际根约束执行能力
- **THEN** 操作返回 unsupported，不产生远端文件 I/O

### Requirement: 本地目录跨平台执行

本地目录的规则匹配、授权状态和文件网关契约 SHALL 在 Android、iOS、Web（JS/Wasm）以及 Windows/macOS/Linux Desktop 上保持一致。各平台 MAY 受系统授权、浏览器虚拟目录或文件系统能力限制；无法建立安全目录边界时 MUST 明确返回 `unsupported` 或 `permission_denied`，不得回退到无边界的普通路径 I/O。目录规则不得因宿主平台不同而重新引入目录级读写字段。

#### Scenario: 浏览器虚拟目录
- **WHEN** Web 插件使用已导入且已批准的本地虚拟目录规则
- **THEN** 文件操作只访问该虚拟目录对象及其子树，不把桌面绝对路径当作授权，也不回退到任意路径访问

### Requirement: 独立容器与多窗口下的授权弹窗归属

当应用同时存在主窗口与一个或多个独立插件容器时，动态目录申请与安装权限确认对话框 SHALL 仅在唯一目标活跃窗口宿主中展示：由独立插件容器内的用户操作发起的 `fs.requestAccess` 请求 SHALL 呈现在承载该插件的独立容器中（即使主窗口已最小化至系统托盘或处于后台不可见状态），不得在后台主窗口隐形弹出或在多个窗口重复弹出。目标独立容器在用户确认前关闭时，该次申请 SHALL 立即取消并返回 `null`。

#### Scenario: 主窗口隐藏至托盘时在独立插件窗口弹出目录授权
- **WHEN** 桌面端主窗口已最小化隐藏至系统托盘，用户在打开的独立插件窗口中触发 `fs.requestAccess`
- **THEN** 目录授权对话框直接显示在该独立插件窗口内，主窗口无需被迫弹出，其他已打开的插件窗口不重复显示该对话框

#### Scenario: Android 独立任务卡片中弹出目录授权
- **WHEN** 用户在 Android 独立插件任务卡片中点击按钮触发 `fs.requestAccess`，此时主文件管理界面处于后台停止状态
- **THEN** 目录授权对话框正常呈现在当前可见的独立插件容器中并可完成审批
