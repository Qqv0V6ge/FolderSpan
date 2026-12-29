package com.folderspan.ui.screen.onboarding

import strings.AppStrings

import androidx.compose.ui.unit.dp
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.ui.screen.webui.applyWebLoginLanguage
import com.folderspan.utils.SettingsUtils
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WelcomeAgreementScreenTest : ChineseLocalizationTest() {
    @Test
    fun softwareDocumentsUseLocalizedExternalLinks() {
        for ((type, path) in listOf(
            WelcomeAgreementDocumentType.UserAgreement to "software-user-agreement",
            WelcomeAgreementDocumentType.PrivacyPolicy to "software-privacy-policy",
        )) {
            assertEquals("https://folderspan.com/legal/$path/", type.url("zhHans"))
            assertEquals("https://folderspan.com/en/legal/$path/", type.url("en"))
            assertEquals(type.url("en"), type.url("en-US"))
        }
    }

    @Test
    fun welcomeAgreementIntroducesFolderSpanCapabilities() {
        assertEquals(AppStrings.ui_welcome_folderspan, welcomeAgreementTitle())
        assertEquals(
            listOf(AppStrings.ui_local_file_management, AppStrings.ui_quick_link_sharing, AppStrings.ui_transmission_between_devices_same_network, AppStrings.ui_remote_connection_network_disk),
            welcomeAgreementFeatures.map { item -> item.title }
        )
        assertFalse(welcomeAgreementFeatures.first().requiresSoftwareConsent)
        assertTrue(welcomeAgreementFeatures.drop(1).all { it.requiresSoftwareConsent })
        assertTrue(
            welcomeAgreementFeatures.any { item ->
                item.description.contains("WebDAV") &&
                        item.description.contains("S3") &&
                        item.description.contains("SMB")
            }
        )
    }

    @Test
    fun agreementDocumentsMatchFolderSpanDataAndNetworkBehavior() {
        val userAgreement = welcomeAgreementDocument(WelcomeAgreementDocumentType.UserAgreement)
        val privacyPolicy = welcomeAgreementDocument(WelcomeAgreementDocumentType.PrivacyPolicy)
        val combinedText = (userAgreement.paragraphs + privacyPolicy.paragraphs).joinToString()

        assertEquals(AppStrings.ui_user_agreement, userAgreement.title)
        assertEquals(AppStrings.ui_privacy_policy, privacyPolicy.title)
        assertEquals(15, userAgreement.paragraphs.size)
        assertEquals(22, privacyPolicy.paragraphs.size)
        assertTrue(userAgreement.paragraphs.contains(AppStrings.agreement_user_instructions_and_automation))
        assertTrue(userAgreement.paragraphs.contains(AppStrings.agreement_user_remote_services))
        assertTrue(AppStrings.agreement_privacy_scope.contains("连接原生 Headless"))
        assertTrue(AppStrings.agreement_user_instructions_and_automation.contains("选择远端设备或网盘作为目标不会自动取得写入权限"))
        assertTrue(AppStrings.agreement_privacy_link_sharing.contains("在内存中临时缓存"))
        assertTrue(AppStrings.ui_folderspan_saves_necessary_data_such_device_name_connection_configuration.contains("该目录记忆不参加账号配置同步"))
        assertTrue(privacyPolicy.paragraphs.contains(AppStrings.agreement_privacy_clipboard_and_imports))
        assertTrue(AppStrings.agreement_privacy_clipboard_and_imports.contains("受保护的上传会话"))
        assertTrue(AppStrings.agreement_privacy_clipboard_and_imports.contains("Pro 云盘目标"))
        assertTrue(AppStrings.agreement_privacy_clipboard_and_imports.contains("发送给该 Runtime，用于当前管理会话"))
        assertTrue(AppStrings.agreement_privacy_clipboard_and_imports.contains("下载通知显示当前阶段和进度"))
        assertTrue(AppStrings.agreement_privacy_clipboard_and_imports.contains("iOS 会将符合后台条件的 HTTPS 文件链接及分段请求交给系统后台传输"))
        assertTrue(AppStrings.agreement_privacy_clipboard_and_imports.contains("可通过 iOS 的「文件」应用访问"))
        assertTrue(AppStrings.agreement_privacy_clipboard_and_imports.contains("加密后的文件内容"))
        assertTrue(privacyPolicy.paragraphs.contains(AppStrings.agreement_privacy_sync_and_backup))
        assertTrue(privacyPolicy.paragraphs.contains(AppStrings.agreement_privacy_content_encryption))
        assertTrue(privacyPolicy.paragraphs.contains(AppStrings.agreement_privacy_mcp))
        assertTrue(privacyPolicy.paragraphs.contains(AppStrings.agreement_privacy_logs))
        assertTrue(combinedText.contains(AppStrings.ui_test_welcome_agreement_screen_local_file))
        assertTrue(combinedText.contains(AppStrings.ui_test_welcome_agreement_screen_local_network))
        assertTrue(combinedText.contains("FTP"))
        assertTrue(AppStrings.agreement_privacy_network_drives.contains("九十天"))
        assertTrue(AppStrings.agreement_user_minors.contains("十八周岁"))
        assertTrue(combinedText.contains("MCP"))
        assertTrue(combinedText.contains(AppStrings.ui_test_welcome_agreement_screen_active))
        assertTrue(combinedText.contains(AppStrings.ui_test_welcome_agreement_screen_do_not_automatically_upload))
        assertTrue(AppStrings.agreement_user_remote_services.contains("仅在包含插件运行环境的版本中"))
        assertTrue(AppStrings.agreement_privacy_third_parties.contains("在被授予的范围内"))
        assertTrue(privacyPolicy.paragraphs.contains(AppStrings.agreement_privacy_devices))
        assertTrue(AppStrings.agreement_privacy_devices.contains("文件、目录信息和传输状态会传给指定对端"))
        assertFalse(combinedText.contains("同名设备不能继承授权"))
        assertFalse(combinedText.contains("申请消息不包含插件名称、标识或用途"))
        assertFalse(combinedText.contains("proMain"))
    }

    @Test
    fun bothLanguagesExplainPeerAccessAndBrowserFileTransfers() {
        for (language in listOf("en-US", "zh-CN")) {
            applyWebLoginLanguage(listOf(language))
            val user = welcomeAgreementDocument(WelcomeAgreementDocumentType.UserAgreement).paragraphs
            val privacy = welcomeAgreementDocument(WelcomeAgreementDocumentType.PrivacyPolicy).paragraphs
            val crossNetwork = AppStrings.agreement_privacy_cross_network
            val transfers = AppStrings.ui_network_capabilities_used_lan_device_discovery_file_sharing_links
            assertTrue(AppStrings.agreement_user_sharing_security in user)
            assertTrue(crossNetwork in privacy)
            assertTrue(transfers in privacy)
            for (term in listOf("P2P", "ICE", "QUIC", "STUN", "TURN")) {
                assertContains(crossNetwork, term)
            }
            if (language == "zh-CN") {
                assertContains(AppStrings.agreement_user_scope, "版本 ${SettingsUtils.SOFTWARE_AGREEMENT_VERSION}")
                assertContains(AppStrings.agreement_privacy_scope, "版本 ${SettingsUtils.SOFTWARE_AGREEMENT_VERSION}")
                assertContains(AppStrings.agreement_user_instructions_and_automation, "旧令牌不会因升级自动获得新增工具的权限")
                assertContains(AppStrings.agreement_user_instructions_and_automation, "首次镜像同步的预览")
                assertContains(AppStrings.agreement_privacy_mcp, "接收方、处理方式及有效期")
                assertContains(AppStrings.agreement_privacy_mcp, "模型或服务提供者")
                assertContains(AppStrings.agreement_privacy_mcp, "调用记录保留 30 天")
                assertContains(AppStrings.agreement_privacy_mcp, "目标与限时授权信息")
                assertContains(crossNetwork, "对端可能获知")
                assertContains(transfers, "文件正文不经过浏览器")
                assertContains(transfers, "宿主可读取文件内容")
                assertContains(transfers, "临时存储空间")
                assertContains(AppStrings.ui_web_ui_login_host_notice, "可信的管理宿主")
                assertContains(AppStrings.agreement_privacy_clipboard_and_imports, "重新连接并取得授权")
            } else {
                assertContains(AppStrings.agreement_user_scope, "version ${SettingsUtils.SOFTWARE_AGREEMENT_VERSION}")
                assertContains(AppStrings.agreement_privacy_scope, "version ${SettingsUtils.SOFTWARE_AGREEMENT_VERSION}")
                assertContains(AppStrings.agreement_user_instructions_and_automation, "does not grant existing tokens access to new tools")
                assertContains(AppStrings.agreement_user_instructions_and_automation, "first mirror sync preview")
                assertContains(AppStrings.agreement_privacy_mcp, "recipients, decisions and expiry dates")
                assertContains(AppStrings.agreement_privacy_mcp, "model or service provider")
                assertContains(AppStrings.agreement_privacy_mcp, "Activity records are kept for 30 days")
                assertContains(AppStrings.agreement_privacy_mcp, "time-limited authorization details")
                assertContains(crossNetwork, "peer may learn")
                assertContains(transfers, "File content bypasses the browser")
                assertContains(transfers, "can read their contents")
                assertContains(transfers, "temporary storage")
                assertContains(AppStrings.ui_web_ui_login_host_notice, "trusted host")
                assertContains(AppStrings.agreement_privacy_clipboard_and_imports, "reconnect and obtain authorization")
            }
            assertFalse((user + privacy).any { "WebRTC" in it || "RTCDataChannel" in it })
        }
    }

    @Test
    fun welcomeAgreementUsesAvailableWidthEvenInShortAndTallWindows() {
        assertEquals(
            WelcomeAgreementContentLayout.Row,
            resolveWelcomeAgreementContentLayout(width = 1080.dp, height = 720.dp)
        )
        assertEquals(
            WelcomeAgreementContentLayout.Column,
            resolveWelcomeAgreementContentLayout(width = 720.dp, height = 1080.dp)
        )
        assertEquals(WelcomeAgreementContentLayout.Column, resolveWelcomeAgreementContentLayout(839.dp, 360.dp))
        assertEquals(WelcomeAgreementContentLayout.Row, resolveWelcomeAgreementContentLayout(840.dp, 1080.dp))
        assertEquals(
            WelcomeAgreementContentPlacement.Center,
            welcomeAgreementContentPlacement(WelcomeAgreementContentLayout.Row)
        )
        assertEquals(
            WelcomeAgreementContentPlacement.Top,
            welcomeAgreementContentPlacement(WelcomeAgreementContentLayout.Column)
        )
    }

    @Test
    fun welcomeAgreementRequiresConsentBeforeContinuing() {
        assertFalse(canContinueWelcomeAgreement(agreementAccepted = false))
        assertTrue(canContinueWelcomeAgreement(agreementAccepted = true))
    }
}
