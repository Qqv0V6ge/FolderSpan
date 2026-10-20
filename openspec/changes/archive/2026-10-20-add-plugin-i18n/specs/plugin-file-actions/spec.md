## MODIFIED Requirements

### Requirement: 文件动作声明与匹配

插件可以在清单 `contributes.fileActions` 中声明动作。每个动作包含：
- `id`、`title`、可选 `icon`；`title` MUST 为非空白字符串，不接受本地化对象；宿主 SHALL 通过 `actions.<id>.title` 查找当前语言标题，所有候选缺少该键时显示清单标题；
- 可选 `when` 条件：
  - `targets`：`file`、`directory` 或二者；
  - `multiple`：是否允许多选；
  - `extensions`：扩展名列表，不区分大小写，仅对文件生效；
  - `endpoints`：`local`、`device`、`share`、`network` 的子集。

匹配规则：
- 选中的每个条目都满足条件时，系统 SHALL 在该条目的单项菜单（或多选批量菜单）中显示该动作。
- 未声明 `endpoints` 的动作只对 `local` 条目生效。
- 插件未启用、运行环境不可用，或插件缺少访问该端点所需的文件权限时，动作 SHALL 不显示。

#### Scenario: 按扩展名显示
- **WHEN** 插件声明了 `when: { targets: ["file"], extensions: ["md"] }` 的动作，用户打开 `note.MD` 的菜单
- **THEN** 菜单中显示该动作

#### Scenario: 多选不满足时隐藏
- **WHEN** 动作未允许多选，用户选中两个文件后打开批量菜单
- **THEN** 批量菜单中不显示该动作

#### Scenario: 端点不匹配
- **WHEN** 动作未声明 `endpoints`，用户打开远程设备上文件的菜单
- **THEN** 菜单中不显示该动作

#### Scenario: 标题切换不改变动作匹配
- **WHEN** 用户切换语言，使某动作的展示标题改变
- **THEN** 原有匹配条件、动作 id、可见性和事件内容保持有效

### Requirement: 菜单呈现

插件动作 SHALL 在现有菜单项之后单独成组显示，标题旁 SHALL 显示通过 `plugin.name` 解析的当前语言插件展示名称以示来源，缺少翻译时显示清单名称。只有插件动作可用时，文件菜单触发器 SHALL 仍然可见，确保用户能够打开菜单。每个菜单最多显示 20 个插件动作。

#### Scenario: 只有插件动作时菜单可打开
- **WHEN** 某条目没有任何内置可用操作，但有一个匹配的插件动作
- **THEN** 该条目仍显示菜单入口，打开后可以看到插件动作

#### Scenario: 菜单来源本地化
- **WHEN** 中文应用语言下插件同时提供动作标题和名称的中文翻译
- **THEN** 菜单显示中文动作标题及中文插件来源名称，点击仍调用原动作 id
