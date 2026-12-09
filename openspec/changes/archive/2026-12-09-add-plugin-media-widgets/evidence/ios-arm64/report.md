# iOS 27.2 ARM64 模拟器媒体验收

在专用 iPhone 17 Pro 模拟器上，完整客户端从工具箱安装了原签样例。视频和纯音频均从用户批准的单个目录播放。两者都能暂停、定位到 1000 毫秒。纯音频的增益、EQ、静音、切后台和离页均取得应用进程输出读数。删除唯一目录授权后，再选相同音频和视频都被拒绝。

## 现场证据

| 操作 | 观察结果 | 原始截图 |
| --- | --- | --- |
| 工具箱 → 插件 → 从文件安装 | 原签 SHA-256 为 `c2108fc157801096381ba31c2e9b152fd89a7a53398ea40a7926b93a41c706b8`，安装审阅显示最初未授权任何目录，安装后显示 1.0.0 已启用。 | [工具箱](evidence/iosd-09-toolbox-ready.png) · [安装审阅](evidence/iosd-15-install-review.png) · [安装完成](evidence/iosd-16-installed.png) |
| 授权选定目录 | 用户点击确认了本模拟器应用 Documents/MediaWidgetSamples 下的唯一 local 规则。视频选择器列出两个 MP4，音频选择器只列出 tone.mp3。 | [授权确认](evidence/iosd-37-grant-dialog.png) · [完整目录规则](evidence/iosd-111-scope-section.png) · [视频](evidence/iosd-41-choose-result.png) · [音频](evidence/iosd-59-audio-picker.png) |
| VideoPreview | 真实点击播放后，两帧状态分别为 100/6000、900/6000 毫秒，彩条和烧录时间码均有变化。暂停于 1417 毫秒，定位后画面与 SDK 状态均为 1000 毫秒，并呈现 WebVTT 字幕。 | [第一帧](evidence/iosd-45-video-playing.png) · [下一帧](evidence/iosd-46-video-progress.png) · [暂停](evidence/iosd-48-video-paused.png) · [定位与字幕](evidence/iosd-56-vtt-at-one-second.png) |
| AudioPlayer | 自绘控件首次点击播放，进度从 850 到 2750/6034 毫秒。暂停定位后显示 1000/6034 毫秒，停止后归零。 | [播放](evidence/iosd-65-audio-progress.png) · [进度](evidence/iosd-66-audio-later.png) · [暂停与定位](evidence/iosd-73-audio-paused-seek.png) · [停止](evidence/iosd-75-stopped.png) |
| 切后台与返回 | 循环播放超过一个样片时长后，设备回到主屏。等待三秒后，仅该应用的连续 96,256 个采样点均为零。返回插件页显示 stopped，未自动续播。初次紧贴主屏转场的两秒采样窗口仍包含声音，故未认定切换瞬间即静音。 | [循环播放](evidence/iosd-89-loop-evidence.png) · [主屏](evidence/iosd-90-springboard.png) · [返回已停止](evidence/iosd-91-no-autoplay.png) |
| 关闭插件页 | 循环播放中，焦点移出文本框后用 Escape 返回工具箱。回到工具箱后的连续 96,256 个采样点均为零。 | [离页前](evidence/iosd-107-start-close-test.png) · [返回工具箱](evidence/iosd-108-toolbox-after-playing.png) |
| 管理页撤权 | 关闭插件页后，在管理页移除唯一目录授权；回到同一原签样例，重新输入已逐字符校验的同一路径。音频和视频均显示“目录访问未获授权”，采样无输出。撤权发生在插件页已关闭后；播放中的停声另由上面两项验证。 | [移除前](evidence/iosd-111-scope-section.png) · [移除后](evidence/iosd-114-no-authorized-directories.png) · [音频拒绝](evidence/iosd-128-final-denied-audio.png) · [视频拒绝](evidence/iosd-131-final-denied-video.png) |

## 音频测量

Core Audio 的私有进程 tap 只包含该模拟器中正在运行的 FolderSpan PID 62855。PID 来自专用设备的 launchd，经 Core Audio 转换为进程对象 111。每次测量两秒，仅保留 RMS、峰值和采样点数。实测 +2 dB 增益使输出上升 **2.078 dB**，随后叠加 440 Hz、+3 dB 的 EQ 再上升 **3.001 dB**。

| 条件 | RMS | 峰值 |
| --- | ---: | ---: |
| 基线 | 0.017970 | 0.025800 |
| 增益 +2 dB | 0.022827 | 0.032306 |
| 再加 EQ | 0.032248 | 0.045633 |
| 静音 | 0 | 0 |
| 取消静音 | 0.032250 | 0.045634 |
| 切后台前 → 主屏稳定后 | 0.018123 → 0 | 0.025674 → 0 |
| 关闭插件页前 → 返回工具箱后 | 0.018122 → 0 | 0.025663 → 0 |

[逐条件读数](evidence/summary.json) · [采样程序](evidence/audio-levels.m) · [专用设备进程筛选](evidence/audio.py)

## 构建与复核

- 设备为 Mac.lan ARM64，Xcode 27.2 build 27B52；唯一模拟器 UDID 为 `2D0F7D0E-BA75-4372-87B6-2D03F22A59EF`。使用 `initial` 的正常 Xcode 构建入口，以本地模拟器临时身份 `-` 签名。Debug 业务动态库 SHA-256 为 `41e986ee50ddb29cd3294f4b4b2a9c2551ce8df38cd241703ab955ecc7288005`。[制品](evidence/app.json) · [源码和夹具](evidence/inputs.json)
- 前三次构建分别停在未指定固定 Kotlin/Native 2.4.20、旧 Python 不支持 tarfile 的 data 过滤器、CMake 找不到 Ninja。第 4 次借用 Mac 已有的固定编译器、Homebrew Python 3.15.2 和 Android SDK 自带的 Ninja 1.10.2；Xcode 退出 0，Gradle 用时 5 分 24 秒。临时 gradlew 与 gradle.properties 已按原始字节恢复。[四次构建回执](evidence/build.json)
- 初次 HID 输入时，模拟器中文键盘把路径中的下划线替换成了长划线。最终有效的输入通过专用模拟器剪贴板粘贴，随后从同一输入框复制校验，与数据容器路径逐字符一致。权限授予和测试结果来自随后成功的操作。
- 原始截图共归档 30 张，配有 131 个操作回执、14 张截图的 Vision OCR 结果。本机核验覆盖 13 个界面状态和 13 个音频条件。专用模拟器已关机，验收进程已退出。[截图摘要](evidence/screenshots.json) · [OCR](evidence/ocr.json) · [动作时间](evidence/timeline.json) · [设备最终状态](evidence/devices-final.json)

本机可直接复核已归档证据。

```bash
python3 /tmp/folderspan-ios-media.iBbGZY38/verify.py
```

Mac 本批验收目录为 `/private/tmp/folderspan-media-run_001fbb7e9d07/ios-closeout-fhbfvHH2`，原始四份构建日志与已用配置副本均在其中。要重建且保留原制品，可在同一获准根目录中分配新的普通目录，在新副本中重现实测配置。

```bash
base=/private/tmp/folderspan-media-run_001fbb7e9d07
work=/private/tmp/folderspan-media-run_001fbb7e9d07/ios-closeout-fhbfvHH2
retry=$(mktemp -d "$base/ios-rebuild-XXXXXXXX")
mkdir -p "$retry/initial"
rsync -a --exclude=build --exclude=.gradle --exclude=.kotlin "$base/initial/" "$retry/initial/"
cp "$work/gradlew.used" "$retry/initial/gradlew"
cp "$work/gradle.properties.used" "$retry/initial/gradle.properties"
sed "s|^base=.*|base=$retry|" "$base/ios-tools/build-ios.sh" >"$retry/build-ios.sh"
bash "$retry/build-ios.sh" >"$retry/build.log" 2>&1
```

实际设备命令为 `python3 device.py boot`、`python3 device.py install`、`python3 device.py launch`。这些脚本须在本批目录或其同级的新普通子目录执行，`install` 只接受 `$base/DerivedData` 中本次已核验的 app。点击助手使用 `python3 ui.py <新标签> tap <x> <y>`，截图坐标系为 402×874。应用内路径为工具箱 → 插件 → 更多 → 从文件安装，再返回工具箱 → 媒体 Widget 合成样例。筛选进程并测量输出使用 `python3 audio.py <新标签>`。设备清理使用 `python3 device.py shutdown`，不涉及其他设备。

## 仍需关注

音频暂停定位至 1000 毫秒后，界面曾显示缓冲 7034 毫秒，总时长仅 6034 毫秒。独立插件页标题还与模拟器状态栏时钟部分重叠。iOS 本轮覆盖授权本地文件、WebVTT、纯音频、后台、离页、目录撤权；HTTPS/HLS、离线、SRT 与真机行为没有本轮 iOS 实测回执。[缓冲状态](evidence/iosd-73-audio-paused-seek.png) · [标题画面](evidence/iosd-18-open-plugin.png)
