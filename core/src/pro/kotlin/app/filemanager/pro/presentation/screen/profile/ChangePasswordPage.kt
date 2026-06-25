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
fun ChangePasswordPage(
    modifier: Modifier = Modifier,
    state: ChangePasswordUiState,
    onNavigateBack: () -> Unit = {},
    onOldPasswordChange: (String) -> Unit = {},
    onNewPasswordChange: (String) -> Unit = {},
    onConfirmPasswordChange: (String) -> Unit = {},
    onOldPasswordVisibilityToggle: () -> Unit = {},
    onNewPasswordVisibilityToggle: () -> Unit = {},
    onConfirmPasswordVisibilityToggle: () -> Unit = {},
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
            title = "修改密码",
            subtitle = "单独的密码页面，避免和资料编辑混在同一屏。",
            showRefresh = false,
            isRefreshing = false,
            onRefresh = {},
            onNavigateBack = onNavigateBack,
            onLogout = onLogout
        ) { _, maxContentWidth, requestLogout ->
            EditorPageContent(
                maxContentWidth = maxContentWidth,
                isLoading = false,
                hasContent = true,
                loadingTitle = "",
                loadingSubtitle = "",
                fallbackTitle = "",
                fallbackDescription = "",
                onRetry = {},
                onLogout = requestLogout
            ) {
                PasswordEditorCard(
                    isSubmitting = state.isSubmitting,
                    oldPassword = state.oldPassword,
                    newPassword = state.newPassword,
                    confirmPassword = state.confirmPassword,
                    oldPasswordVisible = state.oldPasswordVisible,
                    newPasswordVisible = state.newPasswordVisible,
                    confirmPasswordVisible = state.confirmPasswordVisible,
                    oldPasswordFieldError = state.oldPasswordFieldError,
                    newPasswordFieldError = state.newPasswordFieldError,
                    confirmPasswordFieldError = state.confirmPasswordFieldError,
                    onOldPasswordChange = onOldPasswordChange,
                    onNewPasswordChange = onNewPasswordChange,
                    onConfirmPasswordChange = onConfirmPasswordChange,
                    onOldPasswordVisibilityToggle = onOldPasswordVisibilityToggle,
                    onNewPasswordVisibilityToggle = onNewPasswordVisibilityToggle,
                    onConfirmPasswordVisibilityToggle = onConfirmPasswordVisibilityToggle,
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
