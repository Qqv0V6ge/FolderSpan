# 同步能力验收范围

功能与完成范围见[设计](design.md)、[任务](tasks.md)和[规范](specs/)。

共享 UI 完整 `check` 未通过：Android Host 有 Compose `Build.FINGERPRINT` 初始化与缩略图上下文失败。JVM、JS/Wasm 子目标通过不能扩大为整体通过。iOS 仅完成编译，未运行设备或模拟器测试。

物理设备间 TLS/WebRTC、旧版本实体端点、外部 Google Drive、浏览器到物理宿主的负载性能，以及物理 Wi-Fi/有线切换未验收。回环原生载体和机制测试不能替代这些环境。

Android16 已验证配额停止注入，未等待自然配额耗尽；不能据注入推断完整系统时序，系统排程不保证准点。单机性能与 Java 堆采样不承诺物理网络带宽或完整原生内存峰值。
