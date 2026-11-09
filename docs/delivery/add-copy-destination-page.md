# 复制目标页交付与验证记录

日期：2026-11-10。变更：`add-copy-destination-page`。

## 工作副本与范围

- Linux 主开发机：`fedora`，x86_64；客户端位于 `/home/webb/FolderSpanProjects/worktrees/add-copy-destination-page`，分支 `feat/add-copy-destination-page`，基于 `a0e2199da886dbd930fbca06563e2bc81de9f615`。
- macOS 编译机：`Mac.lan`，Darwin arm64；隔离副本位于 `/Users/webb/FolderSpanProjects/worktrees/add-copy-destination-page`，基于同一提交，编译前同步本次源码。
- 中英文教程：Linux 的 `/home/webb/FolderSpanProjects/worktrees/add-copy-destination-page-docs`，分支 `docs/add-copy-destination-page`，基于 `ff7682a`。
- 未覆盖各设备原仓库的已有改动；未合并、推送或归档本变更。

经用户确认，原生 Share 保持只读，仍可作为来源，不能作为写入目标；链接分享沿用已有行为。删除要求两台不同缩放真实显示器及拔插的任务 5.5，多窗口、DPI 更新与可见边界恢复功能保留并自动化验证。

## 实现结果

单项和批量菜单的复制箭头打开独立页面；复制文字沿用原流程。页面支持本机、设备、网络目录多选，显示原生分享只读原因，提供搜索、组合类型筛选、折叠、已选摘要、独立目录子页和平台目录授权入口，不提供容量展示或专用容量探测。

每个请求捕获自己的来源、连接与目标身份。整批通过来源版本、授权、目录、重复位置、自复制和冲突计划校验后才受理。任务进入现有普通复制队列，保留独立暂停、取消、失败重试及产物清理；部分登记失败只补交未受理目标，不创建同步计划。临时来源租约由任务持有，关闭页面不提前释放。

桌面辅助窗口使用各自的草稿、导航栈、窗口状态与 DPI 订阅，共享业务运行时。主窗口隐藏前释放其未提交草稿；仍有辅助窗口时保持进程运行。辅助窗口关闭只释放自身草稿；明确退出沿用既有运行时停止策略。服务、托盘和主文件页拖放仍只在主宿主安装。

## 自动化与编译结果

所有 Gradle 命令均带 `--no-daemon`，使用普通版 `-PincludeProMain=false`、`--max-workers=2`、进程内 Kotlin 编译及 4 GiB Gradle 堆。构建前检查 CPU、内存和磁盘余量。最终构建结束后，检查 Linux 与 macOS 工作树，均未遗留本次启动的构建、应用或浏览器进程。

| 验证 | 结果与证据 |
| --- | --- |
| 较宽范围 JVM 回归 | core 143、shared 14、desktop 3 项通过；包含状态、权限、受理、路由、菜单、UI、混合复制及窗口边界。日志 `/tmp/copy-destination-final-jvm-check.log`。 |
| 最终恢复与生命周期回归 | core 23 项通过：Local 9、Mixed 12、持久化 2；明确执行同运行时地址恢复和取消后禁止重建恢复清单用例。shared 11 项通过：菜单 3、导航 3、UI 5。日志 `/tmp/copy-destination-release-jvm.log`。 |
| 浏览器状态 | Chrome 156.0.8078.47，core JS 的状态 16、受理 5、目标预留 3、分享权限 3，共 27 项通过。日志 `/tmp/copy-destination-final-platform-check.log`。 |
| shared 浏览器回归 | JS 275/275、Wasm 275/275 通过，见 `app/shared/build/test-results/jsBrowserTest` 和 `wasmJsBrowserTest`。使用 `CHROME_BIN=/home/webb/.local/bin/google-chrome`。 |
| Desktop/JVM、Android、JS、Wasm | 普通版共享与桌面目标编译通过；最终命令和日志见下方。 |
| iOS | macOS 上 `:app:shared:compileKotlinIosSimulatorArm64` 通过；最终日志 `/tmp/copy-destination-ios-release-check.log`。这是共享源码编译，未做 Xcode 链接、签名或真机验收。 |
| DPI 与窗口边界 | 既有 DPI 相关 32 项及新增边界恢复 3 项通过；覆盖邻接显示区域、屏幕移除、越界恢复及状态独立。 |
| 文档 | 两种语言、frontmatter、本地链接、三张共用 PNG 引用及文件存在性专项检查通过，`git diff --check` 通过。截图来自真实 Compose 组件测试。 |

最终 JVM 命令在 Linux 客户端工作树执行：

```bash
JAVA_HOME=/home/webb/.jdks/corretto-17.0.20.1 \
ANDROID_HOME=/home/webb/Android/Sdk \
./gradlew --no-daemon --max-workers=2 -PincludeProMain=false \
  -Pkotlin.compiler.execution.strategy=in-process \
  -Dorg.gradle.jvmargs="-Xmx4096m -Dfile.encoding=UTF-8" \
  :core:jvmTest \
  --tests com.folderspan.ui.state.file.CopyDestinationLocalJvmTest \
  --tests com.folderspan.ui.state.file.CopyDestinationMixedJvmTest \
  --tests com.folderspan.ui.state.main.CopyValidationPersistenceJvmTest \
  :app:shared:jvmTest \
  --tests com.folderspan.ui.screen.file.CopyDestinationNavigationTest \
  --tests com.folderspan.ui.screen.file.CopyDestinationUiTest \
  --tests com.folderspan.ui.components.file.FileMenuTest
```

最终 Linux 编译使用相同环境与 Gradle 公共参数，任务为：

```text
:app:shared:compileAndroidMain
:app:shared:compileKotlinJs
:app:shared:compileKotlinWasmJs
:app:desktopApp:compileKotlin
```

日志：`/tmp/copy-destination-release-platforms.log`。macOS 使用 Corretto 17.0.21、`ANDROID_HOME=/Users/webb/Library/Android/sdk`，并指定 `PODS_ROOT=/Users/webb/FolderSpanProjects/FolderSpan/app/iosApp/Pods`，复用已存在的 WebRTC 构建依赖。

## 场景与回归边界

- `CopyDestinationStateTest`、`CopyDestinationDiscoveryTest`：别名/对象身份去重、父子冲突、筛选后保留选择、独立请求、局部超时重试和旧结果丢弃。
- `CopyBatchAdmissionTest`、`CopyTargetReservationsTest`：整批预检、双击幂等、部分登记补交、跨窗口目标冲突。
- `NativeShareCopyPolicyTest`、`DeviceFileServiceTest`、`FileSelectorShareDataSourceTest`：分享只读、授权根与只读写权限查询，不借底层 Device 客户端扩大 Share 授权。
- `CopyDestinationLocalJvmTest`：真实本机文件、空文件和目录向两个目标复制；临时来源租约、冲突取消、路径别名自复制防护、两个窗口并发以及运行时变化。
- `CopyDestinationMixedJvmTest`：真实本机磁盘、真实 DeviceFileService 与环回 SFTP 服务混合链路；分享只读来源、失联/撤权整批拒绝、写入失败、其他目标独立成功、关闭后暂停/恢复/重试、取消单个目标、源内容改变及重启恢复校验。这里的 Device 客户端在测试进程内调用真实服务，不等于第二台物理设备的 Session 网络端到端验收。
- `CopyDestinationNavigationTest`、`CopyDestinationUiTest`、`FileMenuTest`：单项/批量入口、未提交返回不创建任务、目录往返恢复筛选/滚动/选择、更多位置授权取消/拒绝/成功、鼠标/触摸/键盘、六尺寸、长标签、大字体、亮暗与分隔区域。
- 既有普通复制规划、同步推荐/目录选择和网络内容加密相关专项已运行；新入口复用普通任务管线，没有接入 SyncState 创建计划。
- 桌面主/辅助窗口关闭分支、托盘与服务安装位置经源码核对；未执行完整生产 App 的真实 OS 多窗口手工验收。浏览器草稿隔离由独立请求状态及浏览器状态测试验证，未用两个真实标签页运行完整应用。

## 检查失败与未验证项

完整 `:app:shared:check` 已实际执行，但**没有通过**。日志 `/tmp/copy-destination-required-check.log`：Android Host 共 272 项，42 项失败，其中 38 项因测试环境 `Build.FINGERPRINT == null` 报错，2 项缩略图结果为空，2 项缩略图协程超时；shared 的 JS/Wasm 浏览器测试均通过。未在干净基线重跑这些 Android Host 用例，不能把它们认定为已实证的基线失败，也不能把整个 check 写成通过。本次不修改这些既有测试的运行基础设施。

文档工作树尝试 `npm run check:i18n`，因未安装 `cheerio` 等依赖且缺少构建产物而未运行成功。按文档仓库指南，纯 Markdown/翻译/图片变更只做专项内容、链接与图片检查，未安装依赖或执行完整站点构建。

未验证 Windows 构建、Android/iOS 真机、跨物理 Device Session 传输、完整生产应用的双标签页/OS 多窗口交互。真实双屏拔插验收已按用户指示从本次任务删除。

## 持久化兼容与降级

已有发布 tag `v1.0.1` 包含任务恢复存储。本次不更改原有任务记录和数据库格式，为新批次增加独立版本 1 私有恢复清单，存储准确来源、版本校验与端点授权证明。连接配置和令牌只保存使用既有数据加密密钥生成的 HMAC 证明，不在清单中保存明文凭据。

恢复时重新校验运行时地址、连接配置、读取/写入授权及源内容。清单缺失、损坏、版本不支持、连接身份或源内容变化时明确失败，不按显示名称寻找替代连接。取消任务后禁止迟到写入重建清单。原生分享会话失效后不能把旧授权转交给新会话。

降级前应完成或取消本版本新增的复制批次；旧版无法提供这些新批次的来源和端点恢复校验。旧任务未携带新批次标记时仍走原有路径。新增 Device 目录写入能力查询属于可选 RPC，旧端不支持时新页面明确禁选，普通复制流程保持既有行为。
