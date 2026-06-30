package app.filemanager.pro.presentation.screen.profile

import androidx.compose.foundation.layout.*
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.pro.core.ui.components.*
import kotlinx.coroutines.launch

@Composable
fun PersonalSettingsPage(
    modifier: Modifier = Modifier,
    state: PersonalSettingsUiState,
    onNavigateBack: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onUseTarget: (SettingTargetViewData) -> Unit = {},
    onCancelUseTarget: () -> Unit = {},
    onCloneTarget: (SettingTargetViewData) -> Unit = {},
    onDeleteTarget: (SettingTargetViewData) -> Unit = {},
    onLogout: () -> Unit = {},
) {
    var targetPendingDelete by remember { mutableStateOf<SettingTargetViewData?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val snackbarPrompt = proSnackbarPrompt(
        message = state.pageErrorMessage,
        tone = AuthStatusTone.Error,
    ) ?: proSnackbarPrompt(
        message = state.feedback?.text,
        tone = state.feedback?.tone ?: AuthStatusTone.Info,
    ) ?: if (state.isLoading && state.targets.isNotEmpty()) {
        proSnackbarPrompt(
            message = "正在更新可用设置...",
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
            title = "个性化设置",
            subtitle = "把其他设备上的偏好设置复制到这台设备。",
            showRefresh = true,
            isRefreshing = state.isLoading,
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
                when {
                    state.isLoading && state.targets.isEmpty() -> {
                        UserProfileLoadingCard(
                            title = "正在查找可用设置",
                            subtitle = "会先读取可以复制到这台设备的设置。",
                            loadingText = "可用设置加载中..."
                        )
                    }

                    state.pageErrorMessage != null -> {
                        UserProfileFallbackCard(
                            title = "暂时无法读取个性化设置",
                            description = "当前没有可显示的设置，请稍后重试。",
                            primaryLabel = "重试",
                            onPrimary = onRefresh,
                            secondaryLabel = "退出登录",
                            onSecondary = requestLogout
                        )
                    }

                    else -> {
                        PersonalSettingsTargetListCard(
                            targets = state.targets,
                            total = state.targetTotal,
                            activeRequestHeaderDeviceKey = state.activeRequestHeaderDeviceKey,
                            isActionSubmitting = state.isTargetActionSubmitting,
                            onUseTargetRequest = onUseTarget,
                            onCancelUseTargetRequest = onCancelUseTarget,
                            onCopyTargetRequest = { target ->
                                scope.launch {
                                    val result = snackbarHostState.showProSnackbar(
                                        message = "把“${target.name}”复制到这台设备？",
                                        tone = AuthStatusTone.Info,
                                        actionLabel = "确认",
                                        withDismissAction = true,
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        onCloneTarget(target)
                                    }
                                }
                            },
                            onDeleteTargetRequest = { targetPendingDelete = it }
                        )
                    }
                }
            }
        }

        ProSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }

    targetPendingDelete?.let { target ->
        DeleteTargetSettingsDialog(
            target = target,
            isSubmitting = state.isTargetActionSubmitting,
            onDismiss = { targetPendingDelete = null },
            onConfirm = {
                targetPendingDelete = null
                onDeleteTarget(target)
            }
        )
    }
}
