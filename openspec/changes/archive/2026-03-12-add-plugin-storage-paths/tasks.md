## 1. Implementation
- [x] 1.1 新增插件 `data` / `cache` 路径解析规则
- [x] 1.2 新增桥接 API：`getPluginDataPath()`、`getPluginCachePath()`
- [x] 1.3 将插件默认本地访问范围调整为自身 `data` / `cache`
- [x] 1.4 为插件 `data + cache` 写入增加 `50MB` 配额限制
- [x] 1.5 补充测试并验证多端编译

## 2. Validation
- [x] 2.1 JVM 相关插件桥接测试通过
- [x] 2.2 JS / Wasm 编译通过
