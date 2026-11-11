# Spec Delta

## RENAMED Requirements

- FROM: `### Requirement: Protocol add screens and persistence toggle`
- TO: `### Requirement: Protocol add screens and default persistence`

## MODIFIED Requirements

### Requirement: Protocol add screens and default persistence
Each FTP/SFTP/SMB/WebDav add screen SHALL collect shared Network fields (name, host, username, password, pathSeparator).
The pathSeparator field SHALL default to "/" for FTP/SFTP/WebDav and "\\" for SMB, and be editable by the user.
The FTP add screen SHALL collect port (default 21), a passive-mode toggle (default enabled), and an FTPS toggle (default disabled).
The SFTP add screen SHALL collect port (default 22), an optional private key, and optional known_hosts content.
The SMB add screen SHALL collect share name (required), port (default 445), and an optional domain/workgroup.
The LinkShare add screen SHALL collect a share link, optional password, and an optional name (defaulting to the share link host).
Add and edit forms SHALL persist a valid saved entry and update NetworkState without displaying a "save to database" toggle. Editing SHALL preserve the existing connection identity. A failed save SHALL NOT be reported as successful or silently create a session-only substitute.

#### Scenario: Save a persisted network entry
- **WHEN** the user completes a valid protocol add screen and saves
- **THEN** the network entry is stored in the database
- **AND** the entry is added to NetworkState and restored after restart

#### Scenario: Save a session-only network entry
- **WHEN** the user edits an existing session-only network entry and saves the valid form
- **THEN** the entry is persisted in the database and marked saved in NetworkState
- **AND** the form does not offer a session-only save or a persistence toggle

#### Scenario: Save fails without creating a session-only substitute
- **WHEN** the user saves a valid network form but persistence fails
- **THEN** the form reports the failure and retains the editable draft
- **AND** no successful session-only save is substituted

#### Scenario: Default FTP port
- **WHEN** the user opens the FTP add screen
- **THEN** the port field is prefilled with 21

### Requirement: 新增存储选择与账号管理

新增协议 SHALL 直接接入现有网络添加与编辑页面，复用原页面的保存和测试入口，SHALL NOT 为其新增独立配置路由。网络添加与管理流程 SHALL 展示 NFS、HTTP/HTTPS 目录、Google Drive、Dropbox、Nextcloud、Seafile，并沿用原有协议入口。用户 SHALL 能连接、测试、保存、编辑、断开和移除相应条目；只读及授权状态 SHALL 明确展示。新增及编辑表单保存 SHALL 默认持久化，不提供会话保存开关。

#### Scenario: 保存新连接
- **WHEN** 用户完成有效连接配置并选择保存
- **THEN** 连接持久化且重启后可恢复，不要求额外选择“保存到数据库”

#### Scenario: 刷新不改变连接身份
- **WHEN** 已有云盘账号刷新令牌
- **THEN** 书签、同步及文件任务引用继续指向原连接

#### Scenario: 在原页面切换协议
- **WHEN** 用户在网络添加页面切换已有协议与新增 NFS、HTTP 或云盘协议
- **THEN** 当前页面和导航栈保持不变，仅配置字段、授权区域和只读提示随协议切换；保存与测试连接继续使用原页面入口

#### Scenario: 在原页面编辑新增连接
- **WHEN** 用户编辑已保存的新增协议连接
- **THEN** 系统在现有网络编辑页面展示对应配置，保存时保留连接身份并更新持久化记录，不跳转或替换成独立配置页面

## ADDED Requirements

### Requirement: Encryption settings remain compact on shared forms
FTP、SFTP、SMB、NFS、WebDAV、S3、Google Drive、Dropbox、Nextcloud、Seafile 的新增与编辑表单 SHALL 共用默认关闭的内容加密开关和设置密码入口，按执行端真实能力开放。常驻区域 SHALL 仅展示这两类控件及简短状态，详细说明按需展开，不提供备份和旧格式维护操作；所有控件 SHALL 与其他表单字段使用统一左右内边距。

#### Scenario: Open an add or edit form
- **WHEN** 用户打开任一目标协议的新增或编辑页面
- **THEN** 加密区只常驻显示开关和密码设置/已设置/已锁定状态入口，左右边界与其他字段一致
- **AND** 主表单不直接铺开恢复文件导出、导入、验证和多段说明

#### Scenario: Open a read-only or unsupported protocol
- **WHEN** 用户选择 HTTP/HTTPS 目录、LinkShare，或当前执行端缺少该协议基础读写及安全加密能力
- **THEN** 表单不提供可启用的加密上传开关，并明确展示对应只读或能力限制
- **AND** 不将无法安全启用的状态显示为已经支持

### Requirement: Password setup and unlock use one contextual dialog
首次设置 SHALL 弹出加密密码与确认密码输入，要求新建密码至少 12 个字符且一致；已有密码位置 SHALL 通过同一入口输入原密码解锁，不要求确认新密码或恢复文件。系统 SHALL 区分协议登录密码与内容加密密码，说明密码遗忘及元数据可见限制，且不得裁剪或隐式规范化密码。

#### Scenario: Validate a new password
- **WHEN** 用户未输入密码、密码短于新建要求或两次输入不一致
- **THEN** 对话框显示对应提示并阻止提交，保留可修改输入
- **AND** 不创建远端加密位置或显示设置成功

#### Scenario: Unlock a position on another device
- **WHEN** 用户在新设备选择已有位置并输入其正确密码
- **THEN** 入口显示已解锁状态，不要求原设备、本机恢复文件或重新设置密码
- **AND** 错误密码保留原远端材料并提供可重试错误提示

### Requirement: Encryption setup participates in the existing save lifecycle
新连接 SHALL 能在首次保存前设置内容加密，不要求先保存再重进页面。保存 SHALL 先验证表单与密码，再确认执行端完成位置创建或解锁及远端材料验证，最后持久保存连接引用和启用状态。测试连接 SHALL 不初始化或改变加密位置；失败 SHALL 不回退为明文写入或虚假的已启用状态。

#### Scenario: Save a newly configured encrypted connection
- **WHEN** 用户完成有效连接字段和加密密码设置并首次保存
- **THEN** 系统验证位置创建或解锁成功后持久保存并启用，无需先退出再编辑

#### Scenario: Test without saving
- **WHEN** 用户输入加密设置后点击测试连接
- **THEN** 系统仅验证连接及已有位置的可读状态，不创建新位置、不改变启用状态或保存密码

#### Scenario: Remote setup or local persistence fails
- **WHEN** 远端初始化、解锁、校验或本地持久化任一步骤失败
- **THEN** 页面显示具体失败并保留可修正的表单，不标记已启用或回退为明文上传
- **AND** 已经产生的远端位置材料不被盲目删除；重试核实并复用原初始化结果

#### Scenario: Change the target or cancel editing
- **WHEN** 用户取消编辑，或切换协议、账号、目标目录、资料库或执行上下文
- **THEN** 旧目标的临时密码和解锁显示失效，不沿用到新目标，也不更改既有远端数据
