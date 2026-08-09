package com.folderspan.notification

import com.folderspan.openUrl
import com.folderspan.pro.domain.model.AccountNotification
import com.folderspan.pro.presentation.navigation.ProFeedbackTicketsRoute
import com.folderspan.pro.presentation.navigation.ProRoutes
import com.folderspan.ui.screen.main.NotificationScreen
import com.folderspan.ui.state.main.MainState

private val supportReportPath = Regex("^/support/reports/([^/?#]+)")

fun openAccountNotification(
    mainState: MainState,
    notification: AccountNotification? = null,
    link: String? = notification?.link,
) {
    val normalizedLink = link?.trim().orEmpty()
    val ticketUuid = supportReportPath.find(normalizedLink)?.groupValues?.getOrNull(1)
    when {
        !ticketUuid.isNullOrBlank() -> mainState.requestOpenScreen(
            ProRoutes.screen(ProFeedbackTicketsRoute(ticketUuid)),
        )

        normalizedLink.startsWith("https://", ignoreCase = true) ||
            normalizedLink.startsWith("http://", ignoreCase = true) -> openUrl(normalizedLink)

        else -> mainState.requestOpenScreen(NotificationScreen())
    }
}
