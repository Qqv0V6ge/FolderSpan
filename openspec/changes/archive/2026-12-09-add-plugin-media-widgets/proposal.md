## Why

插件需要在文件详情中显示视频或留在当前页试听单个音频。现有 `ui.openVideoPreview` 打开宿主管理的预览窗口，其签名、权限和调用方继续兼容。

## What Changes

在现有 Widget transport 上增加 VideoPreview、AudioPlayer 和 MediaController。宿主控制媒体读取、逐请求授权、前台播放与销毁。视频可在当前页展开。离线接口只操作当前网络媒体的副本。

## Capabilities

### New Capabilities

- `plugin-media-widgets`：单媒体内嵌、授权读取、离线副本和状态事件。

## Impact

涉及私有插件 SDK、运行时、共享客户端、Web 同源媒体通道、配套 Headless、Plugin Studio 和双语开发文档。复用 Nucleus 3.0.4 和现有 Widget ABI。验收采用独立签名样例及合成媒体。
