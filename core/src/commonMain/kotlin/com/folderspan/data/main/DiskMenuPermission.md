# DiskMenuPermission

本文档说明 DiskMenuPermission 在应用中的含义。

## paste

当 `DiskMenuPermission.paste == true` 时，当前磁盘被视为“可粘贴/可接收复制”的目标，
同时也会开启 JVM 桌面端的拖拽复制支持。

JVM 拖拽行为（见
`core/src/jvmMain/kotlin/com/folderspan/utils/DesktopFileDropHandler.kt`）：
- 本地磁盘：拖拽文件/文件夹会打开目标目录（文件则打开其父目录）。
- 设备磁盘：拖拽文件会触发“上传确认”流程。
- 其他 `paste == true` 的磁盘：拖拽文件会复制到当前目录，
  通过 `FileState.copyTo` 任务执行。

`paste == false` 的磁盘不会接收拖拽复制到当前目录的操作。


## 原生分享与链接分享

原生 `ShareSession` 保留列表、文件读取和断开会话接口。原生分享的菜单允许读取和复制来源，`write`、`paste`、重命名和删除保持关闭；`v1.0.0`、`v1.0.1` 及缺失写能力字段的会话都不能成为写入目标。本次不增加分享写能力协商字段，不转换既有授权记录，也不修改发布版本。

复制目标发现可列出原生分享目录并说明只读原因，但不能勾选。`FileSelectorEntryRegion` 使用显式 Share 数据源，并在每次浏览时重新校验活动会话和目录授权根；可以浏览目录不代表获得上传权限。普通文件不能作为目标目录。

来源读取与目标写入分别判断：可读的原生分享文件仍可复制到本机、设备或网络目录。`CopyDestinationState`、粘贴/任务受理和 `FileCopyRoute` 均拒绝 Share 目标，不能通过 `DeviceBackedShareSession` 的底层设备客户端扩大授权。

链接分享现有上传授权和 HTTP 入口独立保留。链接分享的“允许上传”不向原生分享会话授予写权限，也不由复制目标页面修改。

### 复制目标页的设备写权限查询

目标页使用可选的 `CheckDirectoryWriteAccess` 会话 RPC，只读核对当前令牌的实际 `write` 授权、敏感路径限制、目录存在及平台写许可。它不创建探测文件，也不复用菜单布尔值作为远端授权依据。旧设备端不支持该 RPC 时，目标页明确显示不支持原因，普通复制仍沿用既有流程；原生分享会话不开放该 RPC，底层 Device 客户端不能绕过只读边界。
