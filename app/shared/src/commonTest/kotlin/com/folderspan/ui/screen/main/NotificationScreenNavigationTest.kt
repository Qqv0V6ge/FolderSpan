package com.folderspan.ui.screen.main

import androidx.compose.ui.unit.dp
import com.folderspan.pro.domain.model.AccountNotification
import com.folderspan.pro.domain.model.UserNotificationStatus
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.AppRoutePayloadStore
import com.folderspan.ui.navigation.MutableAppNavigator
import com.folderspan.ui.navigation.pushSafe
import com.folderspan.ui.state.main.Notification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationScreenNavigationTest {
    @Test
    fun notificationTabsKeepLocalAndAccountSourcesSeparate() {
        assertTrue(NotificationTab.Local.showsLocalNotifications())
        assertFalse(NotificationTab.Local.showsAccountNotifications(loggedIn = true))

        assertFalse(NotificationTab.Account.showsLocalNotifications())
        assertTrue(NotificationTab.Account.showsAccountNotifications(loggedIn = true))
        assertFalse(NotificationTab.Account.showsAccountNotifications(loggedIn = false))
    }

    @Test
    fun loggedOutNotificationCenterHidesTabsAndOpensDeviceMessages() {
        assertFalse(shouldShowNotificationTabs(loggedIn = false))
        assertTrue(shouldShowNotificationTabs(loggedIn = true))
        assertEquals(
            NotificationTab.Local,
            effectiveNotificationTab(NotificationTab.Account, loggedIn = false),
        )
        assertEquals(
            NotificationTab.Account,
            effectiveNotificationTab(NotificationTab.Account, loggedIn = true),
        )
        assertEquals(NotificationTab.Local, NotificationScreen().selectedTab)
    }

    @Test
    fun notificationDetailPaneOnlyAppearsAtExpandedContentWidth() {
        assertFalse(shouldUseNotificationSplitPane(393.dp))
        assertFalse(shouldUseNotificationSplitPane(839.dp))
        assertTrue(shouldUseNotificationSplitPane(840.dp))
    }

    @Test
    fun openNotificationDetailPushesMatchingPayloadScreen() {
        val notification = Notification(
            id = 42L,
            title = "Test title",
            message = "Test message"
        )
        val navigator = MutableAppNavigator(AppRoute.Home)

        openNotificationDetail(navigator, notification)

        val route = assertIs<AppRoute.Payload>(navigator.currentRoute)
        val screen = assertIs<NotificationDetailScreen>(AppRoutePayloadStore.resolve(route))
        assertEquals(notification, screen.notification)
        assertNull(screen.accountNotification)

        navigator.pop()
    }

    @Test
    fun detailBackKeepsExistingNotificationListOnStack() {
        val navigator = MutableAppNavigator(AppRoute.Home)
        navigator.pushSafe(NotificationScreen())
        navigator.pushSafe(
            NotificationDetailScreen(Notification(id = 1L, title = "Title", message = "Message")),
        )

        navigateBackToNotificationList(navigator)

        assertEquals(2, navigator.routes.size)
        val route = assertIs<AppRoute.Payload>(navigator.currentRoute)
        assertIs<NotificationScreen>(AppRoutePayloadStore.resolve(route))
        navigator.popToRoot()
    }

    @Test
    fun detailBackOpenedFromHomeReturnsToNotificationList() {
        val navigator = MutableAppNavigator(AppRoute.Home)
        navigator.pushSafe(
            NotificationDetailScreen(Notification(id = 2L, title = "Title", message = "Message")),
        )

        navigateBackToNotificationList(navigator)

        assertEquals(2, navigator.routes.size)
        val route = assertIs<AppRoute.Payload>(navigator.currentRoute)
        assertIs<NotificationScreen>(AppRoutePayloadStore.resolve(route))
        navigator.popToRoot()
    }

    @Test
    fun openAccountNotificationDetailPushesMatchingPayloadScreen() {
        val notification = sampleAccountNotification()
        val navigator = MutableAppNavigator(AppRoute.Home)

        openAccountNotificationDetail(navigator, notification)

        val route = assertIs<AppRoute.Payload>(navigator.currentRoute)
        val screen = assertIs<NotificationDetailScreen>(AppRoutePayloadStore.resolve(route))
        assertNull(screen.notification)
        assertEquals(notification, screen.accountNotification)

        navigator.pop()
    }

    @Test
    fun accountDetailBackRestoresAccountTab() {
        val notificationScreen = NotificationScreen()
        notificationScreen.readFilter = NotificationReadFilter.Unread
        val navigator = MutableAppNavigator(AppRoute.Home)
        navigator.pushSafe(notificationScreen)
        navigator.pushSafe(NotificationDetailScreen(accountNotification = sampleAccountNotification()))

        navigateBackToNotificationList(
            navigator = navigator,
            targetTab = NotificationTab.Account,
        )

        assertEquals(NotificationTab.Account, notificationScreen.selectedTab)
        assertEquals(NotificationReadFilter.Unread, notificationScreen.readFilter)
        val route = assertIs<AppRoute.Payload>(navigator.currentRoute)
        assertEquals(notificationScreen, AppRoutePayloadStore.resolve(route))
        navigator.popToRoot()
    }

    @Test
    fun accountDetailOpenedDirectlyReturnsToAccountTab() {
        val navigator = MutableAppNavigator(AppRoute.Home)
        navigator.pushSafe(NotificationDetailScreen(accountNotification = sampleAccountNotification()))

        navigateBackToNotificationList(
            navigator = navigator,
            targetTab = NotificationTab.Account,
        )

        val route = assertIs<AppRoute.Payload>(navigator.currentRoute)
        val notificationScreen = assertIs<NotificationScreen>(AppRoutePayloadStore.resolve(route))
        assertEquals(NotificationTab.Account, notificationScreen.selectedTab)
        navigator.popToRoot()
    }

    private fun sampleAccountNotification() = AccountNotification(
        id = "notice-1",
        userUuid = "user-1",
        title = "Account title",
        content = "Account message",
        locale = null,
        type = "general",
        status = UserNotificationStatus.Unread,
        actions = emptyList(),
        readAtEpochMillis = null,
        createdAtEpochMillis = 0L,
    )
}
