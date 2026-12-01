# manage-url-downloads Specification

## Purpose

让 FolderSpan 用户在桌面、移动端和配套 Web 中管理可以暂停、恢复和重试的 HTTP/HTTPS 下载，并将校验后的文件保存到用户选定的本机、其他设备或可写网络位置。

## Requirements
### Requirement: Download manager provides explicit task admission

支持的平台 SHALL 从工具箱提供「下载管理」。用户 SHALL 能添加单个 HTTP/HTTPS 链接、确认文件名和一个保存目录，并选择立即下载或稍后下载。系统 SHALL 在受理前验证输入，只有用户请求检查链接或受理下载后才可访问源站。选择稍后下载 SHALL 持久化待启动任务，并等待显式启动。

#### Scenario: Add a task for later
- **WHEN** 用户确认有效链接和目标并选择「稍后下载」
- **THEN** 下载列表显示待启动任务
- **AND** 重启后仍可找到该任务，手动启动前不会传输文件正文

#### Scenario: Cancel an unsaved draft
- **WHEN** 用户取消未提交且未请求检查链接的草稿
- **THEN** 系统不创建任务、不访问源站，也不在目标创建文件

#### Scenario: Import and test a download request
- **WHEN** 用户导入有效的原始 GET 请求并选择「测试连接」
- **THEN** 应用使用填入的链接和请求设置探测源站
- **AND** 应用通过临时提示显示 HTTP 状态和已知的文件大小，不创建下载任务或保存响应正文

#### Scenario: Infer the file name from the link
- **WHEN** 用户保留有效链接并将文件名留空
- **THEN** 应用根据链接末段路径补全名称，缺少可用末段时使用主机名

### Requirement: Downloads use a selected writable data source

目标选择 SHALL 复用 FolderSpan 可写的数据源和目录能力，包括运行端本机、已授权设备及已配置的可写网络位置。系统 SHALL 保存确切的执行端、数据源身份和目录，并在写入前复核权限和连接。失效目标 SHALL 可诊断，不得改为同名端点、当前浏览目录或其他位置。

#### Scenario: Save a link to another device
- **WHEN** 用户选中可写设备目录并启动一个下载，随后在界面切换到其他目录
- **THEN** 文件发布到最初确认的设备目录
- **AND** 列表和历史记录显示该设备与目标路径

#### Scenario: Select a writable network location
- **WHEN** 用户选择已解锁且可写的网络位置
- **THEN** 下载文件通过该连接的文件写入能力保存，并遵守该位置的加密、授权和写入语义

#### Scenario: The selected endpoint becomes unavailable
- **WHEN** 目标离线、失权或需要重新解锁
- **THEN** 任务显示具体等待或失败原因，保留可恢复进度
- **AND** 重新获得原目标授权之前不执行目标写入

### Requirement: Queue and task controls are observable

系统 SHALL 支持多个独立下载任务及有界的任务和请求并发。列表 SHALL 显示阶段、分段进度、下载与写入字节数、可用时的速度和剩余时间，以及适用的暂停、继续、取消、重试操作。应用页面离开 SHALL 不取消已受理任务。

#### Scenario: Pause one download while another runs
- **WHEN** 用户暂停同时运行的两个下载中的一个
- **THEN** 该任务停止派发并保存可恢复进度
- **AND** 另一个任务继续，暂停任务可独立恢复

#### Scenario: Show phase-specific progress
- **WHEN** 源站文件已下载，目标仍在写入
- **THEN** 任务显示写入阶段和进度
- **AND** 历史记录尚不显示该任务已完成

#### Scenario: Inspect a task and return to the full list
- **WHEN** 用户选择下载卡片或历史记录
- **THEN** 宽屏从右侧显示选中任务的详情，窄屏从底部显示详情
- **AND** 关闭详情后可继续在完整列表中操作任务

#### Scenario: Apply a bulk action to filtered downloads
- **WHEN** 用户筛选任务，在批量操作中选中当前结果并执行一个动作
- **THEN** 该动作只应用到已选且符合动作条件的任务
- **AND** 已保存的目标文件不受批量取消影响

### Requirement: Range-capable sources support adaptive downloads and recovery

可取得稳定表示、有效 Range 和可验证字节范围的源 SHALL 支持按运行条件动态分配未完成区间。系统 SHALL 将已验证并落盘的范围持久化。暂停、网络中断或重启后继续时 SHALL 先确认表示和断点一致，随后只请求未确认的范围。

#### Scenario: Resume a segmented transfer after restart
- **GIVEN** 多个范围已经确认落盘，且源站仍提供同一表示
- **WHEN** 应用重启后继续下载
- **THEN** 已确认范围无需重传，最终字节序列与源文件一致

#### Scenario: Reassign parallel work
- **WHEN** 同一任务仍有足够大的未完成区间，且一个连接可用
- **THEN** 系统可以将该连接用于剩余区间，并保持并发在上限内
- **AND** 已确认字节不重复计入进度

#### Scenario: The server ignores ranges
- **WHEN** 首次检查表明源站没有可用的 Range 能力
- **THEN** 系统使用普通单连接传输并显示续传不可用
- **AND** 中断后从头重试前向用户显示该行为

### Requirement: Changed and expired sources require safe recovery

系统 SHALL 拒绝将不同远端表示的片段拼接。下载地址失效时 SHALL 支持显式更新链接或重新授权；仅当原文件身份和版本有可验证依据时复用旧断点。无法验证时 SHALL 提示重下并等待确认。

#### Scenario: A representation changes during recovery
- **WHEN** 源文件版本变化，或续传请求返回完整响应及不匹配的范围
- **THEN** 任务要求确认重新下载，不向旧暂存追加新内容或发布拼接文件

#### Scenario: Replace an expired signed URL
- **WHEN** 用户为等待凭据的任务更新下载地址
- **THEN** 只有能够证明新地址指向同一表示时才复用旧断点
- **AND** 变更失败时保留任务和可核实的断点

### Requirement: Completion requires a verified destination commit

系统 SHALL 在任务暂存区写入并校验内容，再通过目标支持的安全提交方式发布。系统 SHALL 提供保留两个文件和遇到同名时询问的处理方式，仅对能够安全完成替换的目标提供覆盖。任务 SHALL 等待写入确认，且取消与清理只影响任务拥有的未完成资源。

#### Scenario: Transfer to a network destination loses connection
- **WHEN** 源站下载成功，写入网络目标时连接中断
- **THEN** 系统保留已验证的暂存和可用交付断点
- **AND** 重连后重试目标写入，无需向源站重新下载

#### Scenario: Commit acknowledgement is lost
- **WHEN** 远端提交可能成功，但响应在返回途中丢失
- **THEN** 任务显示结果待核实，先核实原目标的提交结果
- **AND** 不盲目重复写入，不删除原有目标

#### Scenario: The backend cannot safely replace a same-name file
- **WHEN** 底层目标缺少安全替换能力且同名文件已存在
- **THEN** 系统禁止覆盖，用户可保留两个文件或取消任务
- **AND** 原文件内容保持完整

#### Scenario: Open the saved location after success
- **WHEN** 下载任务已确认发布并且目标当前仍可访问
- **THEN** 历史记录提供可用的打开文件或定位所在目录操作

### Requirement: Platform entry and background behavior are explicit

桌面 SHALL 支持用户主动从浏览器发送链接，Android 和 iOS SHALL 支持系统分享 HTTP/HTTPS 链接。移动端 SHALL 使用受系统约束的后台传输和授权文件位置。若平台或连接被终止 SHALL 保存已确认断点，并如实显示可用的恢复动作。

#### Scenario: Receive a link from a mobile browser
- **WHEN** 用户通过系统分享将链接交给 FolderSpan
- **THEN** 下载管理显示同一新建草稿，等待用户确认目标及启动方式

#### Scenario: A mobile background transfer is interrupted by the system
- **WHEN** 平台停止任务且仍有已确认的下载或交付断点
- **THEN** 用户重新打开应用时可以恢复可用阶段，应用不伪报后台进度

### Requirement: Source credentials stay within the authorized transfer

下载 SHALL 只接受按平台策略允许的 HTTP/HTTPS 请求，并复用已有 TLS、重定向和敏感请求头边界。链接中的令牌、Cookie 及授权信息 SHALL 不进入普通任务字段、历史、日志或交付目标。需续传的秘密只能在执行端受保护存储内按任务保留，无法安全保存时 SHALL 请求用户重新提供。

#### Scenario: A download redirects across origins
- **WHEN** 目标站点将请求重定向到另一个来源
- **THEN** 下载不会把原来源凭据转交给新来源
- **AND** 任务详情和诊断不暴露带令牌的地址
