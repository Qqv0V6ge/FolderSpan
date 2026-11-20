# 原生版本与分享

版本与分享能力以实例、账号及文件实际权限收窄。不支持和权限不足明确区分，不以空列表伪装支持。操作记录绑定协议、账号、稳定连接与根目录/资料库；显示路径相同不代表相同文件。

Google Drive 普通文件通过revisions分页，恢复所选版本需要确认并固定保留该历史版本，之后有界重新上传到同一fileId；此固定保留行为占用Drive配额。Dropbox 按 before_rev 分页读取原生历史版本；恢复通过有界流将所选历史版本写回同一文件 ID，并使用当前 rev 的 update 条件提交、autorename=false 和 strict_conflict=true。原生 restore 只接受路径，不能用于本实现的稳定 ID 恢复；并发修改或目标被替换时条件提交明确失败，不创建同名冲突副本。同名文件不会按名称替代。Nextcloud通过Versions DAV读取/恢复，Seafile保留历史commit、路径和内容ID，改名前历史可读但后端无法安全原生恢复时明确拒绝。

分享保留原生角色，不把邀请隐式降级为公开链接。有效期或角色不支持即拒绝；实际返回更宽权限时，仅补偿撤销本次新建授权，不误删原有协作者。创建前检查已有授权；仅对确认属于本次新建的 grant 建立补偿。收到该身份后的解析、后验权限或取消失败会在最长 5 秒的 NonCancellable 上下文中撤销，仍传播原取消；撤销未确认会明确报告不确定，未知 grant 身份不猜测撤销。撤销先校验资源归属，再核实服务端授权消失。日志和调试字符串不暴露访问链接。

Nextcloud34在启用公共联合分享的受控实例上可能将reader(1)扩大为reader+reshare(17)。reader原请求此时失败并撤销，用户显式选择reader+reshare才可创建，界面区分再次分享权限。Seafile资料库令牌无法访问高级端点时明确不支持，普通文件公开reader链接与目录邀请reader/writer保留其本地语义。

Nextcloud 34.0.5 与 Seafile 13.0.28 已在受控真实实例完成版本读取、确认恢复、链接/邀请及撤销，因此文件菜单开放这两个后端，仍按当前实例和账号能力检查。Seafile 邀请接收者使用原生内部用户 ID，联系邮箱不能替代该身份。

Google/Dropbox 使用既有账号旁的分享授权入口按需申请 SHARING，首次登录仍只申请基础权限；客户端、浏览器与 Runtime 均要求 broker 明确确认 acceptedPermissions，并在完成时核验实际 grantedScopes。旧 broker 或 Runtime 无法确认时明确拒绝扩权，不静默当作成功；账号身份不匹配时保留原账号。Google 分享沿用 Drive 范围并 include_granted_scopes；Dropbox 扩权才增加 sharing.read/write。

本次同步实现了独立服务仓库 services/user/api/internal/storageoauth 的权限协商、scope 核验和 Google forgetOnly 清理，受控 Redis 的 Go race/vet 检查通过。Google 取消或失败只丢弃本次 broker grant；Google 的显式 provider revoke 会影响同项目既有授权，仍仅由用户主动移除触发。Dropbox 按本次令牌撤销。正式产品默认继续使用 HTTPS api.folderspan.com，新增 broker 代码尚未部署到正式服务；本次真实授权通过独占本机测试 broker 完成，不把本机回调写入产品默认配置。

两家真实授权已确认分享 scope，并通过本阶段真实文件上传、续传、原生历史读取、确认恢复、只撤本次共享链接和同名隔离回归，生产界面已解除这两个后端的服务验收门槛。账号权限仍按每次实际响应检查。没有自有第三方接收账号的 Google/Dropbox 用户邀请及付费到期功能只做契约/拒绝语义检查，未声称真实发信或付费能力验收；Nextcloud/Seafile 邀请与期限支持范围已在受控实例验证。最终命令与范围见 verification.md。
