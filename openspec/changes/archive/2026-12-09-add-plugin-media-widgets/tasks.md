## 1. 实现

- [x] 1.1 实现 SDK、同 ABI 契约测试与新签名夹具。
- [x] 1.2 接入页内 Nucleus 单媒体节点、手势与生命周期。JVM 编译及专项用例见验收记录，平台实播单列在第 2 节。
- [x] 1.3 接入网络和离线安全读源，核对 Headless 普通及 Pro 契约。两种宿主均未新增任意目的地址的转发接口。
- [x] 1.4 配套 Studio 模拟和双语开发文档。

## 2. 验收

- [x] 2.1 两个 HTTPS 域名验证跳转、清单、分片、密钥与缓存拒绝，保留未授权服务请求计数。[网络回执](evidence/network/verification.json)
- [x] 2.2 同一签名样例分别验证 Windows、macOS、Linux，记录各端截图与命令。[实播验收](acceptance.md#客户端实播)
- [x] 2.3 同一原签样例已在 Android 隔离 Pixel_Tablet 和 iOS 27.2 ARM64 模拟器实际播放本地视频与纯音频。各端覆盖与未测项见 [验收记录](acceptance.md)。
- [x] 2.4 分别验证 Web JS 与 Wasm，确认浏览器请求受宿主策略约束。各制品覆盖的源码修正和实际操作见 [验收记录](acceptance.md)。
- [x] 2.5 最终 Wasm 制品实测撤权、换源、离页、关窗及媒体地址释放，Linux 本地目录撤权后重播被拒绝，旧预览 QuickJS 宿主契约及旧包验签加载已回归。见 [验收记录](acceptance.md)。
