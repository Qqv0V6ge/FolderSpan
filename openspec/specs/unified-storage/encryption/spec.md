# unified-storage/encryption Specification

## Purpose

为用户主动启用的存储位置提供文件内容的端到端加密与可靠恢复，使明文和解密密钥始终由用户信任的执行端管理，并清楚说明加密格式、元数据暴露和跨功能限制。

## Requirements


### Requirement: Encryption is explicit and scoped
系统 SHALL 允许用户为指定连接的目录或资料库主动启用文件内容加密，默认关闭。启用前 SHALL 说明文件名、目录结构、密文大小和时间等服务端元数据仍可见。切换开关 SHALL 仅影响后续受管写入，不得隐式转换或覆盖已有普通文件。

#### Scenario: Enable content encryption for a directory
- **WHEN** 用户确认加密范围、元数据限制并完成恢复密钥备份
- **THEN** 后续受管上传在执行端加密，远端仅收到密文；该范围外的文件保持原处理方式

#### Scenario: Backend cannot safely update the classification manifest
- **WHEN** 后端没有经过验证的原子条件写，或执行端不能保护内容密钥
- **THEN** 系统明确拒绝启用并说明能力限制，不向远端写入未经登记的密文；普通读写、版本与分享仍按各自能力处理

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

### Requirement: Managed identity survives damaged ciphertext headers
系统 SHALL 使用由位置密钥认证的范围清单识别受管加密文件，并在上传前登记意图；不得仅凭魔数判定受管文件为普通文件。清单 SHALL 通过经过验证的后端原子条件写更新，冲突后重读合并；缺失、损坏或未知格式 SHALL 明确失败，不得自动重建空清单。恢复材料 SHALL 绑定同一范围的清单锚点。

#### Scenario: Managed ciphertext loses its complete header
- **WHEN** 受管文件的魔数或整个头部被替换
- **THEN** 系统依据认证清单拒绝将其当普通文件发布，已有目标保持不变

#### Scenario: Two clients update one encryption scope
- **WHEN** 两个执行端基于同一清单版本提交不同文件
- **THEN** 后端原子条件写只允许一个旧版本提交成功，另一端重读后合并或明确失败，不丢弃已有受管记录

#### Scenario: Scope manifest cannot be authenticated after recovery
- **WHEN** 导入恢复材料后清单缺失、认证错误或与备份锚点不匹配
- **THEN** 系统拒绝启用及受管内容读取，保留密钥和恢复材料并明确提示恢复要求
