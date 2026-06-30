package app.filemanager.pro.presentation.screen.profile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.filemanager.PlatformType
import app.filemanager.data.main.device.DeviceType
import app.filemanager.extensions.DeviceIcon
import app.filemanager.pro.core.ui.components.AuthStatusTone
import app.filemanager.pro.core.ui.components.ProSnackbarEffect
import app.filemanager.pro.core.ui.components.ProSnackbarHost
import app.filemanager.pro.core.ui.components.proSnackbarPrompt
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

private const val DeleteTargetConfirmationText = "确认删除"

private fun SectionFeedback?.toProSnackbarPrompt() =
    proSnackbarPrompt(
        message = this?.text,
        tone = this?.tone ?: AuthStatusTone.Info,
    )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserProfilePage(
    modifier: Modifier = Modifier,
    state: UserProfileUiState,
    onNavigateBack: () -> Unit = {},
    onNavigateToLoginDevices: () -> Unit = {},
    onNavigateToEditProfile: () -> Unit = {},
    onNavigateToChangePassword: () -> Unit = {},
    onNavigateToPersonalSettings: () -> Unit = {},
    onRefreshAll: () -> Unit = {},
    onLogout: () -> Unit = {},
) {
    var isLogoutConfirmationVisible by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarPrompt = proSnackbarPrompt(
        message = state.pageErrorMessage,
        tone = AuthStatusTone.Error,
    )

    val requestLogout = { isLogoutConfirmationVisible = true }
    val confirmLogout: () -> Unit = {
        isLogoutConfirmationVisible = false
        onLogout()
    }

    ProSnackbarEffect(
        hostState = snackbarHostState,
        prompt = snackbarPrompt,
    )

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = {
            ProSnackbarHost(hostState = snackbarHostState)
        },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                },
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "我的账号",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "管理资料、密码和登录设备",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = requestLogout) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = "退出登录"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.surface)
        ) {
            val layoutMode = resolveUserProfileLayoutMode(DpSize(maxWidth, maxHeight))
            val maxContentWidth = when (layoutMode) {
                UserProfileLayoutMode.Compact -> 620.dp
                UserProfileLayoutMode.Medium -> 1080.dp
                UserProfileLayoutMode.Expanded -> 1260.dp
            }
            val horizontalPadding = when (layoutMode) {
                UserProfileLayoutMode.Compact -> 20.dp
                UserProfileLayoutMode.Medium -> 28.dp
                UserProfileLayoutMode.Expanded -> 40.dp
            }
            val verticalPadding = when (layoutMode) {
                UserProfileLayoutMode.Compact -> 20.dp
                UserProfileLayoutMode.Medium -> 28.dp
                UserProfileLayoutMode.Expanded -> 34.dp
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = horizontalPadding, vertical = verticalPadding),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                UserProfileContent(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = maxContentWidth),
                    layoutMode = layoutMode,
                    profile = state.profile,
                    hasCheckedProfileCache = state.hasCheckedProfileCache,
                    isRefreshingPage = state.isRefreshingPage,
                    onRefreshAll = onRefreshAll,
                    onNavigateToLoginDevices = onNavigateToLoginDevices,
                    onNavigateToEditProfile = onNavigateToEditProfile,
                    onNavigateToChangePassword = onNavigateToChangePassword,
                    onNavigateToPersonalSettings = onNavigateToPersonalSettings,
                    onLogout = requestLogout
                )
            }

            if (isLogoutConfirmationVisible) {
                LogoutConfirmationDialog(
                    onDismiss = { isLogoutConfirmationVisible = false },
                    onConfirm = confirmLogout
                )
            }
        }
    }
}

@Composable
fun LoginDevicesPage(
    modifier: Modifier = Modifier,
    state: UserProfileUiState,
    currentDeviceKey: String,
    onNavigateBack: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onRemoveDevice: (Long, Boolean) -> Unit = { _, _ -> },
    onLogout: () -> Unit = {},
) {
    var devicePendingRemoval by remember { mutableStateOf<UserDeviceViewData?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarPrompt = proSnackbarPrompt(
        message = state.pageErrorMessage,
        tone = AuthStatusTone.Error,
    ) ?: state.devicesFeedback.toProSnackbarPrompt()
        ?: if (state.isRefreshingPage && state.devices.isNotEmpty()) {
            proSnackbarPrompt(
                message = "正在更新登录设备...",
                tone = AuthStatusTone.Info,
            )
        } else {
            null
        }

    ProSnackbarEffect(
        hostState = snackbarHostState,
        prompt = snackbarPrompt,
    )

    Box(modifier = modifier.fillMaxSize()) {
        AccountEditorScaffold(
            modifier = Modifier.fillMaxSize(),
            title = "设备管理",
            subtitle = "查看哪些设备正在使用你的账号。",
            showRefresh = true,
            isRefreshing = state.isRefreshingPage,
            onRefresh = onRefresh,
            onNavigateBack = onNavigateBack,
            onLogout = onLogout
        ) { _, maxContentWidth, requestLogout ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = maxContentWidth),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                when (
                    resolveLoginDevicesContentMode(
                        hasDevices = state.devices.isNotEmpty(),
                        isRefreshingPage = state.isRefreshingPage,
                        hasPageError = state.pageErrorMessage != null,
                    )
                ) {
                    LoginDevicesContentMode.Loading -> {
                        UserProfileLoadingCard(
                            title = "正在读取登录设备",
                            subtitle = "正在同步账户登录设备，请稍候。",
                            loadingText = "正在读取设备..."
                        )
                    }

                    LoginDevicesContentMode.Fallback -> {
                        UserProfileFallbackCard(
                            title = "暂时无法读取登录设备",
                            description = "当前没有拿到可展示的设备记录，请稍后重试。",
                            primaryLabel = "重新加载",
                            onPrimary = onRefresh,
                            secondaryLabel = "退出登录",
                            onSecondary = requestLogout
                        )
                    }

                    LoginDevicesContentMode.Content -> {
                        DeviceListCard(
                            devices = state.devices,
                            total = state.deviceTotal,
                            currentDeviceKey = currentDeviceKey,
                            removingDeviceIds = state.removingDeviceIds,
                            onRemoveDeviceRequest = { devicePendingRemoval = it }
                        )
                    }
                }
            }
        }

        ProSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    devicePendingRemoval?.let { device ->
        RemoveDeviceConfirmationDialog(
            device = device,
            onDismiss = { devicePendingRemoval = null },
            onConfirm = {
                devicePendingRemoval = null
                onRemoveDevice(device.id, device.deviceKey == currentDeviceKey)
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountEditorScaffold(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String,
    showRefresh: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onNavigateBack: () -> Unit,
    onLogout: () -> Unit,
    content: @Composable (UserProfileLayoutMode, Dp, () -> Unit) -> Unit,
) {
    var isLogoutConfirmationVisible by remember { mutableStateOf(false) }
    val requestLogout = { isLogoutConfirmationVisible = true }
    val confirmLogout: () -> Unit = {
        isLogoutConfirmationVisible = false
        onLogout()
    }

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                },
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (showRefresh) {
                        IconButton(onClick = onRefresh, enabled = !isRefreshing) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "刷新"
                            )
                        }
                    }
                    IconButton(onClick = requestLogout) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = "退出登录"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.surface)
        ) {
            val layoutMode = resolveUserProfileLayoutMode(DpSize(maxWidth, maxHeight))
            val maxContentWidth = when (layoutMode) {
                UserProfileLayoutMode.Compact -> 620.dp
                UserProfileLayoutMode.Medium -> 940.dp
                UserProfileLayoutMode.Expanded -> 1080.dp
            }
            val horizontalPadding = when (layoutMode) {
                UserProfileLayoutMode.Compact -> 20.dp
                UserProfileLayoutMode.Medium -> 28.dp
                UserProfileLayoutMode.Expanded -> 40.dp
            }
            val verticalPadding = when (layoutMode) {
                UserProfileLayoutMode.Compact -> 20.dp
                UserProfileLayoutMode.Medium -> 28.dp
                UserProfileLayoutMode.Expanded -> 34.dp
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = horizontalPadding, vertical = verticalPadding),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                content(layoutMode, maxContentWidth, requestLogout)
            }

            if (isLogoutConfirmationVisible) {
                LogoutConfirmationDialog(
                    onDismiss = { isLogoutConfirmationVisible = false },
                    onConfirm = confirmLogout
                )
            }
        }
    }
}

@Composable
internal fun EditorPageContent(
    maxContentWidth: Dp,
    isLoading: Boolean,
    hasContent: Boolean,
    loadingTitle: String,
    loadingSubtitle: String,
    fallbackTitle: String,
    fallbackDescription: String,
    onRetry: () -> Unit,
    onLogout: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = maxContentWidth),
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        when {
            isLoading && !hasContent -> {
                UserProfileLoadingCard(
                    title = loadingTitle,
                    subtitle = loadingSubtitle,
                    loadingText = "页面正在准备..."
                )
            }

            !hasContent -> {
                UserProfileFallbackCard(
                    title = fallbackTitle,
                    description = fallbackDescription,
                    primaryLabel = "重新加载",
                    onPrimary = onRetry,
                    secondaryLabel = "退出登录",
                    onSecondary = onLogout
                )
            }

            else -> content()
        }
    }
}

@Composable
private fun UserProfileContent(
    modifier: Modifier,
    layoutMode: UserProfileLayoutMode,
    profile: UserProfileViewData?,
    hasCheckedProfileCache: Boolean,
    isRefreshingPage: Boolean,
    onRefreshAll: () -> Unit,
    onNavigateToLoginDevices: () -> Unit,
    onNavigateToEditProfile: () -> Unit,
    onNavigateToChangePassword: () -> Unit,
    onNavigateToPersonalSettings: () -> Unit,
    onLogout: () -> Unit,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        when (resolveUserProfileContentMode(profile != null, hasCheckedProfileCache, isRefreshingPage)) {
            UserProfileContentMode.WaitingForCache -> Unit

            UserProfileContentMode.Requesting -> {
                UserProfileLoadingCard(
                    title = "正在读取资料",
                    subtitle = "正在读取你的账号资料，请稍候。",
                    loadingText = "正在读取资料..."
                )
            }

            UserProfileContentMode.Fallback -> {
                UserProfileFallbackCard(
                    title = "暂时无法读取资料",
                    description = "当前没有可显示的资料，请稍后重试。",
                    primaryLabel = "重新加载",
                    onPrimary = onRefreshAll,
                    secondaryLabel = "退出登录",
                    onSecondary = onLogout
                )
            }

            UserProfileContentMode.Content -> {
                profile?.let { currentProfile ->
                    UserProfileHeroCard(
                        profile = currentProfile,
                        layoutMode = layoutMode,
                        onNavigateToEditProfile = onNavigateToEditProfile
                    )

                    UserProfileActionCard(
                        onNavigateToLoginDevices = onNavigateToLoginDevices,
                        onNavigateToChangePassword = onNavigateToChangePassword,
                        onNavigateToPersonalSettings = onNavigateToPersonalSettings,
                        onLogout = onLogout
                    )
                }
            }
        }
    }
}

@Composable
private fun RemoveDeviceConfirmationDialog(
    device: UserDeviceViewData,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确认移除设备？") },
        text = {
            Text(
                text = "这是一项敏感操作。移除后，设备“${device.deviceName}”需要重新登录才能继续访问账户。请确认这不是你正在使用或仍然信任的设备。",
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text("确认移除")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun LogoutConfirmationDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确认退出登录？") },
        text = {
            Text(
                text = "退出后需要重新登录才能继续访问账户和文件管理功能。",
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text("确认退出")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
internal fun UserProfileHeroCard(
    profile: UserProfileViewData,
    layoutMode: UserProfileLayoutMode,
    onNavigateToEditProfile: (() -> Unit)? = null,
) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    brush = Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.surface,
                            MaterialTheme.colorScheme.secondaryContainer,
                        )
                    )
                )
                .padding(22.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ProfileAvatar(
                        label = profile.initials(),
                        size = if (layoutMode == UserProfileLayoutMode.Expanded) 96.dp else 82.dp
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = profile.name,
                            style = if (layoutMode == UserProfileLayoutMode.Expanded) {
                                MaterialTheme.typography.headlineLarge
                            } else {
                                MaterialTheme.typography.headlineMedium
                            },
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = profile.email,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (onNavigateToEditProfile != null) {
                        IconButton(onClick = onNavigateToEditProfile) {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = "进入资料编辑页",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProfileEditorCard(
    modifier: Modifier = Modifier,
    isSubmitting: Boolean,
    name: String,
    avatar: String,
    signature: String,
    nameFieldError: String?,
    onNameChange: (String) -> Unit,
    onAvatarChange: (String) -> Unit,
    onSignatureChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    SettingsSectionCard(
        modifier = modifier,
        title = "个人资料",
        subtitle = "可以更新昵称、头像图片链接和个性签名。"
    ) {
        SettingsTextField(
            label = "昵称",
            value = name,
            onValueChange = onNameChange,
            placeholder = "输入新的昵称",
            leadingIcon = Icons.Filled.Edit,
            errorMessage = nameFieldError,
            enabled = !isSubmitting
        )

        SettingsTextField(
            label = "头像地址",
            value = avatar,
            onValueChange = onAvatarChange,
            placeholder = "https://example.com/avatar.png",
            leadingIcon = Icons.Filled.Image,
            enabled = !isSubmitting
        )

        SettingsTextField(
            label = "个性签名",
            value = signature,
            onValueChange = onSignatureChange,
            placeholder = "写一句你想展示的话",
            leadingIcon = Icons.Filled.Edit,
            enabled = !isSubmitting,
            singleLine = false,
            minLines = 3
        )

        Button(
            onClick = onSubmit,
            enabled = !isSubmitting,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp),
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Text(if (isSubmitting) "保存中..." else "保存资料")
        }
    }
}

@Composable
internal fun PasswordEditorCard(
    modifier: Modifier = Modifier,
    isSubmitting: Boolean,
    oldPassword: String,
    newPassword: String,
    confirmPassword: String,
    oldPasswordVisible: Boolean,
    newPasswordVisible: Boolean,
    confirmPasswordVisible: Boolean,
    oldPasswordFieldError: String?,
    newPasswordFieldError: String?,
    confirmPasswordFieldError: String?,
    onOldPasswordChange: (String) -> Unit,
    onNewPasswordChange: (String) -> Unit,
    onConfirmPasswordChange: (String) -> Unit,
    onOldPasswordVisibilityToggle: () -> Unit,
    onNewPasswordVisibilityToggle: () -> Unit,
    onConfirmPasswordVisibilityToggle: () -> Unit,
    onSubmit: () -> Unit,
) {
    SettingsSectionCard(
        modifier = modifier,
        title = "设置新密码",
        subtitle = "输入当前密码后，就可以换成新的登录密码。"
    ) {
        SettingsPasswordField(
            label = "旧密码",
            value = oldPassword,
            onValueChange = onOldPasswordChange,
            placeholder = "输入当前密码",
            visible = oldPasswordVisible,
            onVisibilityToggle = onOldPasswordVisibilityToggle,
            errorMessage = oldPasswordFieldError,
            enabled = !isSubmitting
        )

        SettingsPasswordField(
            label = "新密码",
            value = newPassword,
            onValueChange = onNewPasswordChange,
            placeholder = "至少 8 位",
            visible = newPasswordVisible,
            onVisibilityToggle = onNewPasswordVisibilityToggle,
            errorMessage = newPasswordFieldError,
            enabled = !isSubmitting
        )

        SettingsPasswordField(
            label = "确认新密码",
            value = confirmPassword,
            onValueChange = onConfirmPasswordChange,
            placeholder = "再次输入新密码",
            visible = confirmPasswordVisible,
            onVisibilityToggle = onConfirmPasswordVisibilityToggle,
            errorMessage = confirmPasswordFieldError,
            enabled = !isSubmitting
        )

        Button(
            onClick = onSubmit,
            enabled = !isSubmitting,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp),
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Text(if (isSubmitting) "更新中..." else "更新密码")
        }
    }
}

@Composable
private fun DeviceListCard(
    devices: List<UserDeviceViewData>,
    total: Int,
    currentDeviceKey: String,
    removingDeviceIds: Set<Long>,
    onRemoveDeviceRequest: (UserDeviceViewData) -> Unit,
) {
    SettingsSectionCard(
        title = "已登录的设备",
        subtitle = "当前共 $total 台设备，移除前会要求确认以避免误操作。",
        contentSlotHorizontalPadding = 0.dp
    ) {
        if (devices.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.extraLarge
                    )
                    .padding(18.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "当前没有可展示的设备记录。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                devices.forEach { device ->
                    DeviceRowCard(
                        device = device,
                        isCurrentDevice = device.deviceKey == currentDeviceKey,
                        isRemoving = device.id in removingDeviceIds,
                        onRemove = { onRemoveDeviceRequest(device) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceRowCard(
    device: UserDeviceViewData,
    isCurrentDevice: Boolean,
    isRemoving: Boolean,
    onRemove: () -> Unit,
) {
    val actionContentDescription = if (isRemoving) "移除中" else "移除"

    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.extraLarge
            ),
        leadingContent = {
            ProfileListLeadingSlot {
                PlatformType.DeviceIcon(
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
            }
        },
        headlineContent = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = device.deviceName,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isCurrentDevice) {
                    Box(
                        modifier = Modifier
                            .background(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = MaterialTheme.shapes.large
                            )
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "当前设备",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        },
        supportingContent = {
            Text(
                text = loginDeviceSupportingText(device),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        trailingContent = {
            ProfileListTrailingAction(
                icon = Icons.Filled.DeleteOutline,
                contentDescription = actionContentDescription,
                enabled = !isRemoving,
                onClick = onRemove
            )
        }
    )
}

@Composable
private fun UserProfileActionCard(
    onNavigateToLoginDevices: () -> Unit,
    onNavigateToChangePassword: () -> Unit,
    onNavigateToPersonalSettings: () -> Unit,
    onLogout: () -> Unit,
) {
    SettingsSectionCard(
        title = "快捷操作",
        subtitle = "用于处理账号安全、个性化设置和退出登录。",
        contentSlotHorizontalPadding = 0.dp
    ) {
        QuickActionListItem(
            icon = Icons.Filled.Devices,
            title = "登录设备",
            subtitle = "查看并管理当前账户已登录的设备。",
            contentDescription = "进入登录设备页",
            onClick = onNavigateToLoginDevices
        )
        QuickActionListItem(
            icon = Icons.Filled.Lock,
            title = "密码管理",
            subtitle = "进入独立页面更新登录密码。",
            contentDescription = "进入修改密码页",
            onClick = onNavigateToChangePassword
        )
        QuickActionListItem(
            icon = Icons.Filled.Settings,
            title = "偏好设置",
            subtitle = "把其他设备上的偏好设置复制到这台设备。",
            contentDescription = "进入个性化设置页",
            onClick = onNavigateToPersonalSettings
        )
        QuickActionListItem(
            icon = Icons.AutoMirrored.Filled.Logout,
            title = "退出登录",
            subtitle = "退出后需要重新登录。",
            contentDescription = "退出登录",
            onClick = onLogout
        )
    }
}

@Composable
private fun QuickActionListItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.extraLarge
            ),
        leadingContent = {
            ProfileListLeadingSlot {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        },
        headlineContent = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        supportingContent = {
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        trailingContent = {
            ProfileListTrailingAction(
                icon = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = contentDescription
            )
        }
    )
}

@Composable
internal fun PersonalSettingsTargetListCard(
    targets: List<SettingTargetViewData>,
    total: Int,
    activeRequestHeaderDeviceKey: String? = null,
    isActionSubmitting: Boolean = false,
    onUseTargetRequest: (SettingTargetViewData) -> Unit = {},
    onCancelUseTargetRequest: () -> Unit = {},
    onCopyTargetRequest: (SettingTargetViewData) -> Unit = {},
    onDeleteTargetRequest: (SettingTargetViewData) -> Unit = {},
) {
    SettingsSectionCard(
        title = "可用设置",
        subtitle = "当前共 $total 份设置，可选择复制到这台设备。",
        contentSlotHorizontalPadding = 0.dp
    ) {
        if (targets.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.extraLarge
                    )
                    .padding(18.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "暂无可复制的设置。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                targets.forEach { target ->
                    PersonalSettingsTargetRow(
                        target = target,
                        isTargetInUse = target.isUsingRequestHeader(activeRequestHeaderDeviceKey),
                        actionsEnabled = !isActionSubmitting,
                        onUse = { onUseTargetRequest(target) },
                        onCancelUse = onCancelUseTargetRequest,
                        onCopy = { onCopyTargetRequest(target) },
                        onDelete = { onDeleteTargetRequest(target) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PersonalSettingsTargetRow(
    target: SettingTargetViewData,
    isTargetInUse: Boolean = false,
    actionsEnabled: Boolean = true,
    onUse: () -> Unit = {},
    onCancelUse: () -> Unit = {},
    onCopy: () -> Unit = {},
    onDelete: () -> Unit = {},
) {
    var isMenuExpanded by remember { mutableStateOf(false) }

    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.extraLarge
            ),
        leadingContent = {
            ProfileListLeadingSlot {
                target.subType.toSettingTargetDeviceType().DeviceIcon(
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
            }
        },
        headlineContent = {
            Text(
                text = target.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                settingTargetSupportingText(target)?.let { supportingText ->
                    Text(
                        text = supportingText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                target.description?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        trailingContent = {
            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center
            ) {
                IconButton(
                    onClick = { isMenuExpanded = true },
                    enabled = actionsEnabled
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = "更多操作"
                    )
                }
                DropdownMenu(
                    expanded = isMenuExpanded,
                    onDismissRequest = { isMenuExpanded = false }
                ) {
                    if (isTargetInUse) {
                        DropdownMenuItem(
                            text = { Text(PersonalSettingsTargetMenuLabelCancelUse) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.LinkOff,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                isMenuExpanded = false
                                onCancelUse()
                            }
                        )
                    } else {
                        DropdownMenuItem(
                            text = { Text(PersonalSettingsTargetMenuLabelUse) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Link,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                isMenuExpanded = false
                                onUse()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(PersonalSettingsTargetMenuLabelCopy) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            isMenuExpanded = false
                            onCopy()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(PersonalSettingsTargetMenuLabelDelete) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            isMenuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    )
}

@Composable
internal fun DeleteTargetSettingsDialog(
    target: SettingTargetViewData,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    var confirmationText by remember(target.id) { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = {
            if (!isSubmitting) {
                onDismiss()
            }
        },
        title = { Text("确认删除设置？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "将删除“${target.name}”下的全部个性化设置。此操作无法撤销。",
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = confirmationText,
                    onValueChange = { confirmationText = it },
                    enabled = !isSubmitting,
                    singleLine = true,
                    label = { Text("输入“$DeleteTargetConfirmationText”") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = confirmationText == DeleteTargetConfirmationText && !isSubmitting
            ) {
                Text(if (isSubmitting) "正在删除..." else "确认删除")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                enabled = !isSubmitting
            ) {
                Text("取消")
            }
        }
    )
}

internal enum class UserProfileContentMode {
    WaitingForCache,
    Requesting,
    Fallback,
    Content,
}

internal fun resolveUserProfileContentMode(
    hasProfile: Boolean,
    hasCheckedProfileCache: Boolean,
    isRefreshingPage: Boolean,
): UserProfileContentMode =
    when {
        hasProfile -> UserProfileContentMode.Content
        !hasCheckedProfileCache -> UserProfileContentMode.WaitingForCache
        isRefreshingPage -> UserProfileContentMode.Requesting
        else -> UserProfileContentMode.Fallback
    }

internal enum class LoginDevicesContentMode {
    Loading,
    Fallback,
    Content,
}

internal fun resolveLoginDevicesContentMode(
    hasDevices: Boolean,
    isRefreshingPage: Boolean,
    hasPageError: Boolean,
): LoginDevicesContentMode =
    when {
        hasDevices -> LoginDevicesContentMode.Content
        isRefreshingPage -> LoginDevicesContentMode.Loading
        hasPageError -> LoginDevicesContentMode.Fallback
        else -> LoginDevicesContentMode.Content
    }

@Composable
private fun ProfileListLeadingSlot(
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier.size(44.dp),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
private fun ProfileListTrailingAction(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    Box(
        modifier = Modifier.size(48.dp),
        contentAlignment = Alignment.Center
    ) {
        if (onClick == null) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription
            )
        } else {
            IconButton(
                onClick = onClick,
                enabled = enabled
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription
                )
            }
        }
    }
}

@Composable
internal fun UserProfileLoadingCard(
    title: String = "正在拉取档案",
    subtitle: String = "第一次进入时会同步资料和设备列表。",
    loadingText: String = "账户数据同步中...",
) {
    SettingsSectionCard(
        title = title,
        subtitle = subtitle
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
                .background(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.extraLarge
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = loadingText,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun UserProfileFallbackCard(
    title: String,
    description: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String,
    onSecondary: () -> Unit,
) {
    SettingsSectionCard(
        title = title,
        subtitle = description
    ) {
        Button(
            onClick = onPrimary,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp),
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Text(primaryLabel)
        }
        OutlinedButton(
            onClick = onSecondary,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp),
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Text(secondaryLabel)
        }
    }
}

@Composable
private fun SettingsSectionCard(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String,
    contentSlotHorizontalPadding: Dp = 18.dp,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = contentSlotHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector,
    errorMessage: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        isError = errorMessage != null,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        leadingIcon = {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        supportingText = errorMessage?.let { message ->
            {
                Text(message)
            }
        },
        singleLine = singleLine,
        minLines = minLines,
        shape = MaterialTheme.shapes.extraLarge
    )
}

@Composable
private fun SettingsPasswordField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    visible: Boolean,
    onVisibilityToggle: () -> Unit,
    errorMessage: String? = null,
    enabled: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        isError = errorMessage != null,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        leadingIcon = {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        trailingIcon = {
            IconButton(
                onClick = onVisibilityToggle,
                enabled = enabled
            ) {
                Icon(
                    imageVector = if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (visible) "隐藏密码" else "显示密码",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        supportingText = errorMessage?.let { message ->
            {
                Text(message)
            }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.extraLarge,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation()
    )
}

@Composable
private fun ProfileAvatar(
    label: String,
    size: Dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .background(
                brush = Brush.linearGradient(
                    listOf(
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.tertiary
                    )
                ),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onPrimary
        )
    }
}

internal fun resolveUserProfileLayoutMode(windowWidthSizeClass: WindowWidthSizeClass): UserProfileLayoutMode =
    when (windowWidthSizeClass) {
        WindowWidthSizeClass.Compact -> UserProfileLayoutMode.Compact
        WindowWidthSizeClass.Medium -> UserProfileLayoutMode.Medium
        else -> UserProfileLayoutMode.Expanded
    }

@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
private fun resolveUserProfileLayoutMode(windowSize: DpSize): UserProfileLayoutMode =
    resolveUserProfileLayoutMode(WindowSizeClass.calculateFromSize(windowSize).widthSizeClass)

private fun UserProfileViewData.initials(): String {
    val source = name.ifBlank { email }
    val first = source.trim().firstOrNull()?.toString()?.uppercase()
    return first ?: "#"
}

internal fun loginDeviceSupportingText(device: UserDeviceViewData): String =
    "登录时间：${formatDeviceLoginAt(device.createdAt)}"

internal fun settingTargetSupportingText(target: SettingTargetViewData): String? =
    target.deviceKey?.let { "可复制到这台设备" }

internal fun personalSettingsTargetMenuLabels(isTargetInUse: Boolean): List<String> =
    listOf(
        if (isTargetInUse) {
            PersonalSettingsTargetMenuLabelCancelUse
        } else {
            PersonalSettingsTargetMenuLabelUse
        },
        PersonalSettingsTargetMenuLabelCopy,
        PersonalSettingsTargetMenuLabelDelete,
    )

private fun String?.toSettingTargetDeviceType(): DeviceType =
    this?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { value -> runCatching { DeviceType.valueOf(value) }.getOrNull() }
        ?: PlatformType

private const val PersonalSettingsTargetMenuLabelUse = "使用这份设置"
private const val PersonalSettingsTargetMenuLabelCancelUse = "恢复这台设备的设置"
private const val PersonalSettingsTargetMenuLabelCopy = "复制到这台设备"
private const val PersonalSettingsTargetMenuLabelDelete = "删除这份设置"

@Suppress("DEPRECATION")
private fun formatDeviceLoginAt(createdAt: Long): String {
    if (createdAt <= 0L) return "未知"

    val epochMilliseconds = if (createdAt >= 1_000_000_000_000L) {
        createdAt
    } else {
        createdAt * 1000
    }

    return runCatching {
        val localDateTime = Instant
            .fromEpochMilliseconds(epochMilliseconds)
            .toLocalDateTime(TimeZone.currentSystemDefault())

        buildString {
            append(localDateTime.year)
            append('-')
            append(localDateTime.monthNumber.pad2())
            append('-')
            append(localDateTime.dayOfMonth.pad2())
            append(' ')
            append(localDateTime.hour.pad2())
            append(':')
            append(localDateTime.minute.pad2())
            append(':')
            append(localDateTime.second.pad2())
        }
    }.getOrElse { "未知" }
}

private fun Int.pad2(): String = toString().padStart(2, '0')
