## Purpose

定义当文件分享页处于可见状态时，从外部应用拖入的文件与文件夹如何进入分享列表，包括拖入路由的归属判定、跨平台条目归一化、与已有分享列表的合并语义，以及被分享列表引用的外部资源在其生命周期内保持可读的要求。

## ADDED Requirements

### Requirement: Drop routing while share screen is visible

当文件分享页是当前活动页面时，系统 SHALL 把外部拖入的文件与文件夹路由到分享列表；当分享页不是当前活动页面时，系统 SHALL 保持既有的文件浏览器拖入行为不变。

#### Scenario: Drop lands on share list

- **WHEN** 文件分享页是当前活动页面且用户从外部应用拖入一个或多个文件
- **THEN** 拖入的条目进入分享列表
- **AND** 当前浏览路径与当前磁盘不发生变化
- **AND** 不创建文件复制任务

#### Scenario: Drop outside share screen keeps existing behavior

- **WHEN** 文件分享页不是当前活动页面且用户从外部应用拖入文件
- **THEN** 拖入按既有的文件浏览器行为处理
- **AND** 分享列表保持不变

#### Scenario: Share screen closed mid-session

- **WHEN** 用户离开文件分享页后再次从外部应用拖入文件
- **THEN** 拖入按既有的文件浏览器行为处理

### Requirement: Dropped item normalization

系统 SHALL 把各平台的原生拖入载荷归一化为分享列表条目，每个条目携带可寻址路径、名称、大小、是否目录以及内容类型。归一化 SHALL 保留拖入文件夹的层级结构，并 SHALL 按路径对同一次拖入内的重复条目去重。

#### Scenario: Drop a single file

- **WHEN** 用户拖入单个文件
- **THEN** 分享列表条目使用该文件的名称、大小与内容类型
- **AND** 该条目不被标记为目录

#### Scenario: Drop a folder

- **WHEN** 用户拖入一个文件夹
- **THEN** 该文件夹作为条目进入分享列表
- **AND** 其子层级在被访问时保持原有的相对路径结构

#### Scenario: Duplicate paths within one drop

- **WHEN** 单次拖入的载荷中包含指向同一路径的多个条目
- **THEN** 该路径只产生一个分享列表条目

#### Scenario: Payload carries no readable item

- **WHEN** 拖入载荷不包含任何可读取的文件或文件夹
- **THEN** 分享列表保持不变
- **AND** 向用户提示未检测到可导入的内容

### Requirement: Merge semantics for dropped items

当分享列表已有内容且拖入条目集合与之不同时，系统 SHALL 让用户在替换、追加与取消之间选择。当分享列表为空时，系统 SHALL 直接使用拖入条目。当拖入条目集合与现有分享列表相同时，系统 SHALL 不提示用户。

#### Scenario: Append to a non-empty share list

- **WHEN** 分享列表已有条目，用户拖入不同的条目并选择追加
- **THEN** 尚未在列表中的拖入条目被加入分享列表
- **AND** 原有条目全部保留

#### Scenario: Replace a non-empty share list

- **WHEN** 分享列表已有条目，用户拖入不同的条目并选择替换
- **THEN** 分享列表仅包含本次拖入的条目

#### Scenario: Cancel the merge

- **WHEN** 用户在合并选择中取消
- **THEN** 分享列表保持不变

#### Scenario: Drop into an empty share list

- **WHEN** 分享列表为空且用户拖入条目
- **THEN** 拖入条目直接成为分享列表内容
- **AND** 不向用户提示合并选择

#### Scenario: Dropped items identical to current list

- **WHEN** 拖入条目集合与现有分享列表完全相同
- **THEN** 不向用户提示合并选择
- **AND** 分享列表内容保持等价

### Requirement: External resource availability for dropped items

对于拖入条目所引用的、由平台在拖入时临时授予访问权或临时落盘的外部资源，系统 SHALL 在该条目仍存在于分享列表期间保持其可读，并 SHALL 在条目从分享列表移除后释放或清理这些资源。

#### Scenario: Serve a dropped item after the drop gesture ends

- **WHEN** 拖入手势已结束，某个拖入条目仍在分享列表中，且已授权设备请求该条目
- **THEN** 该条目的内容可被读取

#### Scenario: Release resources after removal

- **WHEN** 拖入条目被从分享列表移除或分享列表被替换
- **THEN** 仅被这些条目引用的临时访问权与临时落盘内容被释放或清理

#### Scenario: Release resources on app teardown

- **WHEN** 应用退出
- **THEN** 拖入产生的临时访问权与临时落盘内容被释放或清理

### Requirement: Dropped items follow existing share authorization rules

拖入条目 SHALL 与通过文件选择器加入的条目适用相同的分享授权与同步规则；系统 SHALL NOT 因条目来自拖入而绕过链接分享的可分享性判定。

#### Scenario: Auto update enabled

- **WHEN** 存在已授权设备、对应的分享列表自动更新偏好为开启，且拖入改变了分享列表
- **THEN** 已授权设备的文件集合按更新后的分享列表同步

#### Scenario: Auto update disabled

- **WHEN** 存在已授权设备、对应的分享列表自动更新偏好为关闭，且拖入改变了分享列表
- **THEN** 已授权设备保留其原有文件集合
- **AND** 向用户提示分享列表已更新但设备保留原文件

#### Scenario: Item not shareable over link

- **WHEN** 某个拖入条目所属的存储位置不允许链接分享
- **THEN** 该条目不被纳入链接分享授权的文件集合
- **AND** 判定结果与该条目经文件选择器加入时一致
