# unified-storage/sharing Specification

## Purpose

通过统一文件入口提供后端原生的共享链接与用户邀请，使分享范围、有效期、协作者权限和撤销结果可理解、可验证，并保留账号和文件之间的访问隔离。

## Requirements


### Requirement: Sharing respects native access controls
系统 SHALL 仅在后端和当前账号支持时开放共享链接、邀请和权限设置，显示实际可用的访问范围、有效期与角色。提交前 SHALL 展示所选文件、接收者及权限；无法满足设置时 SHALL 拒绝操作，不得静默扩大访问范围或提升权限。

#### Scenario: Create a read-only sharing link
- **WHEN** 用户确认创建指定文件的只读共享链接
- **THEN** 系统返回服务端确认的链接与实际访问限制，不额外授予写权限

#### Scenario: Requested expiry is unsupported
- **WHEN** 用户请求的有效期不受当前后端或账号支持
- **THEN** 系统说明限制并要求重新选择，不静默创建永久公开链接

### Requirement: Invitations and revocations target exact resources
邀请、权限修改和撤销 SHALL 绑定确切连接、文件和共享记录。失败与结果不确定 SHALL 明确显示；撤销 SHALL 在服务端确认后才显示成功。分享结果 SHALL 按需展示，账号令牌和可授予访问的链接 SHALL NOT 写入日志。

#### Scenario: Revoke one collaboration grant
- **WHEN** 用户撤销所选文件的一项邀请或链接
- **THEN** 仅所选共享记录被撤销，其他协作者与其他账号的授权不受影响

#### Scenario: Encrypted file is selected for native sharing
- **WHEN** 用户对启用端到端加密的文件发起原生分享
- **THEN** 系统说明接收者只能取得密文且不会自动获得解密密钥，不将明文或密钥附加到链接
