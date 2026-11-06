# 验证记录

## 当前实现范围

按用户补充要求，仅新增批量入口，各目标复用原有单设备提交。撤回核心授权动态刷新及其额外测试；`DeviceState`、`DeviceSharePathScope` 和原有核心测试与变更前一致。批量层不提前写入 WAITING，也不额外限制 SENDING，状态继续由原有发送流程更新。

单个分享与批量提交共用同一函数；已连接设备只按原有方式更新分享配置。以下历史验证不代表本次范围收敛后的复测结果，当前复测结果另记。

## BottomSheet 界面复测

- 按用户要求移除新增的面板颜色覆盖、列表选中背景和发送按钮图标，改用 Material 3 Widget 默认外观，仅保留排版。`./gradlew --no-daemon :app:shared:jvmTest --tests '*DeviceShareSelectionTest'` 的 3 项界面测试通过，已查看更新后的窄屏与矮窗口截图。
- 批量入口现打开 Material 3 BottomSheet：面板内选择设备，底部固定全选和发送操作，页面设备列表保持单设备点击。需要确认文件时切换到原有文件面板，取消后恢复设备选择面板。
- `./gradlew --no-daemon :app:shared:jvmTest --tests '*DeviceShareSelectionTest' --tests '*DeviceShareBatchTest' --tests '*FileShareScreenStatusTextTest' --tests '*DeviceBatchSelectionTest' --tests '*OnboardingPagesTest'`：43 项全部通过。
- 实际 ModalBottomSheet 测试覆盖 360×800、720×900、1024×768、1366×900、1600×900 和 640×300，验证列表滚动后发送按钮仍可见，勾选、全选、发送及关闭均可操作。
- 截图保存为 `app/shared/build/reports/device-share-ui/bottom-sheet-<宽>x<高>.png`；已查看窄屏、宽屏和矮窗口截图，确认面板位置及操作可见性。
- 本轮仅调整共享 UI 与测试，批量提交函数和核心逻辑未改；未重跑全平台检查或真实设备传输。

## 范围收敛后的复测

- `./gradlew --no-daemon :app:shared:jvmTest --tests '*DeviceShareBatchTest' --tests '*DeviceShareSelectionTest' --tests '*FileShareScreenStatusTextTest' --tests '*DeviceBatchSelectionTest' --tests '*OnboardingPagesTest'`：43 项全部通过。
- 新增各状态下单个与批量提交的一致性测试，核对配置、请求次数和状态时机；现有界面、状态文案及引导回归通过。
- 已通过 Git 差异确认核心授权、设备状态及原有核心测试完全恢复。OpenSpec 严格校验和差异格式检查通过；构建及本次测试子进程已退出。
- 本轮未重跑 Android、JS、Wasm 和完整检查；其历史结果及已知限制保留如下。

## 历史自动化与界面

- 先前共享模块 JVM 全量测试 528 项通过，核心分享相关测试 56 项通过。
- 新增批量提交测试 5 项，覆盖文件快照、身份去重、最新状态、空输入、重复提交及独立状态；Android Host 下这 5 项也通过。
- 新增桌面 Compose 测试 3 项通过，验证复选框语义、点击和键盘切换、忙碌状态及独立取消。
- 多选区域的组件截图覆盖 360×800、720×900、1024×768、1366×900、1600×900 和 640×300。输出位于 `app/shared/build/reports/device-share-ui/`；已查看窄屏和矮窗口截图，操作可见且无溢出。
- 最终命令通过：`CHROME_BIN=/home/webb/.cache/puppeteer/chrome/linux-148.0.7778.97/chrome-linux64/chrome ./gradlew --no-daemon :app:shared:jvmTest :core:jvmTest --tests '*DeviceShare*' :app:shared:testAndroidHostTest --tests '*DeviceShareBatchTest*' :app:shared:jsBrowserTest --tests '*DeviceShareBatchTest*' :app:shared:compileAndroidMain :app:shared:compileKotlinJs :app:shared:compileKotlinWasmJs`。新增批量测试在 Android Host 和真实 Chrome 中分别 5 项通过；Android、JS、Wasm 主源码编译成功。
- OpenSpec 严格校验、文档路径索引及 `git diff --check` 通过。每次构建结束均确认本次 Gradle 和测试子进程已退出，未终止用户原有的 IDE/Gradle 进程。

## 完整检查的失败

执行 `./gradlew --no-daemon :app:shared:check :app:shared:compileAndroidMain :app:shared:compileKotlinJs :app:shared:compileKotlinWasmJs`：Android、JS 和 Wasm 主源码编译完成，完整检查失败。

- Android Host：321 项中 56 项失败；多数 UI 用例在 Compose 测试初始化时因 `android.os.Build.FINGERPRINT` 为空而失败，另有缩略图断言与协程超时。新增批量测试全部通过，未改动上述用例或对应组件。
- JS Browser：首轮未配置 Chrome 路径，未执行测试。后续使用本机已有 Chrome 显式配置 `CHROME_BIN` 后，本次批量测试全部通过。
- Wasm 测试链接：Kotlin 编译器内部错误 `Declaration redefinition happened on vTableGcTypes`；主源码编译未报告该错误。

## 未验证范围

- 截图来自独立多选区域组件测试，不代表完整页面或真实设备传输录屏。
- 未进行三台真实设备同时接受、拒绝及超时的网络实测，也未进行 iOS 编译或真机验证；当前 Linux 主机上的 iOS 测试任务被构建配置跳过。
