# Spec Delta

## MODIFIED Requirements

### Requirement: Encryption is explicit and scoped
系统 SHALL 允许用户为指定连接的目录或资料库主动启用文件内容加密，默认关闭。启用前 SHALL 说明文件名、目录结构、密文大小和时间等服务端元数据仍可见。切换开关 SHALL 仅影响后续受管写入，不得隐式转换或覆盖已有普通文件。启用 SHALL 以远端密码位置验证成功及执行端具备安全加密、提交能力为前提，不再要求人工导出并验证本地恢复文件。

#### Scenario: Enable content encryption for a directory
- **WHEN** 用户确认加密范围、元数据限制，并成功设置或验证该位置的加密密码
- **THEN** 后续受管上传在执行端加密，远端仅收到密文及认证元数据；该范围外的文件保持原处理方式
- **AND** 系统不要求用户先手动导出、重新选择并校验恢复文件

#### Scenario: Backend cannot safely update the classification manifest
- **WHEN** 后端缺少原子条件写，但执行端可以通过独立认证记录安全提交受管内容
- **THEN** 系统允许使用通用加密，不仅因缺少清单 CAS 而拒绝启用
- **AND** 若执行端不能保护内容密钥或无法完成安全提交，系统明确拒绝启用并说明限制，不产生可被当作正常文件的未登记密文；普通读写、版本与分享仍按各自能力处理

#### Scenario: Existing plaintext is encountered
- **WHEN** 已启用加密的目录中仍有原先的普通文件
- **THEN** 系统区分普通与受管加密文件，不因开关切换自动重写历史数据
- **AND** 新写入与普通文件同名时使用明确的冲突处理，不以初始化或元数据维护为由覆盖原文件

#### Scenario: Disable encryption after writing managed files
- **WHEN** 用户关闭已经写入过密文的位置的加密开关
- **THEN** 之后新建的写入按关闭状态处理，在途任务继续使用原范围
- **AND** 已有密文、位置描述和密钥不被删除或自动解密，读取已有密文仍要求有效解锁

### Requirement: Encryption keys remain under user control
解密密钥 SHALL 由用户信任的原生执行端或用户选定的 Runtime 生成、保存和使用；云存储、官方 OAuth 服务、日志及普通配置同步 SHALL NOT 接收内容密码或明文密钥。新模式 SHALL 在远端保存带版本的公开密码派生参数和受密码认证加密保护的随机位置主密钥，使用户凭同位置和相同密码在新设备恢复；不得依赖原设备账号或连接编号及本地恢复文件。系统 SHALL 明确密码遗忘或必要远端材料丢失无法由服务方代为恢复。

#### Scenario: Recover on a different trusted execution host
- **WHEN** 新设备具有同一远端位置的访问权限，读取其有效位置描述并输入正确加密密码
- **THEN** 该执行端可解锁并读取对应加密内容，即使本机账号引用和连接编号不同，也不要求原设备或导入恢复文件
- **AND** 其他账号、位置或 Runtime 不自动取得密钥和解锁状态

#### Scenario: Account is disconnected
- **WHEN** 用户断开云盘授权
- **THEN** 系统不因移除 OAuth 凭据而静默删除唯一的解密或恢复密钥
- **AND** 不删除远端受密码保护的位置材料，也不将原会话解锁状态授予之后连接的其他账号

#### Scenario: Password is wrong or the description is damaged
- **WHEN** 用户输入错误密码，或位置描述被篡改、截断、使用未知格式或不受支持的派生参数
- **THEN** 系统明确报告解锁失败或格式问题，不将其解释为尚未初始化
- **AND** 不覆盖位置描述、主密钥、密文或原本正常的目标文件

#### Scenario: Save or synchronize a configured connection
- **WHEN** 用户保存或同步已经配置内容加密的网络连接
- **THEN** 普通配置仅包含位置引用、格式与启用状态等必要非敏感数据
- **AND** 内容密码、明文主密钥和会话解锁状态不进入配置快照、日志或普通同步

### Requirement: Encrypted data is authenticated and recoverable
加密文件 SHALL 使用带版本的可识别格式和经验证的认证加密实现，支持有界流式处理并校验内容、顺序和完整长度。错误密钥、损坏或未知格式 SHALL 明确失败，不得将未校验明文发布为完成文件或回退为覆盖普通文件。任务 SHALL 只有在密文对象及其认证提交均被确认后报告写入完成；中断和不确定结果不得触发破坏性重放。

#### Scenario: Ciphertext is truncated or altered
- **WHEN** 下载的加密数据缺块、被篡改或块顺序不一致
- **THEN** 完整性校验失败，临时结果不标记为成功且现有文件不被替换

#### Scenario: Resume an encrypted upload
- **WHEN** 用户恢复受管加密文件的中断上传
- **THEN** 系统只复用与同一加密输出和源身份匹配的断点，不在变化的明文上重用旧加密状态
- **AND** 已发布提交按原操作身份核实，不能因响应丢失重复覆盖或删除文件

#### Scenario: Interrupted publication or insufficient temporary space
- **WHEN** 加密、暂存、对象上传或认证提交期间发生取消、断线、空间不足或执行端退出
- **THEN** 操作不报告成功，既有逻辑文件和目标保持可恢复
- **AND** 未完成产物不作为普通文件发布，重试先核实原操作结果，按既有任务规则处理临时文件

### Requirement: Managed identity survives damaged ciphertext headers
系统 SHALL 使用由位置密钥认证的位置描述及独立提交记录识别受管加密文件；不得仅凭魔数判定受管文件为普通文件。提交 SHALL 保留已有记录并绑定位置、条目、父修订及密文身份，不强制依赖共享可变清单或后端 CAS。必要元数据缺失、损坏、未知或与位置身份不符 SHALL 明确失败，不得重建空位置代替；已观察到的历史不得静默回退。

#### Scenario: Managed ciphertext loses its complete header
- **WHEN** 受管文件的魔数或整个头部被替换
- **THEN** 系统依据认证提交记录拒绝将其当普通文件发布，已有目标保持不变

#### Scenario: Two clients update one encryption scope
- **WHEN** 两个执行端基于同一位置已观察到的历史提交不同文件
- **THEN** 两项有效提交均可被识别和合并，不因竞争同一个清单而丢弃其中一项
- **AND** 若两端并发修改同一条目，系统保留分支并明确报告冲突，不按时钟、返回顺序或最后一次覆盖静默选择结果

#### Scenario: Scope manifest cannot be authenticated after recovery
- **WHEN** 用户用密码恢复后，必要认证元数据缺失、认证错误或与位置身份不匹配
- **THEN** 系统拒绝启用及受管内容读取，保留密钥、位置描述和恢复材料并明确提示数据问题
- **AND** 不把损坏内容作为普通文件返回，也不创建空元数据掩盖错误

#### Scenario: Delete races with a modification
- **WHEN** 一个执行端删除已观察修订，另一个执行端并发写入该条目的新修订
- **THEN** 删除不吞掉未观察的新修订，系统保留并展示需要处理的冲突

#### Scenario: Backend returns an incomplete or older history
- **WHEN** 列举失败、分页不完整、父修订缺失，或历史早于该执行端已可靠记录的修订
- **THEN** 系统明确报告视图不完整或已知回退，不把它作为完整空目录或破坏性同步的依据
- **AND** 对没有已知检查点的新设备，系统不宣称仅凭密码可以检测服务端隐藏的全部历史

## ADDED Requirements

### Requirement: Location initialization preserves existing data
系统 SHALL 在创建新密码位置前识别已有密码位置、旧格式及初始化冲突。同一位置出现多个初始化候选时 SHALL 保留全部候选和数据并停止后续受管写入，不能任意选取或覆盖其中一个。已有旧格式材料 SHALL NOT 被新格式静默替换。

#### Scenario: Two devices initialize the same location
- **WHEN** 两端并发初始化同一远端位置，立即或延迟观察到多个候选
- **THEN** 系统报告初始化冲突并冻结后续受管写入，保留已有候选、密钥和数据
- **AND** 不将缺乏全局事务的后端宣传为能够保证唯一初始化成功

#### Scenario: An existing legacy location is selected
- **WHEN** 目标包含既有旧格式加密描述或认证清单
- **THEN** 系统明确识别旧格式，提示当前不支持读取或转换，不提供旧格式兼容和备份
- **AND** 不创建新空位置替代，不自动转换或删除旧密文和恢复材料

#### Scenario: Known password location metadata disappears
- **WHEN** 已保存位置引用仍存在，但远端必要描述或初始化根记录消失
- **THEN** 系统提示元数据缺失并停止受管访问，不当作首次使用重新创建
