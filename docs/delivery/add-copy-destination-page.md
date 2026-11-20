# 复制目标页交付与验证记录

日期：2026-11-10。变更：`add-copy-destination-page`。本记录对应紧凑资源卡片与实时资源状态、可编辑待复制清单、目录批量选择与位置移除；卡片不再显示剩余空间。保留主体简化及旧设备复制兼容修复。

## 交付行为

文件单项和批量菜单的复制箭头进入当前窗口的“复制到”页面。本机、每台设备和每个网络连接各占一张 Column 卡片；顶行按图标、名称、添加按钮和资源选择排列，下方列出默认主目录和追加的保存位置。卡片按目录数量自然形成瀑布网格，最小列宽 320 dp、间距及四周边距 8 dp。资源复选框批量选择该卡片的位置，单个位置也可取消；批量选择失败恢复原选择。

卡片加号直接使用已有 PathSelectorDialog，复制流程启用多目录选择，逐项核验后统一追加；任一项失败不追加且保留原选择。其他四处原有调用继续单选。目录约束和网络初始对象引用保留；取消或确认后仍处于同一复制路由。复制路径 Dialog 不显示“选择其他本机目录”；专用授权位置 Dialog 已删除，其他流程的平台授权能力保留。CopyDirectoryScreen 和 CopyMoreLocationsScreen 已删除，不再新增目录导航路由。

资源卡片使用普通主题底色、选中色、无底板图标及 titleSmall 标题，不显示剩余空间和未知容量文案；头部和路径内容无点击或悬停效果，操作只由各按钮处理。既有权限与实际磁盘写入保护保持不变。

页面沿用 Material 3 动态主题、顶栏、复选框、Dialog 和右下角复制 EFAB；按钮显示已选位置数量，保留禁用语义及提交守卫。首张卡片紧接 AppBar，卡片内部 16 dp、左右和卡片间距 8 dp，列表底部预留 EFAB 滚动空间，选中资源为 secondaryContainer。主体直接展示资源卡片，不重复显示来源数量/说明，也不提供手动刷新按钮。每条保存位置的 Checkbox 左侧提供删除 IconButton，仅移除草稿目标，已提交位置禁用。默认目录移除后使用路由级快照过滤发现结果，保留卡片和添加入口，显式重新添加可恢复；实际磁盘目录不删除。来源按钮继续带数量并打开 BottomSheet，可批量添加文件和目录、逐项移除，数量及真实复制内容同步更新，不访问全局分享选择；类型仅用图标表达。空清单禁用复制；受理中或已有位置受理后锁定来源。没有搜索、类型筛选、折叠、已选侧栏或独立复制窗口。原生分享只作可读来源；旧设备缺少可选写权限预检仍沿用现有写入链路。

整批预检、来源版本、准确连接与对象引用、自复制和父子冲突、幂等及部分受理、位置预留、后台任务租约、暂停、取消、失败重试、持久化恢复和任务产物清理保留。受理成功反馈“已提交”，不是“已复制完成”。

## 工作副本

- Linux：`fedora`，x86_64；`/home/webb/FolderSpanProjects/worktrees/add-copy-destination-page`，分支 `feat/add-copy-destination-page`；本轮基于 `f5fe663f`。
- macOS：`Mac.lan`，Darwin arm64；`/Users/webb/FolderSpanProjects/worktrees/add-copy-destination-page`；编译前同步本次源码。
- 文档：Linux `/home/webb/FolderSpanProjects/worktrees/add-copy-destination-page-docs`，分支 `docs/add-copy-destination-page`；本轮基于 `d46e99c`。
- 本地客户端与文档最终同步远端提交，保留分享历史、法律文档及其索引的本地改动；不推送或归档变更。

## 页面简化阶段验证（4ff307c6）

Gradle 公共参数为 `--no-daemon --max-workers=2 -PincludeProMain=false -Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs="-Xmx4096m -Dfile.encoding=UTF-8"`。Linux 使用 `/home/webb/.jdks/corretto-17.0.20.1` 和 `/home/webb/Android/Sdk`。构建前核对资源余量。

- 核心首轮专项：61 项通过，包含状态 13、发现 6、本机链路 9、混合链路 13、设备路径 16、连续 Session 权限 4。日志 `/tmp/simplify-copy-destination-jvm.log`。
- 共享交互专项：5 个 UI 测试和 3 个导航测试通过。六尺寸截图覆盖亮暗、手机、矮窗口和宽屏；目录取消/追加、授权拒绝/成功、失效移除及鼠标/触摸/键盘均使用真实 Compose 控件。首轮日志 `/tmp/simplify-copy-ui.log`；随后复核刷新状态仍只占一行和长名称。
- 混合链路实际读写本机磁盘、真实 DeviceFileService 和环回 SFTP 服务，验证内容、独立失败/重试、关闭页继续、源变化、撤权和恢复。Device 服务在测试进程内调用，不等于跨物理设备的 Session 端到端验收。
- `DeviceSessionPermissionTransportJvmTest` 使用真实连续字节 Session 返回未识别方法和拒绝授权，验证旧设备错误映射不会放宽权限。设备根目录服务验证主目录在首位，原生分享虚拟根不泄露物理路径。
- 按目录要求实际执行 `:app:shared:check`，同时编译 Android、JS、Wasm，使用 `CHROME_BIN=/home/webb/.local/bin/google-chrome`。日志 `/tmp/simplify-copy-required-check.log`。本轮完整检查失败：Android Host 42 项失败，JVM 有一项剪贴板用例因无图形会话抛出 HeadlessException；后续虚拟显示下 JVM 已全部通过，完整 check 本身没有记为通过。
- macOS 使用 Corretto 17.0.21、Android SDK 及 `PODS_ROOT=/Users/webb/FolderSpanProjects/FolderSpan/app/iosApp/Pods`，执行 `:app:shared:compileKotlinIosSimulatorArm64`。最终日志 `/tmp/simplify-copy-ios-final.log`；这是共享源码编译，不包含 Xcode 链接、签名或真机验收。
- 文档按子仓库指南执行纯 Markdown/翻译/图片专项检查：两语 frontmatter、英文内容、本地链接、三张共用 PNG 和已删除窗口图片的引用；不安装站点依赖或重复完整构建。

实际执行的核心首轮选择器是 `CopyDestinationStateTest`、`CopyDestinationDiscoveryTest`、`CopyDestinationLocalJvmTest`、`CopyDestinationMixedJvmTest`、`DevicePathServiceTest` 和 `DeviceSessionPermissionTransportJvmTest`；共享选择器是 `CopyDestinationUiTest` 与 `CopyDestinationNavigationTest`。后续回归还覆盖普通复制计划、AppNavigator、设备文件权限、同步存储和网络内容加密，详见最终补记。

截图位于文档工作树 `docs/tutorial-basics/file/img/copy-destination-page.png`、`copy-destination-add-folder.png` 以及保留的 `copy-destination-menu.png`，来自本轮 Compose 测试，不是绘制的示意图。

## 兼容与运行限制

本地 tag 与上游 tag 查询确认发布 `v1.0.0`、`v1.0.1`；`v1.0.1` 的 PathInfo 仍是三个原有 ProtoBuf 字段。本轮仅在已有设备根列表中优先返回经授权的用户主目录，不增加协议字段，旧客户端仍能解码；原生分享虚拟根仍为“/”。复制页和独立窗口接口未出现在这些发布 tag，删除它们不要求旧草稿迁移。应用版本与数据库格式未变。

设备预检返回真、假、未知三种状态；只有接口缺失转为未知，实际操作继续由设备端鉴权。明确拒绝授权不回退，未知也不被当作已确认的写入授权。现有应用运行实例需要加载更新后的代码后才显示新页面。

私有恢复清单仍为 schemaVersion=1，不保存明文连接凭据，使用既有数据加密密钥的 HMAC-SHA256 证明。恢复核对准确运行时地址、连接、权限与源内容，丢失或变化时明确失败。降级前应完成或取消新增复制批次；旧版不能提供这些新批次的恢复校验。

未做 Windows 构建、Android/iOS 真机、跨物理设备传输或生产应用全程手工验收。用户已取消独立复制窗口功能，双屏/拔插不再是本次功能验收项。站点完整构建和依赖不齐的 check:i18n 不作为本次纯文档验证通过项。

## 页面简化阶段最终验证（4ff307c6）

- 扩展 core JVM 回归 155/155 通过，包含当前复制、设备路径/文件权限、连续 Session 兼容提示、普通复制计划、AppNavigator、同步存储与网络内容加密。日志 `/tmp/simplify-copy-required-check.log`。
- 在临时 Xvfb 显示下，shared 全量 JVM 431/431 通过，包含最新的每资源单行、长名称/大字体、目录菜单和导航回归。日志 `/tmp/simplify-copy-final-check.log`。虚拟显示只用于测试，PID 1847926 已在 finally 中正常退出。
- 同次最终命令编译 `:app:shared:compileAndroidMain :app:shared:compileKotlinJs :app:shared:compileKotlinWasmJs :app:desktopApp:compileKotlin`，均通过；macOS 最终 iOS 模拟器共享编译通过，日志 `/tmp/simplify-copy-ios-final.log`。
- JS 与 Wasm 的 shared 浏览器测试分别 275/275 通过。Android Host 仍为 272 项中的 42 项失败：38 项 Build.FINGERPRINT 为空、2 项缩略图结果为空、2 项缩略图协程超时。未在干净基线重复这些用例，不将它们认定为已实证的基线结果，也不称完整 check 通过。
- 最终教程引用与三张 PNG 检查通过；新增“添加目录”截图在连接恢复后截取，不包含旧窗口入口或重复资源。代码与规划通过 diff 检查及 OpenSpec 严格校验。

## 旧设备复制兼容修复

根因是新页面把新增 CheckDirectoryWriteAccess 预检当作既有复制协议的硬性前置条件，导致能够创建目录和拖拽复制的旧设备被禁用。此前改为更新提示只修了文案，没有修复兼容性。现已在发现、目录解析、受理和后台恢复校验四处统一允许预检能力未知，沿用已有创建/写入鉴权；只有确切的未支持异常可回退，拒绝授权、只读、失联和目录错误继续失败。同一会话不按文件重复请求不支持的方法。

类型不一致的覆盖若要先删旧目标，在未知写权限下保留原目标并提示保留两者，避免先删后写遭拒造成内容丢失。普通文件复制及同类型文件覆盖仍使用既有协议。

回归先在修改前复现旧设备目录被禁用，再验证无新 RPC 的设备实际复制、服务器拒写后原文件保留、类型替换前保留旧目录，以及连续 Session 的能力缓存和动态权限。验证结果见本轮日志 `/tmp/copy-legacy-reproduce.log`、`/tmp/copy-legacy-fix-tests.log`，最终统计在交付前补齐。

本次修复最终验证：扩展 core JVM 148 项与 shared JVM 14 项通过，Linux 的 JVM/桌面、Android、JS、Wasm 编译通过，macOS 的 iOS Simulator arm64 共享编译通过。命令使用普通版、JDK 17、`--no-daemon --max-workers=2`，日志 `/tmp/copy-legacy-final-check.log` 和 `/tmp/copy-legacy-ios.log`。

覆盖保护用例另外断言真实设备服务收到写入并返回权限拒绝，或删除前保护明确触发，不以任意失败代替正确失败；本轮只修改核心兼容逻辑，未重复上轮完整 shared:check，保留此前 Android Host 42 项失败记录。未安装或更新手机 APK，也未将模拟旧协议的测试描述为 Redmi 真机验收。

## 瀑布网格与来源文件清单验证

本轮变更仅涉及选择页面、来源清单、预览、字符串、UI 回归及规划/教程；保留前一提交的旧设备兼容修复。默认资源仍每个一个主目录，按需添加独立目录；预览的额外路径仅用于检验布局，不会注入生产资源。

- 专项 JVM：CopyDestinationUiTest 8 项、CopyDestinationNavigationTest 3 项通过，日志 `/tmp/copy-grid-ui-final.log`。覆盖六尺寸亮暗截图、鼠标/触摸/键盘、失效移除、目录菜单/重试、长名称和 1.4 倍字体、实际多列与短卡下方填充、来源清单的请求隔离，以及 640×360 窗口中 40 个来源滚动/关闭。
- 首次专项的瀑布断言把样例原始顺序当成页面排序，修正为 CopyDestinationState.visibleDestinations 的真实排序后通过；生产代码未为迎合断言改变排序。来源/选择与原有受理链路保持准确身份。
- macOS 同步本轮源码后 `:app:shared:compileKotlinIosSimulatorArm64` 通过，日志 `/tmp/copy-grid-ios.log`；这是共享代码编译，不包含链接、签名或真机操作。
- 六尺寸、来源清单与目录菜单截图来自真实 Compose 测试，已更新教程共用截图；未修改生产应用现有运行实例。

本轮最终执行 `:app:shared:check :app:shared:compileAndroidMain :app:shared:compileKotlinJs :app:shared:compileKotlinWasmJs :app:desktopApp:compileKotlin :core:jvmTest`，使用 `--continue` 收集失败后的其他检查；core 的选择器为 CopyDestination*、CopyBatchAdmissionTest、CopyTargetReservationsTest、CopyValidationPersistenceJvmTest、NativeShareCopyPolicyTest、DeviceSessionPermissionTransportJvmTest、DeviceFileServiceTest、DevicePathServiceTest、FilePasteOperationPlannerTest、AppNavigatorTest、NetworkContentEncryption*、SyncStorage*（通配无匹配项不计入覆盖）。日志 `/tmp/copy-grid-required-check.log`。

- shared 全量 JVM 434/434、JS 浏览器 275/275、Wasm 浏览器 275/275 通过；本轮 core 专项 128/128 通过。未重新执行的加密/同步回归仍以前述兼容修复与页面简化阶段记录为证据，不把未匹配的选择器当作执行成功。
- JVM/桌面、Android、JS、Wasm 共享代码编译通过；macOS iOS Simulator arm64 共享代码编译通过。Linux 与 macOS 的页面、预览和中英文字符串 SHA256 一致。
- 完整 shared:check 失败：allTests 汇总 Android Host 的 272 项中 42 项失败，细分仍为 38 项 Build.FINGERPRINT 空值、2 项缩略图结果为空、2 项缩略图协程超时。未在干净基线复测，不声称完整检查通过或已证明与本变更无关。
- 在临时 Xvfb :2 下执行 JVM 检查，server PID 1872020 已在 finally 中退出；本次 wrapper 1872024、Gradle daemon 1872065、driver 1871795 均已确认退出。macOS 本次构建也已退出，没有启动生产应用或修改其现有实例。
- 纯教程修改的双语 frontmatter、各 20 张图片引用、本地链接、4 张共用 PNG、差异及索引检查通过；未安装站点依赖或执行完整站点构建。

未做 Redmi 真机复制、Android/iOS 真机、Windows 构建或 iOS 链接/签名。

## 资源卡片与目录 Dialog 验证

本轮根据明确的 Column(Row(图标、名称、剩余空间、添加、选择), 保存位置…) 结构，将同一端点的目录收拢到一张卡片；保留准确位置、来源快照、只读边界及任务执行流程。复用 PathSelectorDialog 和 FullSizeFileSelectorDialog，不新增 UI 依赖或远程协议。

专项验证包括按资源分组、批量勾选失败回滚、失败连接局部重试、加号不误触资源复选框、六尺寸亮暗和大字体、真实目录 Dialog 的取消/追加及返回来源、平台授权取消/拒绝/别名去重，以及容量未知/为零/异常/取消。路径 Dialog 的四处原有调用均为目录选择，继续保持目录用途；新增的可选 initialDirectory 和操作槽仅用于保留网络对象引用和已有本机授权。

最终验证：专项日志 `/tmp/copy-resource-interaction.log` 中 UI/导航 11 项及核心状态/发现/设备路径 37 项通过。最终全量命令使用前述公共参数及 `--continue`，执行 `:app:shared:check :app:shared:compileAndroidMain :app:shared:compileKotlinJs :app:shared:compileKotlinWasmJs :app:desktopApp:compileKotlin :core:jvmTest`，core 选择器为 CopyDestination*、CopyBatchAdmissionTest、CopyTargetReservationsTest、CopyValidationPersistenceJvmTest、NativeShareCopyPolicyTest、DeviceSessionPermissionTransportJvmTest、DeviceFileServiceTest、DevicePathServiceTest、FilePasteOperationPlannerTest、AppNavigatorTest。日志 `/tmp/copy-resource-required-check.log`。

- core 专项 123/123、shared 全量 JVM 434/434、JS 275/275、Wasm 275/275 通过，包含最新资源顶行的触摸和键盘批量选择、真实 Dialog 取消/追加与提交来源页面、局部失败重试及六尺寸亮暗截图。
- JVM/桌面、Android、JS、Wasm 共享代码编译通过。macOS `:app:shared:compileKotlinIosSimulatorArm64` 通过，日志 `/tmp/copy-resource-final-ios.log`；Linux 与 macOS 的 9 个生产源码/资源文件 SHA256 一致，旧目录路由文件均已删除。
- 完整 shared:check 仍失败：Android Host 的 272 项中 42 项失败，仍为 38 项 Build.FINGERPRINT 空值、2 项缩略图结果为空、2 项缩略图协程超时。未在干净基线复测，不将完整检查称为通过，也不将环境归因视作基线证据。
- 临时 Xvfb :2 的 PID 1895864 已在 finally 中退出；本轮 driver 1895639、wrapper 1895868、daemon 1895909 均已确认退出。macOS 构建正常退出，没有启动或替换生产应用实例。
- 教程两语 frontmatter、各 20 张图片、本地链接、4 张共用 PNG 与文档索引检查通过，未执行站点完整构建。截图取自最新 Compose 测试，目录选择图为复用的现有 Dialog。

本轮测试中的中间失败分别来自跨模块 nullable 属性的 smart cast、测试对合并语义树和完整容量文本的错误匹配，以及目录面包屑主动缩略了较长临时目录名。已读取实际语义树并修正断言，最终全量 JVM 包含这些用例且全部通过；未通过改生产行为迎合测试。

未做 Redmi 真机传输、Android/iOS 真机、Windows 构建或 iOS 链接/签名。容量未知不禁用复制，但这不是实际可写或空间充足的保证；真实写入继续由现有任务和设备权限检查处理。

## 精简说明、目录多选与位置移除

本轮删除主体来源说明和手动刷新按钮/请求回调，来源仍通过顶栏数量按钮查看；初始发现及失败连接的局部重试保留。复制目录 Dialog 的多选回调仅用于此流程，原有四处单目录调用继续使用原回调；全部目录先 resolveDirectory，再 selectAll，成功后才更新追加列表和移除记录。

位置行新增左侧删除图标，按“位置内容、删除、Checkbox”排列。默认和追加位置均可移除；删除只更新草稿与路由内移除记录，保持物理目录和已提交任务不变。默认路径不会被后续渲染恢复，卡片和添加按钮仍可用。既有 resolveFileSelectorConfirmSelection 已支持确认当前目录及保留对象引用，直接复用其行为进行恢复。

专项包含批量追加多个目录、其中一项在确认前失效时零追加、旧调用维持单选、按钮位置、移除不误触选择、不删除磁盘目录、默认移除/取消/重新添加，以及已提交位置不可移除。目录导航夹具原先取消了整个 FileState.mainScope，导致默认发现无法运行；现仅取消启动子任务，并在 finally 取消根 scope。没有通过新增生产兜底满足该测试。

最终专项 `/tmp/copy-batch-verified-ui.log`：CopyDestinationUiTest 10 项与 CopyDestinationNavigationTest 6 项全部通过，覆盖批量追加、其中一项失效时零追加、单选兼容、按钮位置、移除不误触选择/不删磁盘目录、已提交位置锁定，以及默认位置移除后不重现、取消不恢复、显式添加可恢复。

最终命令沿用普通版、JDK 17、`--no-daemon --max-workers=2` 及 `--continue`，执行 `:app:shared:check :app:shared:compileAndroidMain :app:shared:compileKotlinJs :app:shared:compileKotlinWasmJs :app:desktopApp:compileKotlin :core:jvmTest`；core 的选择器沿用上一阶段十组专项。日志 `/tmp/copy-batch-required-check.log`。

- core 123/123、shared 全量 JVM 439/439、JS 275/275、Wasm 275/275 通过；JVM/桌面、Android、JS、Wasm 共享代码编译通过。
- 完整 shared:check 仍因 Android Host 272 项中的 42 项失败而失败：38 项 Build.FINGERPRINT 空值、2 项缩略图结果为空、2 项缩略图协程超时。未在干净基线复测，不将其称为完整检查通过或已证明无关的基线失败。
- macOS iOS Simulator arm64 共享编译通过，日志 `/tmp/copy-batch-final-ios.log`；六个修改的生产源码/资源文件 SHA256 与 Linux 一致，未执行链接或签名。
- wrapper 1915068、daemon 1915110、driver 1914839、临时 Xvfb 1915064 均已确认退出；macOS 构建正常退出。未替换现有生产应用进程。
- 双语教程 frontmatter、图片、本地链接和差异检查通过；页面、目录多选与来源清单截图已更新。纯教程未执行站点完整构建。

未做 Redmi/Android/iOS 真机验收或 Windows 构建。目录只从草稿移除；已提交任务仍由后台拥有，不把草稿移除当作取消任务。

## 设备管理卡片样式与待复制清单编辑

本轮基于 Linux 工作树提交 `0779d27c`。卡片改为设备管理页同款样式并移除剩余空间；待复制清单增加添加和逐项移除，类型图标外不显示“文件/文件夹”。添加使用现有文件选择器，可选择当前捕获的可读端点，支持文件/目录多选、位置去重及原子追加。移除只改请求草稿，不删除源文件；清空后保留添加入口并禁用复制。

来源增删通过请求级 Mutex 同步，提交冻结来源；零受理失败后恢复编辑，已有任一目标受理后保持锁定。新来源捕获准确端点与对象引用，校验自复制及连接身份，保留临时资源租约；编辑清理旧校验和未提交计划缓存。待复制清单编辑不影响其他请求或目标选择。

发布边界按 git-release-guard 检查：当前本地完整仓库存在发布工作流 `build-release.yml` 的 v* tag 约定，v1.0.0（a913fd45）和 v1.0.1（acbdb206）均没有 CopyDestinationState/FileCopyDestinationController 文件。新增来源接口不删除旧调用，也不更改数据库、Task 或校验清单 schemaVersion=1。远端 tag 查询分别因 SSH 公钥拒绝及 HTTPS 无可用认证失败，不能确认远端发布历史完整。

| 变更对象 | 已有发布证据 | 兼容 | 数据迁移 | 版本 |
| --- | --- | --- | --- | --- |
| 复制草稿来源增删 | 本地 v1.0.0/v1.0.1 无此接口，远端历史未完整复核 | 保留原来源 getter 和调用，仅显式增删时更新草稿 | 持久化格式未变，无迁移 | 本轮开发不发布、不修改版本；正式发布版本需求未在本轮决定 |

验证在上述 Linux 与 macOS 工作树执行，Linux 基于 `0779d27c` 加本轮修改；macOS 保留其原有未提交工作副本，仅同步本轮 8 个生产源码/资源文件。两端这 8 个文件的 SHA256 最终一致。

- Linux 专项 `:core:jvmTest` 62/62 通过，选择器为 `CopyDestination*`、`CopyBatchAdmissionTest`、`CopyValidationPersistenceJvmTest`、`NativeShareCopyPolicyTest`。覆盖新增来源、原子失败、别名/位置去重、临时资源租约、移除不删物理文件、自复制拒绝、连接身份、预检失败后编辑、受理/取消/部分受理锁定。日志 `/tmp/copy-source-focused.log`。
- 最终 `:app:shared:jvmTest` 全量 442/442 通过，其中 CopyDestinationUiTest 12 项、CopyDestinationNavigationTest 7 项。通过真实文件选择器批量加入文件和目录，移除后实际复制只包含剩余来源；确认前文件失效时整批不变，错误在清单内可见。六尺寸（360×800、640×360、720×900、1024×768、1366×900、1600×900）、亮暗主题与 1.4 倍字体的交互和截图断言通过。日志 `/tmp/copy-source-finalui.log`。
- 同次最终命令包含 `:app:shared:compileAndroidMain :app:shared:compileKotlinJs :app:shared:compileKotlinWasmJs :app:desktopApp:compileKotlin`，均通过。参数沿用 `--no-daemon --max-workers=2 -PincludeProMain=false -Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs="-Xmx4096m -Dfile.encoding=UTF-8"`；Linux 使用 JDK 17、Android SDK、临时 Xvfb 与 `CHROME_BIN=/home/webb/.local/bin/google-chrome`。
- 实际执行 `:app:shared:check` 并用 `--continue` 收集后续结果：JS 浏览器 275/275、Wasm 浏览器 275/275 通过。完整检查因 Android Host 272 项中 42 项失败而失败，分别为 38 项 Build.FINGERPRINT 为空、2 项缩略图结果为空、2 项缩略图协程超时。未在干净基线复测，不声称完整检查通过或已证明这些失败与本轮无关。日志 `/tmp/copy-source-required.log`。
- macOS 使用 Corretto 17.0.21 与既有 PODS_ROOT，最终 `:app:shared:compileKotlinIosSimulatorArm64` 通过，日志 `/tmp/copy-source-ios-final.log`。共享编译不包含 Xcode 链接、签名或真机操作。
- 最终测试的三张页面/来源清单/目录选择 PNG 已同步双语教程；frontmatter、图片、本地链接、字符串资源及差异检查通过。按文档子仓库的纯教程规则，未安装站点依赖或重复完整站点构建。
- 本轮各次 driver 跟踪的构建子进程均退出：最终 wrapper 2000255、daemon 2000303、Xvfb 2000251、driver 2000022，以及完整检查和专项的对应进程均已确认不存在；macOS 最终 daemon 91695 与此前 wrapper 90040 已退出。未更新现有生产应用进程。

未做 Windows 构建、Android/iOS 真机复制、跨物理设备传输或 iOS 链接/签名。移除只影响当前复制草稿；已有任务受理后来源保持锁定。

## 紧凑卡片、独立按钮与实时资源状态

本轮基于客户端 `2822c6d4`、教程 `01b1c7d`。按新反馈取消设备管理同款卡片的连接底色和图标底板；网格四周和卡片间距收紧为 8 dp，卡片内部间距 8 dp，底栏水平 12 dp、垂直 8 dp。头部及路径内容不处理点击或 hover，复选框、加号和删除按钮分别交互并保留 48 dp 触摸区域和语义标签。无剩余空间及重复类型文字。

刷新根因是请求建立时仅调用一次 discovery.refresh。现由发现器的请求子作用域订阅设备及 host、分享 Session、网络配置变化，使用已有有界并发、刷新代次和取消机制更新资源。页面过滤已移除且未选的缓存位置；已选失效位置保留原因、禁用提交且可取消，原任务与来源的准确连接身份不改变。请求关闭时取消订阅。

验证在 Linux 工作树 `2822c6d4` 加本轮修改执行，macOS 仅同步本轮 3 个生产文件并核对 SHA256；本地原有改动保留。

- core JVM 专项 63/63 通过，包含 CopyDestination*、CopyBatchAdmissionTest、CopyValidationPersistenceJvmTest、NativeShareCopyPolicyTest；新增真实状态列表的设备增删/改名、网络增删与关闭后停止观察回归。
- shared 全量 JVM 444/444 通过，其中 UI 13 项、导航 8 项。真实页面验证设备消失后保留已选失效项、取消后移除缓存卡片、新设备自动出现再移除；标题区域无点击动作且鼠标移入截图逐像素不变，复选框鼠标/触摸/键盘与目录追加后的真实复制继续通过。六尺寸、亮暗、大字体截图通过并更新三张教程 PNG。
- 按 UI 目录要求执行 `:app:shared:check`，并带 `--continue` 执行 Android、JS、Wasm 与 desktop 编译及 core 专项。普通版使用 `--no-daemon --max-workers=2 -PincludeProMain=false -Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs="-Xmx4096m -Dfile.encoding=UTF-8"`，JDK17、Android SDK、CHROME_BIN 和临时 Xvfb。日志 `/tmp/copy-compact-required.log`。
- JS、Wasm 浏览器各 275/275 通过；Android、JS、Wasm 与 desktop 编译通过。完整检查因 Android Host 272 项中 42 项失败而失败（38 项 Build.FINGERPRINT 空值、2 项缩略图空结果、2 项协程超时）。未在干净基线复测，不声称完整检查通过或已证明这些失败与本轮无关。
- macOS `:app:shared:compileKotlinIosSimulatorArm64` 通过，日志 `/tmp/copy-compact-ios.log`，保留既有未提交工作副本；3 个修改的生产文件与 Linux SHA256 相同。未执行 Xcode 链接、签名或真机操作。
- 双语 frontmatter、本地链接、图片引用、差异及 OpenSpec 严格校验通过。纯教程遵循文档指南，未安装依赖或执行站点完整构建。
- 本轮最终 driver 2038007、wrapper 2038239、Xvfb 2038233 及跟踪子进程 [2038279] 已退出；之前专项与 macOS 构建子进程也已确认退出。首轮专项只修复测试导入同名冲突，次轮补齐旧行点击断言到独立 Checkbox 的迁移，没有为测试改变生产行为。

未做 Android/iOS 真机、跨物理设备传输或 Windows 构建。现有运行应用需重新加载代码后使用新版页面。

## 卡片内部留白补充

按反馈将资源卡片内部四周 padding 从 8 dp 增加为 16 dp，页面网格四周和卡片之间仍为 8 dp，条目间距仍为 8 dp。按钮交互与实时资源订阅保持原行为。

在 Linux 工作树 `d5338401` 加本轮修改执行 `:app:shared:check --continue`，沿用普通版、JDK17、`--no-daemon --max-workers=2` 与临时 Xvfb；共享 JVM 444/444、JS 275/275、Wasm 275/275 通过，包括六尺寸亮暗、大字体及原有交互回归。完整 check 仍因 Android Host 272 项中 42 项失败而失败，未在干净基线复测或声称完整检查通过。日志 `/tmp/copy-padding-required.log`。最终 wrapper 2052882、Xvfb 2052878、driver 2052652 及跟踪子进程已退出。

macOS 同步后 `:app:shared:compileKotlinIosSimulatorArm64` 通过，日志 `/tmp/copy-padding-ios.log`；本次子进程已退出。教程共用的页面、来源清单和目录选择三张截图已更新，差异检查通过。未重复 core 专项、桌面入口编译、真机或 Windows 验收；本轮只修改共享界面的一处 padding，不改业务逻辑。


## 追加反馈：顶栏间距与复制 EFAB

基于客户端 `638cd946`、教程 `7e740f05`，去掉 AppBar 到首张卡片的额外顶部间距，保留内部 16 dp、左右与卡片间 8 dp。底部固定栏替换为右下角 ExtendedFloatingActionButton，显示“复制 (N)”及复制图标；忙碌时显示进度，无选择、空来源或不可用目标时保留禁用外观、语义和点击守卫。列表复用 88 dp 的 GridListFabPadding，最后位置可以滚动到按钮上方。复制路径 Dialog 移除“选择其他本机目录”，清理专用 Dialog、未用字符串及其旧测试；保留平台授权能力、其他路径选择调用与来源增删后的真实复制回归。

Linux 在普通版、JDK17、临时 Xvfb 下执行 `:app:shared:check --continue`，使用 `--no-daemon --max-workers=2 -PincludeProMain=false -Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs="-Xmx4096m -Dfile.encoding=UTF-8"`。共享 JVM 443/443、JS 275/275、Wasm 275/275 通过；复制页 UI 13 项、导航 7 项通过，包括 EFAB 禁用点击、零顶部边距、目录多选、实时设备状态和来源编辑后的实际复制；删除的 1 项为已移除授权位置 Dialog 的专用测试。六尺寸亮暗与大字体截图重新生成，人工查看手机、矮窗口和路径 Dialog，三张教程共用 PNG 已同步。日志 `/tmp/copy-efab-required.log`。

完整 check 因 Android Host 272 项中 42 项失败而失败，未在干净基线复测，不声称完整检查通过或已证明失败无关。macOS 同步 3 个本轮生产文件、删除专用 Dialog 后，`:app:shared:compileKotlinIosSimulatorArm64` 通过，日志 `/tmp/copy-efab-ios.log`；源码 SHA256 与 Linux 一致。macOS 保留原有工作副本变更，未执行 Xcode 链接、签名或真机操作。

本次 Linux driver 2082042、wrapper 2082271、Xvfb 2082267 及跟踪子进程已退出，macOS wrapper 13610 及跟踪子进程已退出。双语教程 frontmatter、本地链接、图片引用、差异及 OpenSpec 严格检查完成。未重复 core 专项、桌面启动、Windows 或真机验收；纯教程不运行站点完整构建。远端新连接曾出现关闭/握手超时，已使用任务专用 SSH 复用连接完成验证与同步。


## 归档与分支收尾

2026-11-10，33/33 任务完成后将增量规范同步到 `openspec/specs/copy-destination-selection/spec.md` 与 `openspec/specs/unified-storage/multi-storage/spec.md`；后者保留原有部分成功与按目标重试要求及既有 Purpose。两份主规范通过严格校验。变更归档至 `openspec/changes/archive/2026-11-10-add-copy-destination-page/`，文档索引同步更新；实现及本次归档收尾提交在本地 `develop`。

本轮只修改规范、归档路径和文档，复用上一轮 JVM 443/443、JS 275/275、Wasm 275/275 及共享 iOS 编译结果，不重复启动构建。完整 shared check 的 42 项 Android Host 失败仍保留为检查限制。远端主开发机清理范围限定为本任务两个工作树、对应任务分支及任务临时文件，验证证据先保存至本地；其他项目、其他工作树和原有未提交内容不在清理范围。

全仓主规范校验 98/98 通过；本次归档项的任务校验通过。全仓归档检查仍有 6 个其他历史归档含未完成任务，本轮没有修改这些归档；未将全仓归档检查记为通过。
