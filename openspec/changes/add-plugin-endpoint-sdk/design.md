## Context

现有 FileRef 已使用 local、device、network、share 字符串引用；core 的解析器从设备状态和已连接网络状态解析文件网关。plugin 宿主 API 每次调用验证持久化授权，正式与开发环境拥有独立仓库，但共用资源实现。

## Goals / Non-Goals

**Goals:** 建立独立 endpoint API，使来源发现、能力判断、入口引用与既有 fs 无需手工拼接即可衔接。

**Non-Goals:** 不主动扫描、连接或修改来源配置；不实现连接事件订阅；不扩展系统分享网关；不开放通用文件接口读取私有缓存；目录位置查询不改变已有文件访问边界。

## Decisions

- SDK 独立子路径和根入口导出 Endpoint.local/devices/shares/networks。local 是单例，其他三类 list/get 返回专用对象；设备有标准目录和书签方法，分享只有共享条目方法，网络有根目录方法。宿主使用 endpoint.<来源>.<操作>，不保留未发布的扁平 API。
- endpoint API 接收按四类来源划分的快照；仅显示数据共用 PluginEndpointInfo，来源操作使用四个不同的 Source 类型。应用装配从 DeviceState、NetworkState 生成快照；插件测试可以注入来源，避免启动真实设备连接。
- 设备合并 devices 与可解析的 socketDevices 并去重；网络使用 connectedNetworks；分享过滤 Remote 且 session.isActive。快照的 available 为 true，后续移除按 not_connected 处理，不将元数据查询当作连通性探测。
- 分享入口复用 core 的 getRootList，公开其现有方法供共享应用装配调用，保留统一的远端条目校验、来源标记和错误处理。
- list/get 允许当前 read 或 write 授权；标准目录、书签、根目录和共享条目必须 read。能力标记是来源能力与插件当前声明/授权的交集；权限仍在每次真实文件操作时重查。
- 本地标准目录直接查询 PathUtils；设备通过新 Directories Session RPC 查询真实远端目录。Session 与 WebRTC 共用设备客户端和服务；目录位置按角色过滤，分享会话不能查询。目录元数据保留缓存和应用路径，实际 fs 不豁免敏感策略；传输不支持时返回 unsupported。
- 本地与设备 listBookmarks 返回带 FileRef 的书签，过滤非法和受保护入口。
- EndpointRoot 使用最小入口结构 name/isDirectory/ref，避免为盘符伪造文件大小和修改时间。fs 元数据返回增加 ref，原字段保持。网络 id 严格沿用现有引用规则，包含的前缀不做解析或重写。
- 通用插件路径校验使用斜杠统一表示检查绝对路径和穿越，实际传给来源的路径保留原分隔符；来源网关再按自身规则校验。根入口过滤非法路径、敏感路径和已知符号链接。
- 不新增权限或持久化字段；不要求 network 权限，endpoint 复用宿主已连接的来源，并非任意网络请求。

## Risks / Trade-offs

- [枚举后来源断开] → 每次查询取新快照，沿用 not_connected；真实 IO 仍可能失败。
- [来源菜单能力不能代表每个路径 ACL] → capabilities 作为入口提示，文件操作仍由网关和远端执行访问校验。
- [分享根是文件而非目录] → 返回 isDirectory，不要求插件对文件调用 fs.list。
- [SDK 与其他正在进行的插件变更共享文件] → 仅增量修改入口、类型及 prelude，不覆盖工作区已有改动。

## Migration Plan

接口为新增，FileEntry.ref 为附加字段，无持久化数据迁移。按相关发布 tag 核对 SDK 发布历史后保持当前开发版本；发布证据不足时不自动提升。回退移除新增 Endpoint 导出、来源方法及目录 RPC，已有 fs 字段和调用形态仍可用。

应用 `v1.0.0` 已包含原有 DevicePathClient 和 Session 协议。本次新增目录 RPC，保留已发布的方法和载荷；旧设备返回未知方法时转为 unsupported，不推测路径。SDK 无发布 tag，可直接替换未发布的扁平接口并保持 0.1.0；不涉及持久化迁移。应用下次发布需要使用新的发布版本，当前任务不选择新的发布版本号。
