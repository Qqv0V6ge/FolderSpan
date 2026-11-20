# FolderSpan 法国 App Store 上线待办

2026-11-12 已在 App Store Connect 将法国设为「未供应」，保留其余 174 个地区。iOS 和 macOS 普通版 `1.1 (4)` 的出口合规问卷均已保存，算法类型为 Apple 系统之外的标准加密，法国分发为「否」。两个版本均处于「准备提交」。应用 ID 为 `6831884841`，Bundle ID 为 `com.folderspan.FolderSpan`。

## 准备法国加密声明

- [ ] 确定计划在法国供应的 iOS 和 macOS 版本及构建号。核对实际 IPA 和 PKG 中的加密实现、依赖版本、用途、算法和最大密钥长度，记录构建对应的源码版本。普通版无需 FolderSpan 账号，可访问用户自行配置的存储和设备。若版本或加密功能有变，以计划分发的安装包为准。
- [ ] 用下表准备技术说明，补齐申报表要求的算法、协议和密钥长度。由发布负责人通过 ANSSI 的「Déclaration relative à un moyen de cryptologie」入口，按实际供应和进口方式提交申报，并保存申报文件及 ANSSI 回执。 [ANSSI 申报入口](https://cyber.gouv.fr/reglementation/reglementation-identite-confiance-numerique/controles-reglementaires-cryptographie/controle-moyen-de-cryptologie/controle-reglementaire-cryptographie-formulaires/) · [ANSSI 办理说明](https://cyber.gouv.fr/reglementation/reglementation-identite-confiance-numerique/controles-reglementaires-cryptographie/controle-moyen-de-cryptologie/controle-rglementaire-cryptographie-demarches/)

| 用途 | iOS `1.1 (4)` | macOS `1.1 (4)` |
| --- | --- | --- |
| 网络盘文件内容加密 | OpenSSL 实现 AES-256-GCM，使用 PBKDF2-HMAC-SHA256 派生密码密钥 | 随包 Java 运行时实现 AES-256-GCM 和 PBKDF2-HMAC-SHA256 |
| SFTP 传输 | libssh2 | Apache SSHD，包内包含 Bouncy Castle |
| WebRTC 设备连接 | 随包 `WebRTC.framework` | 随包 `webrtc-java` 及 macOS 原生库 |

上表来自 `FolderSpanPublic` 普通版源码与上传包核对。对应实现可从 [iOS 内容加密](../../core/src/iosMain/kotlin/com/folderspan/service/network/StorageContentCrypto.ios.kt) 和 [macOS 内容加密](../../core/src/jvmAndroidMain/kotlin/com/folderspan/service/network/StorageContentCrypto.jvmAndroid.kt) 查起。

## 在 App Store Connect 恢复法国供应

- [ ] 在「App 信息 → App 加密文稿」登记法国分发，选择 Apple 系统之外的标准加密，并上传法国声明文件。待 Apple 审核加密文稿后，把获批声明关联到法国实际使用的 iOS 和 macOS 构建。若当前构建无法改绑，按 App Store Connect 的提示上传带声明的新构建。 [Apple 文稿要求](https://developer.apple.com/help/app-store-connect/reference/app-information/export-compliance-documentation-for-encryption/) · [Apple 上传与关联说明](https://developer.apple.com/help/app-store-connect/manage-app-information/determine-and-upload-app-encryption-documentation/)
- [ ] 如 Apple 返回加密合规代码，按其说明在后续适用构建的 `Info.plist` 中设置 `ITSEncryptionExportComplianceCode`，并按声明结果设置 `ITSAppUsesNonExemptEncryption`。核对最终安装包与获批声明一致。 [Apple Info.plist 说明](https://developer.apple.com/documentation/security/complying-with-encryption-export-regulations)
- [ ] 确认两端要在法国供应的构建都已关联获批文稿，且法国市场的其他上架条件已满足。获得发布确认后，在「价格与销售范围 → App 供应情况 → 管理供应情况」勾选法国并保存。若版本已在其他地区发布，恢复法国供应可能直接生效。 [销售范围设置](https://appstoreconnect.apple.com/apps/6831884841/distribution/pricing) · [Apple 地区可用性说明](https://developer.apple.com/help/app-store-connect/manage-your-apps-availability/manage-availability-for-your-app-on-the-app-store/)
- [ ] 如果法国使用的新版本需要提交审核，取得提审确认后再提交。上线后核对法国商店中 iOS 和 macOS 的产品页、版本号与下载状态，记录实际生效日期及对应构建。
