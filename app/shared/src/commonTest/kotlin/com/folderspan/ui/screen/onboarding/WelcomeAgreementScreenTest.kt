package com.folderspan.ui.screen.onboarding

import strings.AppStrings

import androidx.compose.ui.unit.dp
import com.folderspan.test.ChineseLocalizationTest
import io.github.skeptick.libres.LibresSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WelcomeAgreementScreenTest : ChineseLocalizationTest() {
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
        assertTrue(AppStrings.agreement_user_scope.contains("版本 1.2"))
        assertTrue(AppStrings.agreement_privacy_scope.contains("版本 1.2"))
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
        assertTrue(combinedText.contains("WebRTC"))
        assertTrue(combinedText.contains("MCP"))
        assertTrue(combinedText.contains(AppStrings.ui_test_welcome_agreement_screen_active))
        assertTrue(combinedText.contains(AppStrings.ui_test_welcome_agreement_screen_do_not_automatically_upload))
        assertTrue(AppStrings.agreement_user_remote_services.contains("仅在包含插件运行环境的版本中"))
        assertTrue(AppStrings.agreement_privacy_third_parties.contains("在被授予的范围内"))
        assertFalse(combinedText.contains("proMain"))
    }

    @Test
    fun bothLanguagesExplainAttachmentHistoryAndForwarding() {
        for (language in listOf("en", "zhHans")) {
            LibresSettings.languageCode = language
            val privacy = welcomeAgreementDocument(WelcomeAgreementDocumentType.PrivacyPolicy)
            val messages = AppStrings.agreement_privacy_devices
            assertTrue(messages in privacy.paragraphs)
            if (language == "zhHans") {
                assertTrue(messages.contains("应用内通知和系统通知可以显示预览"))
                assertTrue(messages.contains("选择“复制”或“查看”即同意接收"))
                assertTrue(messages.contains("文字与文件共用该设备的接收分享设置"))
                assertTrue(messages.contains("附件名称和大小"))
                assertTrue(messages.contains("发送给新指定的设备"))
                assertTrue(messages.contains("已保存的文件、独立任务和对端副本仍会保留"))
                assertTrue(AppStrings.agreement_privacy_clipboard_and_imports.contains("在你确认后发送给指定设备"))
            } else {
                assertTrue(messages.contains("In-app and system notifications can display the preview"))
                assertTrue(messages.contains("Choosing Copy or View accepts it and saves it to local message history"))
                assertTrue(messages.contains("Text and file shares use the same receiving preferences"))
                assertTrue(messages.contains("attachment names and sizes"))
                assertTrue(messages.contains("the new device you choose"))
                assertTrue(messages.contains("Saved files, separate tasks and copies on the other device remain"))
                assertTrue(AppStrings.agreement_privacy_clipboard_and_imports.contains("after your confirmation"))
            }
        }
    }

    @Test
    fun welcomeAgreementLayoutUsesRowOnlyForWideScreensAndLimitsWidth() {
        assertEquals(
            WelcomeAgreementContentLayout.Row,
            resolveWelcomeAgreementContentLayout(width = 1080.dp, height = 720.dp)
        )
        assertEquals(
            WelcomeAgreementContentLayout.Column,
            resolveWelcomeAgreementContentLayout(width = 720.dp, height = 1080.dp)
        )
        assertEquals(1120.dp, welcomeAgreementContentMaxWidth(WelcomeAgreementContentLayout.Row))
        assertEquals(720.dp, welcomeAgreementContentMaxWidth(WelcomeAgreementContentLayout.Column))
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
    fun welcomeAgreementContentAlwaysAllowsScrollAndRequiresConsentBeforeContinuing() {
        assertTrue(shouldScrollWelcomeAgreementContent())
        assertFalse(canContinueWelcomeAgreement(agreementAccepted = false))
        assertTrue(canContinueWelcomeAgreement(agreementAccepted = true))
    }
}
