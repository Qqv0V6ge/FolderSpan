# Spec Delta

## ADDED Requirements

### Requirement: 视频预览的异步宿主调用

公开 `@folderspan/sdk` SHALL 提供 `ui.openVideoPreview(ref: FileRef): Promise<void>`，参数仅含现有文件引用的 `endpoint` 与 `path`。可信宿主在目标已授权且播放器界面已挂载后解析 Promise，不返回媒体地址、文件句柄或播放数据。完成不代表首帧成功、解码成功或播放结束，挂载后的播放错误由预览界面呈现。

#### Scenario: 只确认界面打开

- **WHEN** 插件在有效前台操作中请求授权的本地视频，宿主已打开预览界面但尚未解码第一帧
- **THEN** Promise 以无返回数据的形式完成，播放成功不被提前记录

#### Scenario: 区分引用、授权、文件和宿主失败

- **WHEN** 同一接口分别收到非法引用、未经授权的引用、授权范围内找不到的文件、无安全预览能力的宿主、或在界面打开前因生命周期取消的请求
- **THEN** 调用分别以 `invalid_argument`、`permission_denied`、`not_found`、`unsupported` 或 `cancelled` 拒绝，且不打开外部应用或返回媒体信息
