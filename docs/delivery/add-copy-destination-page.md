# 复制目标页交付与验证记录

日期：2026-11-10。变更：`add-copy-destination-page`。本记录对应用户要求的 Material 3 瀑布网格与来源文件清单，并保留旧设备复制兼容修复。

## 交付行为

文件单项和批量菜单的复制箭头进入当前窗口的“复制到”页面。每个本机、设备和网络资源显示一张默认目录卡片，勾选后点击“复制”。本机为用户主目录，设备为现有接口返回的首个授权默认目录，网络为配置的逻辑根。通过“添加目录”菜单选择资源，进入目录子页追加更多位置；平台本机目录授权仍可使用。

页面使用现有 Material 3 顶栏、Surface、类型图标、Checkbox、DropdownMenu 和 Button，选中卡片使用 secondaryContainer，普通卡片使用 surfaceContainerLow。Compose 自适应瀑布网格以 280 dp 为最小列宽，间距 16 dp、左右边距 24 dp；宽屏使用完整可用宽度，卡片按名称、路径和状态自然调整高度。底部固定数量与主操作，矮窗口内容滚动。顶栏文件图标带来源数量，使用与分享页一致的 BottomSheet 查看本次来源名称、路径、类型及已知大小；不读取或修改全局分享列表，关闭保留目标选择。没有搜索、类型筛选、折叠、已选侧栏或独立复制窗口，相关宿主、窗口导航、边界辅助及 fork API 已删除。

分享只作为可读来源，目标列表不展示分享；不增加容量功能或专门容量探测。每个资源独立加载和重试，失效选择可取消；缺少可选写权限预检的旧设备仍可使用已有复制协议，不以此禁用目标或要求更新手机。

整批预检、来源版本、准确连接与对象引用、自复制和父子冲突、幂等及部分受理、位置预留、后台任务租约、暂停、取消、失败重试、持久化恢复和任务产物清理保留。受理成功反馈“已提交”，不是“已复制完成”。

## 工作副本

- Linux：`fedora`，x86_64；`/home/webb/FolderSpanProjects/worktrees/add-copy-destination-page`，分支 `feat/add-copy-destination-page`；本轮基于 `1619ea51`。
- macOS：`Mac.lan`，Darwin arm64；`/Users/webb/FolderSpanProjects/worktrees/add-copy-destination-page`；编译前同步本次源码。
- 文档：Linux `/home/webb/FolderSpanProjects/worktrees/add-copy-destination-page-docs`，分支 `docs/add-copy-destination-page`；本轮基于 `34dedcd2`。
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
