package com.folderspan.ui.screen.main

import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.AppRoutePayloadStore
import com.folderspan.ui.navigation.MutableAppNavigator
import com.folderspan.ui.state.main.Notification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NotificationScreenNavigationTest {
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
}
