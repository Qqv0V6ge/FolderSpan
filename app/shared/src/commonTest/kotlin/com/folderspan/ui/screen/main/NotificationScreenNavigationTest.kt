package com.folderspan.ui.screen.main

import androidx.compose.ui.unit.dp
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.AppRoutePayloadStore
import com.folderspan.ui.navigation.MutableAppNavigator
import com.folderspan.ui.navigation.pushSafe
import com.folderspan.ui.state.main.Notification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
    fun accountDetailBackRestoresAccountTab() {
        val notificationScreen = NotificationScreen()
        notificationScreen.readFilter = NotificationReadFilter.Unread
        val navigator = MutableAppNavigator(AppRoute.Home)
        navigator.pushSafe(notificationScreen)
        navigator.pushSafe(
            NotificationDetailScreen(Notification(id = 3L, title = "Title", message = "Message")),
        )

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
        navigator.pushSafe(
            NotificationDetailScreen(Notification(id = 4L, title = "Title", message = "Message")),
        )

        navigateBackToNotificationList(
            navigator = navigator,
            targetTab = NotificationTab.Account,
        )

        val route = assertIs<AppRoute.Payload>(navigator.currentRoute)
        val notificationScreen = assertIs<NotificationScreen>(AppRoutePayloadStore.resolve(route))
        assertEquals(NotificationTab.Account, notificationScreen.selectedTab)
        navigator.popToRoot()
    }
}
