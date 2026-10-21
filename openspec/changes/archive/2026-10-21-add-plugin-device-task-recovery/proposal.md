# Proposal

## Why

Web 和运行端商城都需要支持查看作者公开插件，并让用户从 Web 为本人指定设备安排插件安装。运行端已有商城、正式安装器和 Pro 历史设备配置恢复，逐插件复用现有设置记录即可在设备下次打开时补装，并恢复同设备重装或清除数据前已保存的插件业务数据。

## What Changes

- 详情作者入口复用现有公开商城列表的稳定 `authorId`；组合筛选、分页、空态、重试和详情返回保持作者范围。
- Web“安装到设备”仅可选择当前账号在本运行端登录登记、`device_type` 精确为 `Android`、`IOS`、`JVM`、`JS` 的设备；Studio 的 `web`、空值和其他类型不可选择，JS/Wasm 运行端仍允许。
- Web 与本机商城共用 `plugin.install.<pluginId>` 安装记录，值为版本及 `desiredInstalled`，按账号和选中设备设置目标逐键更新。取消独立任务 API、结果回报日志及 Web 轮询方案。
- 启动、登录和恢复前台读取当前设备目标记录，通过已有包描述、短期下载及正式安装器补装缺失插件；不在线探测、不广播到同账号其他设备、不自动降级。
- 本机商城安装成功保存安装记录；只有主动卸载保存 false，本地初始空目录不表示删除。离线动作按账号、目标和插件保存待重试记录，不整体覆盖云端清单。
- 插件业务 KV 和私有文件通过既有可恢复 DEK/AES-GCM 加密保存；先写数据，再提交逐插件索引，确认后清理旧数据。重用 Pro 已有历史配置入口和手动同步类别。
- 恢复保持签名、版本和本机授权边界；有待恢复业务数据的首次安装直接持久禁用，原子恢复成功后再按保存意愿启用。冲突或失败保留本机内容及已确认云端快照。

## Capabilities

### New Capabilities

- `plugin-marketplace-author-catalog`：运行端作者公开插件浏览、组合筛选与返回状态。
- `plugin-device-task-execution`：沿用能力目录名，内容改为本设备安装记录读取、逐条保存与安全补装，不实现独立任务系统。
- `plugin-device-recovery`：插件业务快照、安全同设备恢复、失败保护与主动卸载。

### Modified Capabilities

- `sync-pro-configuration-settings`：将插件逐项记录及加密快照接入既有 SettingApiService 和历史配置恢复。

## Impact

涉及 proMain 商城状态、分页、repository、AppServices、DeviceSettingsSyncService 和手动同步；app/shared 生命周期及插件管理提示；plugin 业务数据端口和原子提交；core 中英文资源、变更通知及状态；相应测试、运行端文档和索引。

不新增依赖、后端专用安装任务接口、SDK 存储方法或包格式。账号购买权益仍由服务端权威校验。保留现有工作树和其他提案修改；旧跨设备双向同步提案保持未实施。
