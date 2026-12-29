package com.folderspan.notification

import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.screen.main.NotificationScreen
import com.folderspan.ui.screen.settings.PermissionSettingsScreen
import com.folderspan.ui.screen.settings.SettingsScreen

internal val appNotificationRouteRegistry = NotificationRouteRegistry(
    AppNotificationRouteScreenFactory(),
)

internal class AppNotificationRouteScreenFactory : NotificationRouteScreenFactory {
    override fun feedbackTickets(ticketUuid: String?): AppScreenRoute = NotificationScreen()
    fun feedbackForm(): AppScreenRoute = NotificationScreen()
    override fun notificationCenter(): AppScreenRoute = NotificationScreen()
    override fun userProfile(): AppScreenRoute = NotificationScreen()
    override fun personalSettings(): AppScreenRoute = NotificationScreen()
    override fun permissionSettings(): AppScreenRoute = PermissionSettingsScreen()
    override fun settings(): AppScreenRoute = SettingsScreen()
}
