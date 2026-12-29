# Spec Delta

## Purpose

让插件以一致方式获得应用、设备与平台环境，调用常用原生交互和采集功能，保障用户看得见当前操作的来源、目标、权限和取消结果。

## ADDED Requirements

### Requirement: 应用环境与设备

app、system、device、connectivity、theme SHALL 提供应用信息、前后台状态、允许打开的宿主功能、平台与磁盘空间、网络状态、已授权设备连接及操作、主题颜色、字体和界面偏好。按设备身份与动作复验权限，不返回连接密钥、隐藏设备或账户凭据。

#### Scenario: 设备断开
- **WHEN** 用户选择的设备断开后出现同名新设备
- **THEN** 原操作返回 not_connected，不能自动切换到新设备。

### Requirement: 可信窗口交互

dialog SHALL 提供确认、输入、选择、进度及取消，keyboard 支持作用域内的按键和快捷键，haptics 支持受限反馈。交互归属发起窗口，禁止全局键盘监听。notification 支持操作按钮、进度和点击回调，保留来源、速率限制与既有 notify 接口。

#### Scenario: 窗口焦点变化
- **WHEN** 另一个插件前置后原插件请求确认
- **THEN** 不在错误窗口展示，原窗口关闭后取消等待。

#### Scenario: 过期通知
- **WHEN** 用户点击旧安装发出的进度通知
- **THEN** 不唤起替换安装或重复任务。

### Requirement: 受控系统数据交换

clipboard、share、camera SHALL 在匹配权限、有效用户操作及系统授权下分别支持剪贴板读写、系统分享与发送文件、拍照、扫码及选择照片。明示数据、对象与接收方，交互被取消时不产生发送或持久授权。

#### Scenario: 按实际平台能力分享
- **WHEN** 用户在来源窗口审核分享的文字或一份受控文件副本
- **THEN** 明确完成返回 shared，只能确认移交系统时返回 handedOff，能识别的取消返回 cancelled。没有安全实现时返回 unsupported，禁止改用路径文字或打开文件。

#### Scenario: 自动化读取剪贴板
- **WHEN** 后台执行器重放一次历史按钮参数
- **THEN** 拒绝读取和唤起选择器，剪贴板不变。

#### Scenario: 仅分享一张照片
- **WHEN** 用户从相册选一张并指定目标
- **THEN** 只交付被确认对象，不扩大到相册或背景设备。
