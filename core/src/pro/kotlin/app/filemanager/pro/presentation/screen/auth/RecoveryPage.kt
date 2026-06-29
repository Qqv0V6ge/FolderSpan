package app.filemanager.pro.presentation.screen.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Password
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.filemanager.pro.core.ui.components.AuthStatusTone
import app.filemanager.pro.core.ui.components.ProSnackbarEffect
import app.filemanager.pro.core.ui.components.ProSnackbarHost
import app.filemanager.pro.core.ui.components.proSnackbarPrompt
import app.filemanager.pro.presentation.component.*

@Composable
fun RecoveryPage(
    modifier: Modifier = Modifier,
    state: RecoveryUiState,
    onEvent: (RecoveryEvent) -> Unit,
    onNavigateBack: () -> Unit = {},
    onNavigateToLogin: () -> Unit = {},
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarPrompt = proSnackbarPrompt(
        message = state.errorMessage,
        tone = AuthStatusTone.Error,
    ) ?: proSnackbarPrompt(
        message = state.successMessage,
        tone = AuthStatusTone.Success,
    ) ?: proSnackbarPrompt(
        message = state.infoMessage,
        tone = AuthStatusTone.Info,
    )
    ProSnackbarEffect(
        hostState = snackbarHostState,
        prompt = snackbarPrompt,
    )

    Box(modifier = modifier.fillMaxSize()) {
        FeatureFormScaffold(
            modifier = Modifier.fillMaxSize(),
            scrollThreshold = 860.dp,
            navigationIcon = {
                val formEnabled = !state.isSendingCode && !state.isResettingPassword
                FeatureFormBackButton(
                    onClick = onNavigateBack,
                    enabled = formEnabled,
                )
            },
        ) { contentModifier ->
            RecoveryFormSection(
                modifier = contentModifier,
                email = state.email,
                verificationCode = state.verificationCode,
                newPassword = state.newPassword,
                confirmPassword = state.confirmPassword,
                passwordVisible = state.passwordVisible,
                confirmPasswordVisible = state.confirmPasswordVisible,
                hasRequestedCode = state.hasRequestedCode,
                isSendingCode = state.isSendingCode,
                isResettingPassword = state.isResettingPassword,
                emailFieldError = state.emailFieldError,
                verificationCodeFieldError = state.verificationCodeFieldError,
                newPasswordFieldError = state.newPasswordFieldError,
                confirmPasswordFieldError = state.confirmPasswordFieldError,
                onEmailChange = { onEvent(RecoveryEvent.EmailChanged(it)) },
                onVerificationCodeChange = { onEvent(RecoveryEvent.VerificationCodeChanged(it)) },
                onNewPasswordChange = { onEvent(RecoveryEvent.NewPasswordChanged(it)) },
                onConfirmPasswordChange = { onEvent(RecoveryEvent.ConfirmPasswordChanged(it)) },
                onPasswordVisibilityToggle = { onEvent(RecoveryEvent.TogglePasswordVisibility) },
                onConfirmPasswordVisibilityToggle = { onEvent(RecoveryEvent.ToggleConfirmPasswordVisibility) },
                onSendVerificationCode = { onEvent(RecoveryEvent.SendVerificationCode) },
                onSubmitResetPassword = { onEvent(RecoveryEvent.SubmitReset) },
                onNavigateToLogin = onNavigateToLogin,
            )
        }
        ProSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun RecoveryFormSection(
    modifier: Modifier = Modifier,
    email: String,
    verificationCode: String,
    newPassword: String,
    confirmPassword: String,
    passwordVisible: Boolean,
    confirmPasswordVisible: Boolean,
    hasRequestedCode: Boolean,
    isSendingCode: Boolean,
    isResettingPassword: Boolean,
    emailFieldError: String?,
    verificationCodeFieldError: String?,
    newPasswordFieldError: String?,
    confirmPasswordFieldError: String?,
    onEmailChange: (String) -> Unit,
    onVerificationCodeChange: (String) -> Unit,
    onNewPasswordChange: (String) -> Unit,
    onConfirmPasswordChange: (String) -> Unit,
    onPasswordVisibilityToggle: () -> Unit,
    onConfirmPasswordVisibilityToggle: () -> Unit,
    onSendVerificationCode: () -> Unit,
    onSubmitResetPassword: () -> Unit,
    onNavigateToLogin: () -> Unit,
) {
    val formEnabled = !isSendingCode && !isResettingPassword

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        FeatureFormHeader(
            title = if (hasRequestedCode) "修改密码" else "找回密码",
            description = if (hasRequestedCode) {
                "输入邮箱收到的验证码，并设置新的登录密码。"
            } else {
                "输入注册邮箱获取验证码，再设置新的登录密码。"
            },
        )

        if (!hasRequestedCode) {
            FeatureTextField(
                label = "邮箱",
                value = email,
                onValueChange = onEmailChange,
                placeholder = "name@example.com",
                keyboardType = KeyboardType.Email,
                leadingIcon = Icons.Filled.Email,
                errorMessage = emailFieldError,
                enabled = formEnabled,
            )

            FeatureSubmitButton(
                text = if (isSendingCode) "发送中..." else "发送验证码",
                onClick = onSendVerificationCode,
                enabled = formEnabled,
            )

            FeatureHintPanel(
                text = "验证码会发送到你注册时使用的邮箱。",
                iconSize = 16.dp,
            )
        }

        if (hasRequestedCode) {
            FeatureTextField(
                label = "验证码",
                value = verificationCode,
                onValueChange = onVerificationCodeChange,
                placeholder = "输入 6 位数字验证码",
                keyboardType = KeyboardType.Number,
                leadingIcon = Icons.Filled.Password,
                errorMessage = verificationCodeFieldError,
                enabled = formEnabled,
            )

            FeaturePasswordField(
                label = "新密码",
                placeholder = "至少 8 位",
                password = newPassword,
                passwordVisible = passwordVisible,
                onPasswordChange = onNewPasswordChange,
                onPasswordVisibilityToggle = onPasswordVisibilityToggle,
                errorMessage = newPasswordFieldError,
                enabled = formEnabled,
            )

            FeaturePasswordField(
                label = "确认新密码",
                placeholder = "再次输入新密码",
                password = confirmPassword,
                passwordVisible = confirmPasswordVisible,
                onPasswordChange = onConfirmPasswordChange,
                onPasswordVisibilityToggle = onConfirmPasswordVisibilityToggle,
                errorMessage = confirmPasswordFieldError,
                enabled = formEnabled,
            )

            FeatureHintPanel(
                text = "密码建议 8-20 位，需包含字母与数字。",
                iconSize = 16.dp,
            )

            FeatureSubmitButton(
                text = if (isResettingPassword) "重置中..." else "重置密码",
                onClick = onSubmitResetPassword,
                enabled = formEnabled,
            )
        }

        FeatureFullWidthTextButton(
            text = "返回登录",
            onClick = onNavigateToLogin,
            enabled = formEnabled,
        )
    }
}
