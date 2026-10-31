## Purpose

为用户主动启用的存储位置提供文件内容的端到端加密与可靠恢复，使明文和解密密钥始终由用户信任的执行端管理，并清楚说明加密格式、元数据暴露和跨功能限制。

## ADDED Requirements

### Requirement: Encryption is explicit and scoped
系统 SHALL 允许用户为指定连接的目录或资料库主动启用文件内容加密，默认关闭。启用前 SHALL 说明文件名、目录结构、密文大小和时间等服务端元数据仍可见。切换开关 SHALL 仅影响后续受管写入，不得隐式转换或覆盖已有普通文件。

#### Scenario: Enable content encryption for a directory
- **WHEN** 用户确认加密范围、元数据限制并完成恢复密钥备份
- **THEN** 后续受管上传在执行端加密，远端仅收到密文；该范围外的文件保持原处理方式

#### Scenario: Existing plaintext is encountered
- **WHEN** 已启用加密的目录中仍有原先的普通文件
- **THEN** 系统区分普通与受管加密文件，不因开关切换自动重写历史数据

### Requirement: Encryption keys remain under user control
解密密钥 SHALL 由用户信任的原生执行端或用户选定的 Runtime 生成、保存和使用；云存储、官方 OAuth 服务、日志及普通配置同步 SHALL NOT 接收明文密钥。系统 SHALL 提供受口令保护的恢复导出和导入，首次启用前校验备份，并明确密钥丢失无法由服务方找回。

#### Scenario: Recover on a different trusted execution host
- **WHEN** 用户导入有效恢复材料并输入正确口令
- **THEN** 该执行端可读取对应加密内容，其他账号或 Runtime 不自动取得密钥

#### Scenario: Account is disconnected
- **WHEN** 用户断开云盘授权
- **THEN** 系统不因移除 OAuth 凭据而静默删除唯一的解密或恢复密钥

### Requirement: Encrypted data is authenticated and recoverable
加密文件 SHALL 使用带版本的可识别格式和经验证的认证加密实现，支持有界流式处理并校验内容、顺序和完整长度。错误密钥、损坏或未知格式 SHALL 明确失败，不得将未校验明文发布为完成文件或回退为覆盖普通文件。

#### Scenario: Ciphertext is truncated or altered
- **WHEN** 下载的加密数据缺块、被篡改或块顺序不一致
- **THEN** 完整性校验失败，临时结果不标记为成功且现有文件不被替换

#### Scenario: Resume an encrypted upload
- **WHEN** 用户恢复受管加密文件的中断上传
- **THEN** 系统只复用与同一加密输出和源身份匹配的断点，不在变化的明文上重用旧加密状态
