# Design

## Context

见 [proposal.md](proposal.md)。当前 PluginHostApi 分发文件、存储、网络等能力，HostSdkRegistry 已有 sdkVersion、apiVersion 和模块 ABI。SDK 根入口尚无 runtime/account 和选择器。FileSelectorEntryRegion 当前通过普通磁盘来源加载数据，不能直接作为插件浏览网关；已有目录授权、安全文件网关和 PluginConsentController 可以复用。

SessionManager 提供当前会话与身份代次。ProIntegration 的侧边栏资料映射会将邮箱作为昵称兜底，不能直接用于 SDK。plugin 与 proMain 是独立 Git 子模块，共用当前客户端 OpenSpec 根；提案不改其代码或引用。

## Goals / Non-Goals

**Goals:** 一套公开 SDK 契约、可信查询来源、受限选择器、独立账号授权，正式与开发实例及各桥接保持一致。

**Non-Goals:** 账号登录/编辑/会员查询、环境变化事件、任意磁盘浏览、远端安全网关补齐、数据库结构改动。按开发阶段直接修改当前契约，不增加兼容层、迁移、备份、升级机制或版本提升。

## Decisions

### 1. 一个环境快照入口

公开入口均从 @folderspan/sdk 根导出；新增私有桥接 namespace 和方法接入原有异步调用及错误码，不允许作者导入 folderspan。不增加独立 getSdkVersions、getPermissions 或通用 RPC 包装层。

```ts
type PluginPermission =
  | 'storage' | 'files.read' | 'files.write' | 'network'
  | 'notifications' | 'alarms' | 'account.read';
type HostCapability =
  | 'filePicker' | 'files' | 'storage' | 'network'
  | 'notifications' | 'alarms' | 'account';
interface CapabilityState {
  status: 'available' | 'unavailable' | 'unsupported' | 'unknown';
  reason: string | null;
}
interface RuntimeInfo {
  buildSdkVersion: string;
  hostSdkVersion: string;
  hostType: 'folderspan' | 'studio' | 'cli';
  hostVersion: string;
  platform: 'android' | 'ios' | 'windows' | 'macos' | 'linux'
    | 'web-js' | 'web-wasm' | 'unknown';
  mode: 'installed' | 'development' | 'simulation';
  apiVersion: number;
  supportedModules: Record<string, string>;
  declaredPermissions: PluginPermission[];
  grantedPermissions: PluginPermission[];
  capabilities: Record<HostCapability, CapabilityState>;
}
interface CurrentUser {
  uuid: string;
  name: string | null;
  avatarUrl: string | null;
}
interface FilePickerConstraints {
  allowedKinds?: Array<'file' | 'directory'>;
  allowedExtensions?: string[];
  minSizeBytes?: number;
  maxSizeBytes?: number;
}
interface FilePickerOptions {
  initialDirectory: FileRef;
  multiple?: boolean;
  displayConstraints?: FilePickerConstraints;
  selectionConstraints?: FilePickerConstraints;
}
// runtime.getInfo(): Promise<RuntimeInfo>
// account.getCurrentUser(): Promise<CurrentUser | null>
// fs.pick(options: FilePickerOptions): Promise<SelectedFile[] | null>
```

FileRef、SelectedFile 沿用当前公开结构。约束空集合沿用不额外限制的行为；大小须为非负安全整数且最小值不大于最大值；扩展名按现有选择器规范化。multiple 省略为 false。输入格式错误使用 invalid_argument，权限或范围错误使用 permission_denied。

hostVersion 来自当前宿主构建信息：FolderSpan 应用版本、Studio 包版本或 CLI 工具包版本。platform 表示宿主目标而非模拟的设备或 QuickJS 引擎；复用 PlatformType 和桌面 OS 识别，浏览器不解析 UA 猜测 OS。mode 来自当前实例，配对开发为 development，Studio/CLI 模拟为 simulation。

buildSdkVersion 来自已验证包清单；hostSdkVersion 和 supportedModules 来自实际 HostSdkRegistry；apiVersion 表示插件 API 代次。通过构造参数注入宿主环境与能力提供器，避免 plugin 依赖 app/shared 或 proMain。每次调用重新验证插件并读取快照，grantedPermissions 取声明与当前授予交集。目录规则仍用 fs.getAccess；语言、宽高和深色模式仍用 i18n/BuildContext。

### 2. 能力实现、就绪与权限分别表达

capabilities 依据当前桥接注册、提供器和可无副作用读取的宿主状态计算。未实现为 unsupported；已实现但无界面等公共条件不满足为 unavailable；实现存在而就绪无法可靠判定为 unknown；已知公共条件满足为 available。reason 在 available 时为 null，其余为不含身份资料的具体中英文原因。

files 表示文件桥接入口的支持和公共就绪，不保证所有路径或端点可读；网络不探测 URL，通知不试发，文件不试读。实际调用仍校验参数、系统条件和当前授权。account 状态只反映提供器支持与就绪，不以账号是否登录、是否获 account.read 或具体资料作为无授权查询的输出。

### 3. 最小账号资料提供器

通过现有 Pro 集成边界注入当前用户资料提供器，不将 AuthSession 或 SessionManager 暴露给 plugin/SDK。优先使用宿主已确认的最新会话资料快照，沿用现有账号失效判断；调用不刷新令牌、不触发 me 网络请求。缺少可识别的当前账号时返回 null；没有账号功能实现的宿主返回 unsupported。

HostApi 先完成插件与 account.read 校验，再读取资料。提供器按现有 profile 快照及登录资料取昵称/头像，但不复用会将邮箱作为 title 的侧边栏展示对象；仅白名单组装三个字段，无昵称/头像返回 null。账号查询不会放进 runtime.getInfo，也不增加权限申请 API；安装确认与详情权限管理增加中英文说明和撤权。

授权按已有插件权限记录管理，不新增账号级授权存储。每次读取当前账号，退出、切号和资料更新后新调用不复用旧快照；异步会话接入若跨身份代次须丢弃旧结果。SDK 得到的是调用时快照，不新增通知事件。头像 URL 本身不授权后续图片或网络请求携带宿主凭据。

### 4. 受限数据源复用现有选择界面

在选择器内部增加可注入数据源的入口，原有公开组件及普通调用继续使用其原数据源；插件宿主注入以 PluginFileApi、目录根发现和 scopedFileResolver 为基础的数据源，不能使用普通 Local/Device/Network 的全盘列表加载函数。

从 initialDirectory 解析并验证端点，加载同一端点当前授权的安全根；初始目录、书签、根入口和面包屑均不能指向范围外目录。需要导航的目录只在授权范围内显示，不通过“仅在确认时检查”弥补已泄露的元数据。显示/选择规则直接映射现有 FileSelectorConstraints；确认时重新 stat、校验授权、单选数量与选择约束。取消返回 null，成功非空；没有勾选时仅沿用允许当前目录的选择语义。

复用前台交互校验及弹窗宿主生命周期，每实例只允许一个在途请求；重复以 resource_exhausted 拒绝。控制器不持有文件 I/O 的仓库锁等待用户；选择期间调用挂起但不阻塞主线程或 Worker 泵。停用/关闭/重载释放请求，撤权拒绝旧选择。无用户交互为 permission_denied，无 UI 或安全端点实现为 unsupported，不添加短时自动关闭。

### 5. 同源构建元数据与跨仓交付

CLI buildProject 在读取配套 SDK 注册表时生成必填 buildSdkVersion，SDK 包、编译声明及注册表一致后才能输出；Studio 采用同一来源规则。正式签名生成前写入清单，宿主解析时要求非空合法 semver；不设置默认值、不推测历史构建来源，也不使用版本字符串替代 API/ABI 检查。

修改范围包括 SDK 声明/导出、prelude、Native/Web 可信模块导出、正式/开发 HostApi 组装、CLI 模拟入口与测试宿主替身。复用既有资源生成链，不维护手工镜像 SDK。

配套提案按工作区路径关联：
- folder-span/openspec/changes/extend-plugin-package-sdk-contract：严格接收字段与权限，保留原材料。
- folderspan-plugin-studio/openspec/changes/support-plugin-host-context-and-picker：浏览器构建及显式模拟。
- folder-span-docs/openspec/changes/document-plugin-host-context-and-picker：公开接入参考。
本提案的上述类型与三份新能力规格为契约依据，配套项目不得另定同名字段的含义。

## Risks / Trade-offs

- [能力快照会变化] → 实际调用重验；unknown 不伪装成功，不将能力状态等同授权。
- [普通选择器会读到全盘] → 插件必须使用受限数据源，并对所有导航入口和最终结果验证。
- [显示昵称时意外带出邮箱] → 白名单映射与缺失昵称回归，禁止使用侧边栏 title 兜底。
- [跨平台安全网关覆盖不齐] → 保持现有 unsupported 边界，分别记录 Native/Web 及实际设备验收。
- [多仓进度不一致] → 各仓独立实施和验证，全部任务初始未完成；本次只创建提案。
