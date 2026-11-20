# 统一存储 MVP 范围

交付约束见[设计](design.md)、[任务](tasks.md)和[规范](specs/)。本阶段限定桌面、Headless 及通过所选 Runtime 访问的 Web；移动端不在验收范围内。

Microsoft（OneDrive/SharePoint）已彻底移除，不作为延期提供商。新增来源为 NFS、HTTP/HTTPS 目录、Google Drive、Dropbox、Nextcloud 和 Seafile；既有协议保留。

Google Drive/Dropbox 的官方授权与受控官方 Nextcloud/Seafile 实例按任务所列范围完成验收，不代表所有账号、部署或提供商能力通过。公网回源不纳入本阶段结论，源站 HTTPS 成功不证明公网入口已修复。移动工厂的共享类型调整不能记作移动构建或实机验收。

保留原协议名称与剩余序列化字段编号；发布历史未完整确认，不据此擅自增加版本或迁移。全仓严格校验仍有既有告警，不能把本阶段规范通过写成全仓通过。后续能力以各自变更为准，不由本阶段完成状态推定。
