# plugin-media-widgets Specification

## Purpose
插件需要在文件详情中显示视频或留在当前页试听单个音频。现有 `ui.openVideoPreview` 打开宿主管理的预览窗口，其签名、权限和调用方继续兼容。

## Requirements

### Requirement: 单媒体页内播放

宿主 SHALL 将 VideoPreview 与 AudioPlayer 的控制器绑定至当前插件、页面、窗口及已挂载节点实例。两种节点支持默认控件、完全自绘控件、布局、初始设置及毫秒级进度。视频支持页内展开、授权字幕和文件缩略图。音频使用纯音频路径。宿主 MUST 验证首次播放由真实前台操作触发。

#### Scenario: 单媒体控制与观察

- **WHEN** 用户在前台播放已授权媒体
- **THEN** 插件可观察状态、进度、缓冲、元数据和错误，可暂停、停止、定位、设置音量、静音、倍速、循环、响度增益和均衡器

#### Scenario: 生命周期改变

- **WHEN** 发生撤权、关窗、离页或换源
- **THEN** 宿主停止播放并释放旧解码源，旧控制器操作无法控制新的实例

### Requirement: 来源和离线授权

宿主 MUST 校验本地引用的当前文件授权。所有网络请求 SHALL 使用 HTTPS，逐次校验当前插件 network 授权及规范化 manifest.network.hosts；跨来源请求不得携带账号认证头。宿主 SHALL 将解码地址和原始字节保留在可信边界内。

#### Scenario: 播放中的派生请求

- **WHEN** 重定向、HLS 清单、分片、初始化段、密钥、字幕、封面、预加载或缩略图指向未授权域
- **THEN** 在网络请求发出前拒绝，Web 解码器亦无法访问该域

#### Scenario: 管理单条离线副本

- **WHEN** 用户下载当前媒体、订阅进度、取消或删除
- **THEN** 离线副本按插件和用户资料隔离，回放重新核验来源与授权

### Requirement: 同一接口兼容七端

Windows、macOS、Linux、Android、iOS、Web JS、Web Wasm SHALL 使用同一 SDK 与签名样例。保留旧包与 ui.openVideoPreview；播放列表、后台播放及独立新窗口均不属于此变更。

#### Scenario: 产品验收

- **WHEN** 记录某端已通过
- **THEN** 证据来自该端包含本次改动的客户端与签名样例，附重跑命令、截图、样片和权限验证结果
