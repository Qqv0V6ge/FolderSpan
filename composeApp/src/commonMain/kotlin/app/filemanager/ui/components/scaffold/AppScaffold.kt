package app.filemanager.ui.components.scaffold

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.filemanager.ui.components.banner.MaterialBanner
import app.filemanager.ui.notification.isRequestNotification
import app.filemanager.ui.screen.main.NotificationDetailScreen
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.state.main.NotificationState
import app.filemanager.ui.state.main.NotificationType
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingActionButton: (@Composable () -> Unit)? = null,
    floatingActionButtonPosition: FabPosition = FabPosition.End,
    containerColor: Color = MaterialTheme.colorScheme.background,
    contentColor: Color = contentColorFor(containerColor),
    contentWindowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
    content: @Composable (PaddingValues) -> Unit
) {
    val notificationState = koinInject<NotificationState>()
    val mainState = koinInject<MainState>()
    var ignoredBannerIds by remember { mutableStateOf(setOf<Long>()) }

    val revision = notificationState.revision
    val existingNotificationIds = remember(revision) {
        notificationState.notifications.map { it.id }.toSet()
    }
    LaunchedEffect(existingNotificationIds) {
        ignoredBannerIds = ignoredBannerIds.intersect(existingNotificationIds)
    }
    val latestUnread = remember(revision) {
        notificationState.notifications
            .filter { !it.isRead && it.isRequestNotification() }
            .maxByOrNull { it.timestamp }
    }
    val showBanner = latestUnread != null && latestUnread.id !in ignoredBannerIds
    val hasBanner = showBanner
    val hasFloatingContent = floatingActionButton != null || hasBanner
    val effectiveFabPosition = if (hasBanner) FabPosition.Center else floatingActionButtonPosition

    Scaffold(
        modifier = modifier,
        topBar = topBar,
        bottomBar = bottomBar,
        snackbarHost = snackbarHost,
        floatingActionButtonPosition = effectiveFabPosition,
        containerColor = containerColor,
        contentColor = contentColor,
        contentWindowInsets = contentWindowInsets,
        floatingActionButton = {
            if (hasFloatingContent) {
                Column(
                    modifier = if (hasBanner) {
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    } else {
                        Modifier
                    },
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (floatingActionButton != null) {
                        floatingActionButton()
                    }
                    if (showBanner) {
                        val bannerNotification = latestUnread!!
                        val iconTint = when (bannerNotification.type) {
                            NotificationType.Info -> MaterialTheme.colorScheme.primary
                            NotificationType.Warning -> MaterialTheme.colorScheme.tertiary
                            NotificationType.Error -> MaterialTheme.colorScheme.error
                            NotificationType.Success -> MaterialTheme.colorScheme.primary
                            NotificationType.Promotion -> MaterialTheme.colorScheme.secondary
                        }
                        BoxWithConstraints(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            val bannerModifier = if (maxWidth > 1024.dp) {
                                Modifier.width(1024.dp)
                            } else {
                                Modifier.fillMaxWidth()
                            }
                            MaterialBanner(
                                modifier = bannerModifier,
                                title = bannerNotification.title,
                                message = bannerNotification.message,
                                icon = bannerNotification.getIcon(),
                                iconTint = iconTint,
                                iconBackground = iconTint.copy(alpha = 0.2f),
                                onActionClick = {
                                    mainState.requestOpenScreen(NotificationDetailScreen(bannerNotification))
                                },
                                onDismiss = {
                                    ignoredBannerIds = ignoredBannerIds + bannerNotification.id
                                }
                            )
                        }
                    }
                }
            }
        },
        content = content
    )
}
