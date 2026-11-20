# 后端能力与恢复边界

本表描述当前代码路径，不把协议理论上支持的功能等同于已实现功能。普通同步在保存和执行时查询执行端实际读写权限；HTTP 目录仅可作为源。Web 通过 Runtime 使用执行端能力，仍受执行端账号、资料库和挂载范围约束。

| 来源 | 增量同步 | 任务内恢复与传输范围 | 原生版本 | 原生分享 |
| --- | --- | --- | --- | --- |
| FTP、SFTP、SMB | 源和可写目标 | 当前网络客户端流式整文件读写；失败项按文件重试 | 不支持统一高级接口 | 不支持统一高级接口 |
| WebDAV | 源和可写目标 | 当前通用 WebDAV GET/PUT 为整文件流；失败项按文件重试 | 不支持统一高级接口 | 不支持统一高级接口 |
| S3 | 源和可写目标 | 保留既有下载 Range/Content-Range 校验和上传 multipart 状态恢复；本变更未删除旧实现 | 不支持统一高级接口 | 不支持统一高级接口 |
| HTTP/HTTPS 目录 | 只读源 | 有界流式读取；当前未启用可恢复上传 | 不支持 | 不支持 |
| NFSv3 | 源和可写目标 | NFS 客户端块读写，任务层失败项按文件重试；不将内部 RPC 块等同于跨进程上传会话 | 不支持 | 不支持 |
| Google Drive | 源和可写目标 | 原生 resumable session；执行端保护会话秘密并按确认偏移恢复 | 原生 revisions；原生文件类型和当前服务权限可限制读取/恢复 | 原生 permissions；按可用角色、类型和到期限制验证 |
| Dropbox | 源和可写目标 | 原生 upload session；执行端保护会话秘密并按确认偏移恢复 | 原生 revision 列表、读取；按稳定 ID + 当前 rev 条件提交历史内容恢复 | 原生 shared links / file members；不自动扩大权限 |
| Nextcloud | 源和可写目标 | **文件级重试**；RESUMABLE_UPLOAD = UNSUPPORTED，未把未验证的实例 chunk API 宣称为可用 | WebDAV Versions 按稳定数值 file ID 和时间戳 revision；原生列表无游标 | OCS Share API：公开链接、用户邀请、列出与撤销 |
| Seafile | 源和可写目标 | **文件级重试**；RESUMABLE_UPLOAD = UNSUPPORTED，内部文件服务器上传不等同于受保护可恢复会话 | 用户 token：commit/file 内容 ID、历史路径分页、读取、原生 revert | 用户 token：公开只读链接，目录用户邀请；repo-token 高级接口明确不支持 |

本地与 Device/Share 的既有范围读、连续范围传输及任务检查点逻辑继续保留。它们使用独立的 copyFileWithTransferCheckpoint 路径，不能据此断言所有网络协议都支持块恢复。S3 的既有专用恢复路径也不依赖新增统一 RESUMABLE_UPLOAD 标志。流式或分块读取意味着有界内存，并不自动意味着支持从任意偏移继续。

同步运行记录保留成功和失败项的源连接、条目身份；重试仅选择失败文件。目标授权、会话偏移、源大小或修改时间发生变化时应明确失败或重新确认，不能仅从进度百分比推测已经保存。

## Nextcloud 的实例能力

版本列表通过 PROPFIND /remote.php/dav/versions/{user}/versions/{fileId}，读取选择的 revision，确认后原生 MOVE 至 restore 目录。普通文件名变化不替代稳定 file ID；ID 已改变、版本被清理、缺少权限或实例未启用版本应用都明确失败。未知版本大小或时间保留未知值。

分享权限保留原生位含义。reader=1、writer=3；实例开启公开联邦分享时可能强制附加 reshare(16)，因此另外展示 reader+reshare=17 和 writer+reshare=19。请求 reader 后收到17仍撤销并失败，只有明确选择带 reshare 的角色才可接受。不能掩盖成普通 reader。邀请目前不支持到期日期。链接通过 OCS capabilities 的 core.user.timezone 获取与原生分享相同的用户时区；原生到期日按该日 23:59:59 截止。客户端选择截止不晚于请求且仍在未来的最后一个完整原生日，因此实际期限可能提前；请求太近而没有安全日期、时区缺失或未知时在创建前拒绝。返回期限缺失或比请求更晚仍撤销并失败，无时区的返回时间按已确认的用户时区解析。

Nextcloud 34.0.5 受控真实实例已通过 WebDAV 版本创建、读取、确认恢复，以及链接/邀请创建、精确权限校验和撤销。测试使用随机专用目录，临时凭据只从执行端私有配置读取。

## Seafile 的实例能力

使用当前官方11.0及以上的 Bearer 认证；较旧服务器的 Token scheme 不在本次联调范围。repo-token 可继续普通库内读写，同步权限按实际配置，但不冒充用户级历史或分享权限。

历史分页游标封装所选文件、下一个 commit 与历史路径，跨改名继续读取时不会丢失历史路径。commit 与内容 ID 分开保存；两个内容相同的文件不会据内容哈希合并。恢复前确认版本所属连接和资料库；历史版本路径不同于当前路径时明确提示原生恢复不支持，避免在旧名称处意外创建文件。恢复后验证内容 ID 和已知大小。

普通文件支持公开只读链接；用户邀请仅支持目录或资料库根。Seafile 13 邀请接收者使用原生内部用户 ID；联系邮箱或登录名不能代替该身份，实例返回 User not found 时明确失败。邀请到期未实现时明确拒绝。返回的角色、接收者、权限或期限超出请求时撤销刚创建的授权并失败；列出和撤销只针对选定文件/目录与连接。Seafile 13.0.28 受控真实实例已通过版本读取/确认恢复、公开链接与目录邀请创建及撤销；文件邀请明确拒绝。完整命令和剩余真实账号验收见 verification.md。

## 官方接口依据

- [Dropbox 原生历史、RestoreArg 与条件 CommitInfo 定义](https://github.com/dropbox/dropbox-api-spec/blob/main/files.stone)
- [Nextcloud WebDAV Versions](https://docs.nextcloud.com/server/stable/developer_manual/client_apis/WebDAV/versions.html)
- [Nextcloud WebDAV 属性与权限](https://docs.nextcloud.com/server/stable/developer_manual/client_apis/WebDAV/basic.html)
- [Nextcloud OCS Share API](https://docs.nextcloud.com/server/stable/developer_manual/client_apis/OCS/ocs-share-api.html)
- [Nextcloud34 公开分享权限处理](https://github.com/nextcloud/server/blob/stable34/apps/files_sharing/lib/Controller/ShareAPIController.php)
- [Seafile 认证](https://seafile-api.readme.io/reference/authentication)
- [Seafile 文件历史](https://seafile-api.readme.io/reference/get_api-v2-1-repos-repo-id-file-history)
- [Seafile 原生文件恢复](https://seafile-api.readme.io/reference/post_api-v2-1-repos-repo-id-file)
- [Seafile 分享链接](https://seafile-api.readme.io/reference/post_api-v2-1-share-links)
- [Seafile 目录用户授权实现](https://github.com/haiwen/seahub/blob/master/seahub/api2/endpoints/dir_shared_items.py)

## 内容加密分类元数据

| 后端 | 认证清单读取 | 安全条件写与启用状态 |
| --- | --- | --- |
| Dropbox | 固定根目录清单、原生 rev | strict_conflict + mode.update=rev；真实授权的 create-only、stale rev、同 rev 并发提交及跨设备加密恢复已通过，启用前仍逐位置探测 |
| Nextcloud | 固定根目录清单、强 ETag；保留恢复和未恢复设备的检测 | **不支持启用加密**。Nextcloud34真实并发同旧 ETag PUT 双204，exclusive LOCK 双200，不能作为原子CAS；公开CAS入口明确Unsupported且不发写入 |
| Google Drive | 当前无认证分类适配器 | **不支持启用加密**；无已验证安全原子条件写 |
| Seafile | 当前无认证分类适配器 | **不支持启用加密**；官方 update-link/target_file 与受控镜像 UpdateLinkView 未提供可验证 revision 前置条件 |

内容加密支持范围独立于上表的普通读写、原生版本与分享，不能由 Nextcloud/Seafile 的版本分享验收推断可启用加密。JVM、Android 与 iOS 复用同一格式和传输/恢复流程，后端 CAS 合格还必须叠加执行端保护门槛：Android 必须实际使用 Keystore 包装；iOS 必须使用不回退的严格 Keychain，并校验私有文件权限、系统文件保护设置及备份排除；真机必须读回准确保护等级，模拟器编译目标仅允许该属性缺失且不能作为真实磁盘保护验收。任何保护不可用都拒绝启用，即使后端是 Dropbox 也不例外。

当前后端写入开放范围仍仅为具备已验证原子条件写的 Dropbox，平台实现不扩大 Google Drive、Nextcloud 或 Seafile 的加密能力。iOS 已取得独立 Node.js 双向格式互通证据，完整应用容器/模拟器回归与真实设备验收范围分别记录，不能由编译或单项向量通过推断全部可用。精确分类/恢复格式与资格探针见 encryption-format.md；最终真实结果见 verification.md。
