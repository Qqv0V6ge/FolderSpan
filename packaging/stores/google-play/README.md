# Google Play 上架准备（Android · Pro 版）

Google Play 属于商业应用商店，按渠道策略目标发布 **FolderSpan Pro**（上传 `v2.0.0` 已签名 AAB：`android-pro-androidApp-release.aab`，`versionCode: 33557541`，`minSdk: 26`，`targetSdk: 37`）。

## 商店元数据

- 英文：[listing.en-US.json](listing.en-US.json)
- 中文：[listing.zh-CN.json](listing.zh-CN.json)

## 提审重点与政策风险核对

1. **高敏权限申报（基于 `app/androidApp/src/main/AndroidManifest.xml` 实查）**：
   - `MANAGE_EXTERNAL_STORAGE`：文件管理类核心功能属于 Google Play 允许申报类别，须在 Play Console 填写权限声明并提交 **YouTube 公开/不公开演示视频**（展示在设备内部存储浏览、复制/移动、同步与分享非媒体文件）。
   - `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_DATA_SYNC`：需在 Foreground Service 表单申报文件传输、URL 下载与文件夹同步场景并附简短视频。
   - `SCHEDULE_EXACT_ALARM`：需说明用于用户主动配置的定时文件夹同步任务。
   - `CAMERA` 与 `RECORD_AUDIO` 已通过 `tools:node="remove"` 从 WebRTC 依赖中显式剔除。
2. **支付政策评估（Pro 版关键红线）**：
   - 当前 Pro 版会员与付费插件采用外部浏览器结账（ZPAY）。**Google Play Payments 政策通常要求在应用内购买数字商品/订阅时接入 Google Play Billing**（特定地区 User Choice Billing 试点除外）。
   - 提审前须确认：若当前 Pro 构建包含面向 Google Play 用户的应用内付费引导或外部支付跳转，**可能触发支付政策拒审**；需在 Play Console 提审前评估合规方案（接入 Google Play Billing、在 Play 渠道隐藏站外购买入口，或以合规方式处理）。
3. **签名与账号前置**：
   - Play App Signing 需确认上传密钥（Upload Key）与当前 GitHub Actions Release Keystore 的关系，妥善保存混淆映射 `mapping.txt`。
   - 个人 Play 开发者账号需先完成 12 名测试人员连续 14 天封闭测试要求；组织账号（含 D-U-N-S）可跳过该限制。
4. **隐私与数据安全表单（Data Safety）**：
   - 按实际在线能力与账号服务填写，区分「仅本地模式（不收集/不上传）」与「主动登录 Pro 账号/云同步」的数据流向；隐私政策页需线上可公开访问。
