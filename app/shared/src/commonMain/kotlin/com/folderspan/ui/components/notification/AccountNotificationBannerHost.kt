package com.folderspan.ui.components.notification

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.notification.accountNotificationBannerPreview
import com.folderspan.notification.openAccountNotification
import com.folderspan.pro.di.UserNotificationRuntime
import com.folderspan.pro.domain.model.AccountNotification
import com.folderspan.ui.state.main.MainState
import kotlinx.coroutines.delay
import strings.AppStrings

@Composable
fun AccountNotificationBannerHost(
    runtime: UserNotificationRuntime,
    mainState: MainState,
    modifier: Modifier = Modifier,
) {
    val snapshot by runtime.state.collectAsState()
    val notification = snapshot.banner ?: return
    LaunchedEffect(notification.id) {
        delay(6_000L)
        runtime.consumeBanner(notification.id)
    }
    AccountNotificationBanner(
        notification = notification,
        onOpen = {
            runtime.consumeBanner(notification.id)
            openAccountNotification(mainState, notification)
        },
        onDismiss = { runtime.consumeBanner(notification.id) },
        modifier = modifier,
    )
}

@Composable
internal fun AccountNotificationBanner(
    notification: AccountNotification,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val previewContent = remember(notification.content) {
        accountNotificationBannerPreview(notification.content)
    }
    Card(
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.NotificationsActive, contentDescription = null)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    notification.title.ifBlank { "FolderSpan" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    previewContent,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = AppStrings.ui_notification_dismiss)
            }
        }
    }
}
