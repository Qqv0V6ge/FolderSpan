package app.filemanager.pro.presentation.screen.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.filemanager.pro.core.ui.components.AuthStatusTone
import app.filemanager.pro.core.ui.components.ProSnackbarEffect
import app.filemanager.pro.core.ui.components.ProSnackbarHost
import app.filemanager.pro.core.ui.components.proSnackbarPrompt

@Composable
fun EditProfilePage(
    modifier: Modifier = Modifier,
    state: EditProfileUiState,
    onNavigateBack: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onNameChange: (String) -> Unit = {},
    onAvatarChange: (String) -> Unit = {},
    onSignatureChange: (String) -> Unit = {},
    onSubmit: () -> Unit = {},
    onLogout: () -> Unit = {},
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarPrompt = proSnackbarPrompt(
        message = state.pageErrorMessage,
        tone = AuthStatusTone.Error,
    ) ?: proSnackbarPrompt(
        message = state.feedback?.text,
        tone = state.feedback?.tone ?: AuthStatusTone.Info,
    )
    ProSnackbarEffect(
        hostState = snackbarHostState,
        prompt = snackbarPrompt,
    )

    Box(modifier = modifier.fillMaxSize()) {
        AccountEditorScaffold(
            modifier = Modifier.fillMaxSize(),
            title = "修改资料",
            subtitle = "单独的资料编辑页，专注处理昵称、头像和签名。",
            showRefresh = true,
            isRefreshing = state.isLoading,
            onRefresh = onRefresh,
            onNavigateBack = onNavigateBack,
            onLogout = onLogout
        ) { layoutMode, maxContentWidth, requestLogout ->
            EditorPageContent(
                maxContentWidth = maxContentWidth,
                isLoading = state.isLoading,
                hasContent = state.profile != null,
                loadingTitle = "正在加载资料",
                loadingSubtitle = "会先同步当前账户资料。",
                fallbackTitle = "暂时无法读取资料",
                fallbackDescription = "当前无法进入资料编辑，请先重新加载。",
                onRetry = onRefresh,
                onLogout = requestLogout
            ) {
                val currentProfile = state.profile
                if (currentProfile != null) {
                    UserProfileHeroCard(
                        profile = currentProfile,
                        layoutMode = layoutMode
                    )
                }
                ProfileEditorCard(
                    isSubmitting = state.isSubmitting,
                    name = state.name,
                    avatar = state.avatar,
                    signature = state.signature,
                    nameFieldError = state.nameFieldError,
                    onNameChange = onNameChange,
                    onAvatarChange = onAvatarChange,
                    onSignatureChange = onSignatureChange,
                    onSubmit = onSubmit
                )
            }
        }
        ProSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}
