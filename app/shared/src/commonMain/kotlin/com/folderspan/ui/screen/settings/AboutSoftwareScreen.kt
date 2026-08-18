package com.folderspan.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.folderspan.PlatformType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.openUrl
import com.folderspan.pro.di.AppUpdateRuntime
import com.folderspan.pro.domain.model.AppUpdate
import com.folderspan.pro.domain.model.AppUpdateSnapshot
import com.folderspan.pro.domain.model.AppUpdateStatus
import com.folderspan.ui.components.grid.GridList
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.utils.currentAppVersion
import com.folderspan.utils.httpOrHttpsUrlOrNull
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings

internal fun shouldShowAppUpdateCheck(platformType: DeviceType = PlatformType): Boolean =
    platformType != DeviceType.JS

class AboutSoftwareScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val appUpdateRuntime = koinInject<AppUpdateRuntime>()
        val snapshot by appUpdateRuntime.state.collectAsState()
        val scope = rememberCoroutineScope()

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text(AppStrings.settings_about_software_title) },
                    navigationIcon = {
                        IconButton({ navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
                        }
                    }
                )
            }
        ) { padding ->
            AboutSoftwareContent(
                version = currentAppVersion(),
                showCheck = shouldShowAppUpdateCheck(),
                snapshot = snapshot,
                onCheck = { scope.launch { appUpdateRuntime.check(notify = false) } },
                onOpenLink = { url -> openUrl(url) },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            )
        }
    }
}

@Composable
internal fun AboutSoftwareContent(
    version: String,
    showCheck: Boolean,
    snapshot: AppUpdateSnapshot,
    onCheck: () -> Unit,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val update = snapshot.update
    val openLink = update?.let { httpOrHttpsUrlOrNull(it.link) }
    GridList(modifier = modifier) {
        item {
            ListItem(
                headlineContent = { Text(AppStrings.settings_about_software_version) },
                supportingContent = { Text(version) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("about-software-version"),
            )
        }
        if (showCheck) {
            item {
                val checking = snapshot.status == AppUpdateStatus.Checking
                ListItem(
                    headlineContent = { Text(AppStrings.settings_about_software_check_updates) },
                    supportingContent = {
                        Text(aboutSoftwareStatusText(snapshot))
                    },
                    leadingContent = {
                        if (checking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = null)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("about-software-check")
                        .clickable(enabled = !checking, onClick = onCheck),
                )
            }
            if (snapshot.status == AppUpdateStatus.Newer && update != null) {
                item {
                    ListItem(
                        headlineContent = { Text(AppStrings.settings_about_software_newer_available) },
                        supportingContent = {
                            Text(aboutSoftwareUpdatePreview(update))
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("about-software-newer"),
                    )
                }
                if (openLink != null) {
                    item {
                        ListItem(
                            headlineContent = { Text(AppStrings.settings_about_software_open_link) },
                            trailingContent = {
                                Icon(
                                    Icons.Filled.OpenInNew,
                                    contentDescription = AppStrings.settings_about_software_open_link,
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("about-software-open-link")
                                .clickable { onOpenLink(openLink) },
                        )
                    }
                }
            }
            if (snapshot.status == AppUpdateStatus.Error) {
                item {
                    Text(
                        text = snapshot.errorMessage ?: AppStrings.settings_about_software_check_failed,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .testTag("about-software-error"),
                    )
                }
            }
        }
    }
}

internal fun aboutSoftwareStatusText(snapshot: AppUpdateSnapshot): String = when (snapshot.status) {
    AppUpdateStatus.Idle -> AppStrings.settings_about_software_subtitle
    AppUpdateStatus.Checking -> AppStrings.settings_about_software_checking
    AppUpdateStatus.UpToDate -> AppStrings.settings_about_software_up_to_date
    AppUpdateStatus.Newer -> AppStrings.settings_about_software_newer_available
    AppUpdateStatus.Error -> snapshot.errorMessage ?: AppStrings.settings_about_software_check_failed
}

internal fun aboutSoftwareUpdatePreview(update: AppUpdate): String =
    listOf(update.title, update.content)
        .map { item -> item.trim() }
        .filter { item -> item.isNotEmpty() }
        .joinToString("\n")
        .ifBlank { update.version }
