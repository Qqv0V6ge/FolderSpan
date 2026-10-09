## Why
正式插件需要可跨设备安装的三种加密模式，并保持开发流程全明文。包密钥可能由持包者获取，因此本地授权必须由独立本机密钥认证。直接替换旧实现，不增加兼容、迁移或归档流程。

## What Changes
- `none` 明文 ZIP、默认 `embedded-key` 和 `external-key` 两种 AES-256-GCM 完整封套。
- 配置 `encryption: { mode, keyFile? }`，CLI 覆盖参数和不覆盖文件的 `keygen`。
- 使用唯一 v1 包与存储格式；外部密钥安装先选密钥，认证后确认权限。
- 正式插件独立分桶，完整包、授权、启用、闹钟与 KV 遵循包模式，密文使用原包密钥。
- 独立本机 HMAC-SHA256 认证随机桶索引和状态摘要；开发源码、构建、缓存、注册表、KV、配对均为明文并验证摘要。
- Android Keystore、Apple Keychain、Windows DPAPI、Linux Secret Service、Web 非导出 CryptoKey 记住包密钥。
- 失败关闭、原子换桶、暂停及刷入 KV、提交后清理，SDK API 1 和编号不变。

## Capabilities
### New Capabilities
- `plugin-private-storage`: 按模式分桶与独立认证根。
### Modified Capabilities
- `plugin-package`
- `manage-plugins`
- `plugin-developer-tooling`

## Impact
影响插件工具链、安装页、私有存储和测试文档。自带密钥可由持包者提取，支持自动解密，不提供针对持包者的代码保密。Apple、Windows 无实机环境时登记待验收。
