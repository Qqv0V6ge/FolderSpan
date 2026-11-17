# App Store 发布准备

更新日期：2026-11-17。本文记录代码、构建和外部配置的实际边界；生成安装包不代表已提交审核或已上线。

## 欢迎页与基础功能

欢迎页允许不勾选软件协议直接选择“仅使用本地功能”，记住选择并开放本地文件管理和基础设置；外部目录仍按需取得系统授权。功能介绍逐项标明可直接使用或同意协议后解锁。链接分享、设备连接、远程存储、同步与 MCP 在主动同意前不启动，对应入口和远程任务继续操作均检查许可。系统权限和账号在线服务协议分别确认。

撤回软件同意仍确认后退出，保留本机文件和配置；重开可直接使用本地功能。Web 基础文件操作继续通过已登录的执行设备完成，欢迎页明确说明文件内容和指令会通过现有连接传输。

上述行为需通过回归测试和目标设备验证；不据此认定 App Store 已审核通过。

## Apple 必需理由 API

iOS 主 App 和分享扩展分别包含隐私清单；iOS 最低版本与 CocoaPods 均为 17.0。主 App 的磁盘容量用于本机展示及本机写入检查。iOS 与 macOS 的远程根目录响应将容量字段归零，远程传输预检不读取或返回本机可用容量；文件路径、权限与普通传输能力保留。

主 App 使用的理由包含文件时间戳 `C617.1` / `3B52.1`、启动时间 `35F9.1`、应用自身偏好 `CA92.1`、磁盘空间 `85F4.1` / `E174.1`。iOS 分享扩展的共享偏好另声明 `1C8F.1`。这些理由不等同于 App Store Connect 的个人数据收集声明，后者仍需与生产处理事实对应。

## 独立 Mac App Store 分发

`-PmacAppStore=true` 启用独立分发配置，Bundle ID 为 `com.folderspan.FolderSpan`，最低 macOS 12.0，默认营销版本 1.0、构建 2。当前 iOS 和 macOS 商店提审使用普通版（`no-pro`），下方命令按普通版打包。普通 DMG / PKG 的分发 ID 和安装器不受此开关影响。

应用使用系统 `NSOpenPanel` 获取用户选择的目录，并创建应用范围的安全书签。书签仅写入本机应用私有目录下的 `mac-folder-access.json`（0600、原子替换），不进入同步设置或 API；整个应用私有目录受远程文件接口的敏感路径规则保护。启动时先完成待执行的本机清理，再恢复书签。恢复失败不删除原书签，也不将该路径作为已授权目录。清除“偏好与账号”会一并清除书签。

本机库从 JVM 运行依赖中按当前架构提取，随应用包签名。JNA、Skiko、SQLite、托盘和通知库使用包内搜索路径。WebRTC 0.20.0 和 Zstandard 0.4.0 的原始加载器会运行时解包代码，独立商店包仅替换两个加载入口，直接读取包内对应库；其他类、资源、许可证保持原样。准备脚本检查原始 JAR 的固定 SHA-256，依赖变化时中止，必须重新核对入口和验证真实运行，不能直接放宽校验。普通发行继续使用上游原始加载器。

`finalizeMacAppStoreImage` 将 Mac 隐私清单放入主应用 `Contents/Resources`，重新封装主应用签名并验证嵌套签名。`packagePkg` 使用此最终应用镜像。

### 签名准备与命令

团队为 `TG28DN3J2L`。需要 Mac App Distribution 与 Mac Installer Distribution 两张证书及各自私钥；主应用、运行时分别使用 Mac App Store 描述文件。运行时 App ID 为 `com.oracle.java.com.folderspan.FolderSpan`。

主描述文件输入必须命名为 `embedded.provisionprofile`；运行时建议命名为 `runtime.provisionprofile`。`jpackage` 会保留主输入文件名，使用其他名称会让签名器将其识别为未签名的嵌套代码。

```bash
./gradlew --no-daemon :app:desktopApp:packagePkg \
  -PincludeProMain=false \
  -PmacAppStore=true \
  -Pcompose.desktop.java.home=/path/to/jdk21/Contents/Home \
  -Pcompose.desktop.mac.sign=true \
  '-Pcompose.desktop.mac.signing.identity=li weibiao (TG28DN3J2L)' \
  -PmacAppStoreProvisioningProfile=/private/path/embedded.provisionprofile \
  -PmacAppStoreRuntimeProvisioningProfile=/private/path/runtime.provisionprofile
```

签名凭据不提交 Git。构建目录为 `app/desktopApp/build/compose/appstore/`；最终应用镜像为 `store-ready/FolderSpan.app`。上传前检查应用版本、两个描述文件、主程序/运行时/本机库签名、PKG 安装器签名及真实沙盒运行。不得把本地临时签名镜像当作可上传的商店分发包。

## 本次验证与上线边界

- iOS 1.0 构建 2 已归档并导出，主 App 和分享扩展的签名、团队、版本、商店描述文件及包内隐私清单验证通过；未上传。
- Mac 签名 PKG 已生成，解包后主应用、运行时、两个描述文件及隐私清单均验证通过。两个分发证书和两份描述文件有效期至 2027 年 11 月。
- Mac 文件夹书签持久化、移动后恢复、离线保留和取消操作有隔离测试。临时签名的测试副本已在真实 App Sandbox 中加载 9 个包内本机库，验证未授权目录拒绝、系统选择后的目录读写，以及进程重启后恢复书签。测试副本不分发；正式分发包仍需经 Apple 处理后的 TestFlight 验证，不能把本机临时签名测试视作 TestFlight 验收。
- App Store Connect 的中英文文案、两平台共 32 张截图及审核信息已保存。生产政策、隐私声明发布及中国大陆适用的 App 备案仍需实际核实；不能编造备案号、保存期限、供应商合同或已启用的生产能力。
- 补查 Mac 的 Web 管理桥接：宿主信息中的根目录容量同样隐藏，`/files/space` 返回未知值 `-1`，不读取容量，避免浏览器将其误当作磁盘已满。新隐私回归与既有桥接流程共 9 项测试通过。
- 已执行 `:app:shared:check`。iOS 模拟器 324 项、桌面 JVM 529 项、JS 浏览器 325 项和 Wasm 浏览器 325 项测试通过；Android 主机测试 322 项中 56 项失败，导致聚合 `allTests` / `check` 未通过。多数 Compose 失败发生于测试环境读取空的 `android.os.Build.FINGERPRINT`，另有缩略图断言及协程未完成错误。不得将本次全量检查报告为通过；Android 测试环境需另行修复，本次未跳过或删除这些测试。
- 政策站 `npm run typecheck` 与中英文生产构建通过，4 个法律页面的主体、联系方式及路由核验通过；页面仍是草稿，未部署发布。

参考：[Apple 必需理由 API](https://developer.apple.com/documentation/bundleresources/describing-use-of-required-reason-api)、[安全书签](https://developer.apple.com/documentation/foundation/nsurl/urlbyresolvingbookmarkdata:options:relativetourl:bookmarkdataisstale:error:)和 [Compose macOS 签名说明](https://github.com/JetBrains/compose-multiplatform/tree/master/tutorials/Signing_and_notarization_on_macOS)。
