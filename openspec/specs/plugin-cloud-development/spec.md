# plugin-cloud-development Specification

## Purpose

让 FileManager 通过可信平台的开发 URL 与 Studio 在不同网络连接真实开发实例，明确用户确认、设备身份、构建顺序和租约终止语义，同时保留本地 CLI 工作流与正式插件隔离。

## Requirements

### Requirement: 可信开发链接与显式确认

宿主 SHALL 在开发页接受配置允许的 HTTPS origin、精确 `/connect` 路径及 fragment 票据，拒绝用户信息、查询参数和不可信来源。打开链接 SHALL 只进入预览，展示项目、来源和权限；用户确认前不得兑换票据或运行代码。无法主动唤起的平台 SHALL 保留粘贴入口，本地 CLI 配对继续可用。

#### Scenario: 外部链接打开
- **WHEN** 用户从 Studio 打开有效平台开发链接
- **THEN** 宿主展示预览并等待确认，不自动执行项目

#### Scenario: 伪造来源
- **WHEN** 输入相似域名、HTTP、含用户信息或非约定路径的链接
- **THEN** 宿主拒绝链接，不向该地址发送票据、设备证明或账号凭据

### Requirement: 一次性票据与设备身份

宿主 SHALL 使用服务端预览和单次兑换流程，并以 Ed25519 公钥注册设备；设备私钥不得进入日志、源码、正式包或云端。设备操作 SHALL 按约定的会话、epoch、deviceId、action、buildRevision、时间戳和随机 nonce 生成证明。失效或已消费票据 SHALL 提示重新生成，不循环兑换。

#### Scenario: 两台设备兑换同一票据
- **WHEN** 两台设备同时尝试兑换同一开发票据
- **THEN** 仅服务端确认成功的设备建立连接，失败设备不能用未确认身份运行代码

#### Scenario: 签名或设备身份错误
- **WHEN** 设备证明不属于当前会话、时间失效或 nonce 被重复使用
- **THEN** 操作失败，宿主不退回匿名请求或伪造作者身份

### Requirement: 有界租约与终止

宿主 SHALL 依据服务端租约期限续租，并在离线时按本地单调时间限制有效期；进程恢复和系统休眠恢复后 SHALL 先核验租约。收到撤销、stop、epoch 失效或租约到期时 SHALL 终止连接、实例、定时器和开发贡献点，丢弃待执行命令。用户本地撤销 SHALL 立即生效，不依赖网络可达。

#### Scenario: 离线期间撤销
- **WHEN** 宿主断网且作者在 Studio 撤销设备
- **THEN** 宿主最迟在现有租约到期时停止执行；联网获知撤销后立即停止，不自动恢复旧配对

#### Scenario: 本机立即撤销
- **WHEN** 用户在断网宿主上撤销项目
- **THEN** 相应开发实例当即停止，迟到响应不能重新激活

### Requirement: 安全中继与消息归属

宿主 SHALL 使用短期单次 WSS 票据并在握手后规定期限内通过首帧认证，不将票据放入查询参数或持久缓存。所有消息 SHALL 关联 sessionId、epoch、deviceId 和 buildRevision；客户端 SHALL 拒绝越界、超限或过期命令，限制消息缓冲，重连不重放未确认命令。浏览器 SHALL 遵守真实 Origin 限制，不伪造 Origin 绕过服务端。

#### Scenario: 中继重启
- **WHEN** 中继换代导致旧 epoch 失效
- **THEN** 宿主停止旧实例并要求新的有效会话，不用旧票据自动接入新 epoch

#### Scenario: 慢连接和过期命令
- **WHEN** 消费速度不足或收到旧构建命令
- **THEN** 宿主保持有界资源并报告可恢复连接错误，过期命令不执行

### Requirement: 构建验证与原子接管

宿主 SHALL 下载完整构建并校验 SHA256、清单身份、资源路径及限额，按 epoch 和单调 buildRevision 接管，工程 revision 不得当作包 SemVer。新构建验证、启动或状态恢复失败时 SHALL 保留上一成功实例；摘要不匹配及迟到旧结果不得执行。新增权限 SHALL 再次确认，拒绝时维持原授权与实例。

#### Scenario: 下载乱序或字节被修改
- **WHEN** 旧构建晚于新构建完成，或下载内容与摘要不一致
- **THEN** 当前成功实例不被覆盖，不执行旧版或被修改的字节

#### Scenario: 权限扩大被拒绝
- **WHEN** 新构建增加权限且用户拒绝
- **THEN** 新构建不运行，原实例保持原权限，不影响同 id 正式插件

### Requirement: 真实运行反馈与能力声明

宿主 SHALL 上报实际运行构建的日志、错误和状态，保留产生事件时的 buildRevision；命令 SHALL 通过 requestId 关联响应。仅当中继协议和当前宿主均支持时 SHALL 声明 reload、restart、components、network、storage 或 source 能力。未支持的能力 SHALL 返回明确结果，不能因本地 DevTools 支持而声称云端支持断点。

#### Scenario: 旧构建日志迟到
- **WHEN** 新构建接管后收到上一构建的日志
- **THEN** 日志仍标注原 buildRevision，不能定位到新构建源码

#### Scenario: 请求未支持能力
- **WHEN** Studio 请求当前宿主未声明的调试操作
- **THEN** 宿主返回不支持，不模拟成功，也不开放正式插件的调试入口

### Requirement: 跨平台可访问状态与验收

宿主 SHALL 为预览、确认、连接、续租失败、权限拒绝和撤销提供跟随应用语言的中英文提示及键盘可达操作，保留项目和插件原文。各目标平台 SHALL 分别记录 URL 打开、不同网络连接和实际可用能力；无法运行的环境 SHALL 标记未验收或不可用及原因，不以模拟器协议测试替代真机证据。

#### Scenario: 平台阻止连接
- **WHEN** 浏览器 Origin、证书或引擎能力阻止连接
- **THEN** 用户看到明确原因和受支持的接入方式，系统不要求关闭平台安全保护

#### Scenario: 语言切换
- **WHEN** 已连接时切换应用语言并使用键盘查看设备状态
- **THEN** 控件与状态使用新语言，项目原文、有效会话和运行实例保持
