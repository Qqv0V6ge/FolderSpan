## 1. Implementation
- [x] 1.1 新增 `preferences` bridge 命名空间与 Kotlin handler/JS handler 路由
- [x] 1.2 实现插件私有 preferences 存储与并发写入控制
- [x] 1.3 为注入脚本补充 typed preferences API 与 ProtoBuf 请求字段
- [x] 1.4 补充桥接编解码、脚本暴露与 preferences 存储测试
- [x] 1.5 更新维护文档与对外使用文档

## 2. Validation
- [x] 2.1 运行 `openspec validate add-plugin-preferences-storage --strict`
- [x] 2.2 运行相关 `composeApp` JVM 测试
