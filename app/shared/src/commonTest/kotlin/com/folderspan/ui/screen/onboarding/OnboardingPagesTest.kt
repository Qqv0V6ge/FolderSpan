package com.folderspan.ui.screen.onboarding

import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileProtocol
import com.folderspan.notification.RequestNotificationFactory
import com.folderspan.service.data.ConnectType
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.ui.screen.device.DeviceScreen
import com.folderspan.ui.screen.file.share.FileShareScreen
import com.folderspan.ui.screen.file.share.shareToDeviceListItemConnectTypeLabel
import com.folderspan.ui.screen.file.share.shareToDeviceListItemSupportingText
import com.folderspan.ui.screen.network.NetworkAddEntryScreen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OnboardingPagesTest : ChineseLocalizationTest() {
    @Test
    fun guideContainsFourWidgetPages() {
        assertEquals(4, onboardingPages.size)
        assertEquals(
            listOf("快捷分享", "设备分享", "跨设备操作文件", "第三方网盘"),
            onboardingPages.map { item -> item.title }
        )
        assertEquals(3, onboardingPages.first().actions.size)
        assertEquals("文件", onboardingPages.first().actions[0].target)
        assertEquals("确认要分享的文件右侧显示菜单按钮", onboardingPages.first().actions[0].action)
        assertEquals("文件菜单", onboardingPages.first().actions[1].target)
        assertEquals("点击“分享”，进入快捷分享设置", onboardingPages.first().actions[1].action)
        assertEquals("分享入口", onboardingPages.first().actions[2].target)
        assertEquals("扫码或复制访问链接，在其他设备浏览器中打开分享页面", onboardingPages.first().actions[2].action)
        assertEquals(false, onboardingPages.first().actions.any { action -> action.target.contains("条目") })
        assertEquals(false, onboardingPages.first().actions.any { action -> action.action.contains("条目") })
        assertEquals(false, onboardingPages.first().actions.any { action -> action.target == "分享结果" })
        assertEquals(false, onboardingPages.first().actions.any { action -> action.action.contains("有效期") })
    }

    @Test
    fun guidePagesHaveStableUniqueKeysAndGuidedActions() {
        assertEquals(onboardingPages.size, onboardingPages.map { item -> item.key }.toSet().size)
        assertEquals(true, shouldShowOnboardingStepSection())
        assertEquals("操作步骤", onboardingStepSectionTitle())
        onboardingPages.forEach { page ->
            assertTrue(page.key.isNotBlank(), "key should not be blank")
            assertTrue(page.description.isNotBlank(), "description should not be blank")
            assertTrue(page.actions.size >= 3, "${page.title} should include at least three guided actions")
            assertTrue(
                page.actions.all { item ->
                    item.target.isNotBlank() &&
                        item.action.isNotBlank()
                },
                "${page.title} should not include blank guided actions"
            )
        }
    }

    @Test
    fun guidePagesRenderTargetScreenWidgets() {
        onboardingPages.forEach { page ->
            assertEquals(page.widgetType, page.previewType)
            assertEquals(page.targetScreen()::class, page.previewScreen()::class)
        }
    }

    @Test
    fun guidePagesHaveDedicatedWidgetTypes() {
        assertEquals(
            listOf(
                OnboardingWidgetType.LinkShare,
                OnboardingWidgetType.DeviceShare,
                OnboardingWidgetType.RemoteFiles,
                OnboardingWidgetType.CloudDrive,
            ),
            onboardingPages.map { page -> page.widgetType }
        )
    }

    @Test
    fun guideWidgetsOpenMatchingScreens() {
        assertEquals(FileShareScreen, onboardingPages[0].targetScreen())
        assertIs<DeviceScreen>(onboardingPages[1].targetScreen())
        assertIs<DeviceScreen>(onboardingPages[2].targetScreen())
        assertIs<NetworkAddEntryScreen>(onboardingPages[3].targetScreen())
    }

    @Test
    fun contentLayoutUsesRowWhenWidthExceedsHeight() {
        assertEquals(
            OnboardingContentLayout.Row,
            resolveOnboardingContentLayout(width = 900.dp, height = 600.dp)
        )
    }

    @Test
    fun contentLayoutUsesColumnWhenHeightExceedsWidth() {
        assertEquals(
            OnboardingContentLayout.Column,
            resolveOnboardingContentLayout(width = 600.dp, height = 900.dp)
        )
    }

    @Test
    fun actionGuideHeaderIsHiddenInWideRowLayout() {
        assertEquals(
            false,
            shouldShowOnboardingActionHeader(OnboardingContentLayout.Row)
        )
        assertEquals(
            true,
            shouldShowOnboardingActionHeader(OnboardingContentLayout.Column)
        )
        assertEquals(true, shouldCenterOnboardingTargetPreviewContent())
        assertEquals(true, shouldAnimateOnboardingTargetPreviewContent())
        assertEquals(180, onboardingTargetPreviewEnterAnimationMillis())
        assertEquals(120, onboardingTargetPreviewExitAnimationMillis())
        assertEquals(false, shouldShowOnboardingTargetPreviewCardBackground())
        assertEquals(false, shouldShowOnboardingTargetPreviewTitle())
        assertEquals(false, shouldShowOnboardingTargetPreviewStepInfo())
    }

    @Test
    fun targetPreviewOnlyCentersContentInWideRowLayout() {
        assertEquals(true, shouldCenterOnboardingTargetPreviewContent(OnboardingContentLayout.Row))
        assertEquals(false, shouldCenterOnboardingTargetPreviewContent(OnboardingContentLayout.Column))
        assertEquals(420.dp, onboardingTargetPreviewMinHeight(OnboardingContentLayout.Row))
        assertEquals(0.dp, onboardingTargetPreviewMinHeight(OnboardingContentLayout.Column))
    }

    @Test
    fun actionGuideDoesNotShowStandaloneOpenAction() {
        assertEquals(false, shouldShowOnboardingOpenAction())
    }

    @Test
    fun actionGuideDoesNotShowCompletionSummary() {
        assertEquals(false, shouldShowOnboardingCompletionSummary())
    }

    @Test
    fun actionStepsCanJumpAndNormalizeSelection() {
        assertEquals(true, shouldAllowOnboardingStepJump())
        assertEquals(0, initialOnboardingStepIndex())
        assertEquals(0, resolveOnboardingStepSelection(requestedIndex = -1, stepCount = 3))
        assertEquals(1, resolveOnboardingStepSelection(requestedIndex = 1, stepCount = 3))
        assertEquals(2, resolveOnboardingStepSelection(requestedIndex = 8, stepCount = 3))
        assertEquals(0, resolveOnboardingStepSelection(requestedIndex = 8, stepCount = 0))
        assertEquals(true, isOnboardingStepClickable(stepIndex = 2, selectedStepIndex = 0, stepCount = 3))
    }

    @Test
    fun linkSharePreviewNodesUnlockBySelectedStep() {
        assertEquals(true, shouldShowLinkSharePreviewCardFileItem(selectedStepIndex = 0))
        assertEquals(false, shouldShowLinkSharePreviewInlineFileMenu(selectedStepIndex = 0))
        assertEquals(true, shouldShowLinkSharePreviewFileItemMenuButton(selectedStepIndex = 0))
        assertEquals(false, shouldExpandLinkSharePreviewFileItemMenu(selectedStepIndex = 0))
        assertEquals(false, shouldShowLinkSharePreviewCard(selectedStepIndex = 0))

        assertEquals(false, shouldShowLinkSharePreviewCardFileItem(selectedStepIndex = 1))
        assertEquals(true, shouldShowLinkSharePreviewInlineFileMenu(selectedStepIndex = 1))
        assertEquals(false, shouldShowLinkSharePreviewFileItemMenuButton(selectedStepIndex = 1))
        assertEquals(false, shouldExpandLinkSharePreviewFileItemMenu(selectedStepIndex = 1))
        assertEquals(false, resolveLinkSharePreviewFileItemMenuExpanded(requestedExpanded = false))
        assertEquals(false, shouldShowLinkSharePreviewCard(selectedStepIndex = 1))

        assertEquals(false, shouldShowLinkSharePreviewCardFileItem(selectedStepIndex = 2))
        assertEquals(false, shouldShowLinkSharePreviewInlineFileMenu(selectedStepIndex = 2))
        assertEquals(false, shouldShowLinkSharePreviewFileItemMenuButton(selectedStepIndex = 2))
        assertEquals(false, shouldExpandLinkSharePreviewFileItemMenu(selectedStepIndex = 2))
        assertEquals(true, shouldShowLinkSharePreviewCard(selectedStepIndex = 2))
    }

    @Test
    fun linkSharePreviewUsesCardWithoutLinkDeviceList() {
        assertEquals(true, shouldShowLinkSharePreviewCard(selectedStepIndex = 2))
        assertEquals(true, shouldUseRealLinkShareCardWidget())
        assertEquals(false, shouldUseExtractedLinkShareCardContent())
        assertEquals(true, shouldShowLinkSharePreviewCardFileItem(selectedStepIndex = 0))
        assertEquals(false, shouldShowLinkSharePreviewCardFileItem(selectedStepIndex = 1))
        assertEquals(true, shouldShowLinkSharePreviewInlineFileMenu(selectedStepIndex = 1))
        assertEquals(true, shouldShowLinkSharePreviewFileItemOutsideCard())
        assertEquals(false, shouldShowLinkSharePreviewFileItemInsideCard())
        assertEquals(false, shouldSelectLinkSharePreviewFileItem(selectedStepIndex = 0))
        assertEquals(true, shouldUseLinkSharePreviewFileItemMenu())
        assertEquals(true, shouldShowLinkSharePreviewFileItemMenuButton(selectedStepIndex = 0))
        assertEquals(false, shouldShowLinkSharePreviewFileItemMenuButton(selectedStepIndex = 1))
        assertEquals(true, shouldUseRealLinkSharePreviewFileItemDropdownMenu())
        assertEquals(false, shouldUseNavigatorBackedLinkSharePreviewFileItemMenu())
        assertEquals(true, linkSharePreviewFileItemMenuPermission().share)
        assertEquals(false, linkSharePreviewFileItemMenuPermission().info)
        assertEquals("report.pdf", linkSharePreviewCardFileItem().name)
        assertEquals(true, linkSharePreviewCardServerRunningOverride())
        assertEquals(false, shouldShowLinkSharePreviewStatusTabs())
        assertEquals(false, shouldUseRealLinkShareDeviceWidget())
        assertEquals(false, shouldUseRealShareToDeviceListWidget())
        assertEquals(false, shouldShowLinkSharePreviewDeviceList())
    }

    @Test
    fun deviceSharePreviewFirstTwoStepsMatchLinkSharePreview() {
        listOf(0, 1).forEach { selectedStepIndex ->
            assertEquals(
                shouldShowLinkSharePreviewCardFileItem(selectedStepIndex),
                shouldShowDeviceSharePreviewCardFileItem(selectedStepIndex)
            )
            assertEquals(
                shouldShowLinkSharePreviewInlineFileMenu(selectedStepIndex),
                shouldShowDeviceSharePreviewInlineFileMenu(selectedStepIndex)
            )
            assertEquals(
                shouldShowLinkSharePreviewFileItemMenuButton(selectedStepIndex),
                shouldShowDeviceSharePreviewFileItemMenuButton(selectedStepIndex)
            )
            assertEquals(
                shouldExpandLinkSharePreviewFileItemMenu(selectedStepIndex),
                shouldExpandDeviceSharePreviewFileItemMenu(selectedStepIndex)
            )
        }
    }

    @Test
    fun deviceShareGuideUsesShareToDeviceFlow() {
        val deviceSharePage = onboardingPages.first { page -> page.widgetType == OnboardingWidgetType.DeviceShare }

        assertEquals("设备分享", deviceSharePage.title)
        assertEquals("选择设备发送", deviceSharePage.label)
        assertEquals("在同一网络中选择一个设备发送文件。", deviceSharePage.description)
        assertEquals(false, deviceSharePage.description.contains("云端"))
        assertEquals(4, deviceSharePage.actions.size)
        assertEquals("文件", deviceSharePage.actions[0].target)
        assertEquals("确认要分享的文件右侧显示菜单按钮", deviceSharePage.actions[0].action)
        assertEquals("文件菜单", deviceSharePage.actions[1].target)
        assertEquals("点击“分享”，进入分享页面", deviceSharePage.actions[1].action)
        assertEquals("分享到其他设备", deviceSharePage.actions[2].target)
        assertEquals("选择同一网络中的设备发送文件", deviceSharePage.actions[2].action)
        assertEquals("接收方", deviceSharePage.actions[3].target)
        assertEquals("对方同意设备分享请求", deviceSharePage.actions[3].action)
    }

    @Test
    fun deviceSharePreviewThirdStepShowsShareToDeviceItemAsNewDisconnected() {
        val selectedStepIndex = 2
        val previewDevice = deviceSharePreviewSocketDevice()

        assertEquals(false, shouldShowDeviceSharePreviewCardFileItem(selectedStepIndex))
        assertEquals(false, shouldShowDeviceSharePreviewInlineFileMenu(selectedStepIndex))
        assertEquals(true, shouldShowDeviceShareToDeviceListItem(selectedStepIndex))
        assertEquals(false, shouldShowDeviceShareToDeviceHeader())
        assertEquals(false, shouldShowDeviceShareReceiverBanner(selectedStepIndex))
        assertEquals(ConnectType.New, previewDevice.connectType)
        assertEquals("新-未连接", shareToDeviceListItemConnectTypeLabel(previewDevice.connectType))
        assertEquals("未连接", shareToDeviceListItemSupportingText(sendStatus = null, sendMessage = null))
    }

    @Test
    fun deviceSharePreviewFourthStepShowsReceiverBanner() {
        val selectedStepIndex = 3
        val notification = RequestNotificationFactory.buildDeviceShareNotification(
            deviceId = deviceSharePreviewSocketDevice().id,
            deviceName = deviceSharePreviewSocketDevice().name
        ).notification

        assertEquals(false, shouldShowDeviceShareToDeviceListItem(selectedStepIndex))
        assertEquals(true, shouldShowDeviceShareReceiverBanner(selectedStepIndex))
        assertEquals(notification.title, deviceShareReceiverBannerTitle())
        assertEquals(notification.message, deviceShareReceiverBannerMessage())
        assertEquals("同意", deviceShareReceiverBannerActionLabel())
        assertEquals("拒绝", deviceShareReceiverBannerDismissLabel())
    }

    @Test
    fun remoteFilesGuideUsesCopyFolderToLocalFlow() {
        val remoteFilesPage = onboardingPages.first { page -> page.widgetType == OnboardingWidgetType.RemoteFiles }

        assertEquals("跨设备操作文件", remoteFilesPage.title)
        assertEquals(4, remoteFilesPage.actions.size)
        assertEquals("设备", remoteFilesPage.actions[0].target)
        assertEquals("选择已连接设备进入远端文件", remoteFilesPage.actions[0].action)
        assertEquals("远端文件夹", remoteFilesPage.actions[1].target)
        assertEquals("选择要复制的文件夹", remoteFilesPage.actions[1].action)
        assertEquals("文件夹菜单", remoteFilesPage.actions[2].target)
        assertEquals("显示完整 Device Menu，并点击“复制”", remoteFilesPage.actions[2].action)
        assertEquals("本地目录", remoteFilesPage.actions[3].target)
        assertEquals("切换到本地并点击“粘贴”", remoteFilesPage.actions[3].action)
    }

    @Test
    fun cloudDriveGuideUsesNetworkSelectorThenRemoteFilesActions() {
        val remoteFilesPage = onboardingPages.first { page -> page.widgetType == OnboardingWidgetType.RemoteFiles }
        val cloudDrivePage = onboardingPages.first { page -> page.widgetType == OnboardingWidgetType.CloudDrive }

        assertEquals("第三方网盘", cloudDrivePage.title)
        assertEquals(4, cloudDrivePage.actions.size)
        assertEquals("网络位置", cloudDrivePage.actions[0].target)
        assertEquals("选择网络位置进入网盘文件", cloudDrivePage.actions[0].action)
        assertEquals(remoteFilesPage.actions[1], cloudDrivePage.actions[1])
        assertEquals("文件夹菜单", cloudDrivePage.actions[2].target)
        assertEquals("显示完整网络菜单，并点击“复制”", cloudDrivePage.actions[2].action)
        assertEquals(remoteFilesPage.actions[3], cloudDrivePage.actions[3])
    }

    @Test
    fun remoteFilesPreviewNodesMatchSelectedStep() {
        assertEquals(true, shouldShowRemoteFilesPreviewDeviceSelector(selectedStepIndex = 0))
        assertEquals(false, shouldShowRemoteFilesPreviewRemoteFolder(selectedStepIndex = 0))
        assertEquals(false, shouldShowRemoteFilesPreviewCopyMenu(selectedStepIndex = 0))
        assertEquals(false, shouldShowRemoteFilesPreviewLocalFolder(selectedStepIndex = 0))
        assertEquals(false, shouldShowRemoteFilesPreviewHomePasteBar(selectedStepIndex = 0))
        assertEquals(false, shouldShowRemoteFilesPreviewTransferProgress(selectedStepIndex = 0))

        assertEquals(false, shouldShowRemoteFilesPreviewDeviceSelector(selectedStepIndex = 1))
        assertEquals(true, shouldShowRemoteFilesPreviewRemoteFolder(selectedStepIndex = 1))
        assertEquals(false, shouldShowRemoteFilesPreviewCopyMenu(selectedStepIndex = 1))
        assertEquals(false, shouldShowRemoteFilesPreviewLocalFolder(selectedStepIndex = 1))
        assertEquals(false, shouldShowRemoteFilesPreviewHomePasteBar(selectedStepIndex = 1))
        assertEquals(false, shouldShowRemoteFilesPreviewTransferProgress(selectedStepIndex = 1))
        assertEquals(true, shouldShowRemoteFilesPreviewRemoteFolderMenuButton(selectedStepIndex = 1))

        assertEquals(false, shouldShowRemoteFilesPreviewDeviceSelector(selectedStepIndex = 2))
        assertEquals(false, shouldShowRemoteFilesPreviewRemoteFolder(selectedStepIndex = 2))
        assertEquals(true, shouldShowRemoteFilesPreviewCopyMenu(selectedStepIndex = 2))
        assertEquals(false, shouldShowRemoteFilesPreviewLocalFolder(selectedStepIndex = 2))
        assertEquals(false, shouldShowRemoteFilesPreviewHomePasteBar(selectedStepIndex = 2))
        assertEquals(false, shouldShowRemoteFilesPreviewTransferProgress(selectedStepIndex = 2))
        assertEquals(false, shouldShowRemoteFilesPreviewCopyMenuFolderCard())

        assertEquals(false, shouldShowRemoteFilesPreviewDeviceSelector(selectedStepIndex = 3))
        assertEquals(false, shouldShowRemoteFilesPreviewRemoteFolder(selectedStepIndex = 3))
        assertEquals(false, shouldShowRemoteFilesPreviewCopyMenu(selectedStepIndex = 3))
        assertEquals(true, shouldShowRemoteFilesPreviewLocalFolder(selectedStepIndex = 3))
        assertEquals(true, shouldShowRemoteFilesPreviewHomePasteBar(selectedStepIndex = 3))
        assertEquals(false, shouldShowRemoteFilesPreviewLocalPath(selectedStepIndex = 3))
        assertEquals(false, shouldShowRemoteFilesPreviewLocalPasteFolderCard())
        assertEquals(false, shouldShowRemoteFilesPreviewTransferProgress(selectedStepIndex = 3))
    }

    @Test
    fun remoteFilesPreviewUsesRealFileAndHomeWidgets() {
        assertEquals("Camera", remoteFilesPreviewRemoteFolder().name)
        assertEquals("/DCIM/Camera", remoteFilesPreviewRemoteFolder().path)
        assertEquals(true, remoteFilesPreviewRemoteFolder().isDirectory)
        assertEquals(FileProtocol.Device, remoteFilesPreviewRemoteFolder().protocol)
        assertEquals("Pixel 8", remoteFilesPreviewSocketDevice().name)
        assertEquals(ConnectType.Connect, remoteFilesPreviewSocketDevice().connectType)

        assertEquals("Downloads", remoteFilesPreviewLocalFolder().name)
        assertEquals("/Downloads", remoteFilesPreviewLocalFolder().path)
        assertEquals(true, remoteFilesPreviewLocalFolder().isDirectory)
        assertEquals(FileProtocol.Local, remoteFilesPreviewLocalFolder().protocol)

        assertEquals(true, shouldUseRealRemoteFilesPreviewDeviceDrawerListItem())
        assertEquals(false, shouldUseRemoteFilesPreviewDeviceAccessBlock())
        assertEquals(true, shouldShowRemoteFilesPreviewRemoteFolderMenuButton(selectedStepIndex = 1))
        assertEquals(true, shouldUseRealRemoteFilesPreviewFileCard())
        assertEquals(true, shouldUseRealRemoteFilesPreviewFileCardMenu())
        assertEquals(false, shouldUseRemoteFilesPreviewCopyOnlyMenu())
        assertEquals(false, shouldShowRemoteFilesPreviewCopyMenuFolderCard())
        assertEquals(false, remoteFilesPreviewDeviceMenuPermission().paste)
        assertEquals(true, remoteFilesPreviewDeviceMenuPermission().copy)
        assertEquals(true, remoteFilesPreviewDeviceMenuPermission().move)
        assertEquals(true, remoteFilesPreviewDeviceMenuPermission().delete)
        assertEquals(true, remoteFilesPreviewDeviceMenuPermission().rename)
        assertEquals(true, remoteFilesPreviewDeviceMenuPermission().setting)
        assertEquals(true, remoteFilesPreviewDeviceMenuPermission().favorite)
        assertEquals(true, remoteFilesPreviewDeviceMenuPermission().share)
        assertEquals(true, remoteFilesPreviewDeviceMenuPermission().info)
        assertEquals(true, shouldUseActualRemoteFilesPreviewHomeBottomBar())
        assertEquals(false, shouldUseRealRemoteFilesPreviewHomeBottomBarContent())
        assertEquals(true, shouldSeedRemoteFilesPreviewHomeBottomBarState())
        assertEquals(listOf(remoteFilesPreviewRemoteFolder()), remoteFilesPreviewHomeBottomBarPreviewState().selectedFiles)
        assertEquals(true, remoteFilesPreviewHomeBottomBarPreviewState().isPasteCopyFile)
        assertEquals(true, remoteFilesPreviewHomeBottomBarPreviewState().canPasteIntoCurrent)
        assertEquals(true, remoteFilesPreviewHomeBottomBarPreviewState().hasMenuPermission)
        assertEquals(true, remoteFilesPreviewHomeBottomBarPreviewState().canCreateInCurrentDesk)
        assertEquals(false, shouldUseRealRemoteFilesPreviewPathSwitch())
        assertEquals(true, shouldUseRemoteFilesPreviewInlineFileMenuItems())
        assertEquals(false, shouldUseRemoteFilesPreviewBlockingPopupMenu())
    }

    @Test
    fun cloudDrivePreviewUsesNetworkSelectorThenRemoteFilesFlow() {
        assertEquals(true, shouldShowCloudDrivePreviewNetworkSelector(selectedStepIndex = 0))
        assertEquals(false, shouldShowCloudDrivePreviewRemoteFolder(selectedStepIndex = 0))
        assertEquals(false, shouldShowCloudDrivePreviewCopyMenu(selectedStepIndex = 0))
        assertEquals(false, shouldShowCloudDrivePreviewLocalFolder(selectedStepIndex = 0))

        listOf(1, 2, 3).forEach { selectedStepIndex ->
            assertEquals(false, shouldShowCloudDrivePreviewNetworkSelector(selectedStepIndex))
            assertEquals(
                shouldShowRemoteFilesPreviewRemoteFolder(selectedStepIndex),
                shouldShowCloudDrivePreviewRemoteFolder(selectedStepIndex)
            )
            assertEquals(
                shouldShowRemoteFilesPreviewRemoteFolderMenuButton(selectedStepIndex),
                shouldShowCloudDrivePreviewRemoteFolderMenuButton(selectedStepIndex)
            )
            assertEquals(
                shouldShowRemoteFilesPreviewCopyMenu(selectedStepIndex),
                shouldShowCloudDrivePreviewCopyMenu(selectedStepIndex)
            )
            assertEquals(
                shouldShowRemoteFilesPreviewLocalFolder(selectedStepIndex),
                shouldShowCloudDrivePreviewLocalFolder(selectedStepIndex)
            )
        }
    }
}
