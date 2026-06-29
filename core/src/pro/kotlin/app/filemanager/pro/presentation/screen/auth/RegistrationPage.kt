package app.filemanager.pro.presentation.screen.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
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
fun RegistrationPage(
    modifier: Modifier = Modifier,
    state: RegistrationUiState,
    onEvent: (RegistrationEvent) -> Unit,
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
    )
    ProSnackbarEffect(
        hostState = snackbarHostState,
        prompt = snackbarPrompt,
    )

    Box(modifier = modifier.fillMaxSize()) {
        FeatureFormScaffold(
            modifier = Modifier.fillMaxSize(),
            scrollThreshold = 800.dp,
            navigationIcon = {
                FeatureFormBackButton(
                    onClick = onNavigateBack,
                    enabled = !state.isSubmitting,
                )
            },
        ) { contentModifier ->
            RegistrationFormSection(
                modifier = contentModifier,
                name = state.name,
                email = state.email,
                password = state.password,
                confirmPassword = state.confirmPassword,
                passwordVisible = state.passwordVisible,
                confirmPasswordVisible = state.confirmPasswordVisible,
                agreed = state.agreed,
                isSubmitting = state.isSubmitting,
                onNameChange = { onEvent(RegistrationEvent.NameChanged(it)) },
                onEmailChange = { onEvent(RegistrationEvent.EmailChanged(it)) },
                onPasswordChange = { onEvent(RegistrationEvent.PasswordChanged(it)) },
                onConfirmPasswordChange = { onEvent(RegistrationEvent.ConfirmPasswordChanged(it)) },
                onPasswordVisibilityToggle = { onEvent(RegistrationEvent.TogglePasswordVisibility) },
                onConfirmPasswordVisibilityToggle = { onEvent(RegistrationEvent.ToggleConfirmPasswordVisibility) },
                onAgreeChange = { onEvent(RegistrationEvent.AgreementChanged(it)) },
                onSubmit = { onEvent(RegistrationEvent.Submit) },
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
private fun RegistrationFormSection(
    modifier: Modifier = Modifier,
    name: String,
    email: String,
    password: String,
    confirmPassword: String,
    passwordVisible: Boolean,
    confirmPasswordVisible: Boolean,
    agreed: Boolean,
    isSubmitting: Boolean,
    onNameChange: (String) -> Unit,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onConfirmPasswordChange: (String) -> Unit,
    onPasswordVisibilityToggle: () -> Unit,
    onConfirmPasswordVisibilityToggle: () -> Unit,
    onAgreeChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onNavigateToLogin: () -> Unit,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        FeatureFormHeader(
            title = "创建账号",
            description = "输入邮箱和密码，马上就能创建你的新账号。",
        )

        FeatureTextField(
            label = "昵称（选填）",
            value = name,
            onValueChange = onNameChange,
            placeholder = "留空时默认使用邮箱名前缀",
            keyboardType = KeyboardType.Text,
            enabled = !isSubmitting,
        )

        FeatureTextField(
            label = "邮箱",
            value = email,
            onValueChange = onEmailChange,
            placeholder = "输入常用邮箱",
            keyboardType = KeyboardType.Email,
            leadingIcon = Icons.Filled.Email,
            enabled = !isSubmitting,
        )

        FeaturePasswordField(
            label = "密码",
            placeholder = "设置登录密码",
            password = password,
            passwordVisible = passwordVisible,
            onPasswordChange = onPasswordChange,
            onPasswordVisibilityToggle = onPasswordVisibilityToggle,
            enabled = !isSubmitting,
        )

        FeaturePasswordField(
            label = "确认密码",
            placeholder = "再次输入登录密码",
            password = confirmPassword,
            passwordVisible = confirmPasswordVisible,
            onPasswordChange = onConfirmPasswordChange,
            onPasswordVisibilityToggle = onConfirmPasswordVisibilityToggle,
            enabled = !isSubmitting,
        )

        FeatureHintPanel(
            text = "密码建议 8-20 位，需包含字母与数字。",
            emphasized = true,
        )

        FeatureAgreementRow(
            checked = agreed,
            onCheckedChange = onAgreeChange,
            enabled = !isSubmitting,
        )

        FeatureSubmitButton(
            text = if (isSubmitting) "创建中..." else "创建账号",
            onClick = onSubmit,
            enabled = !isSubmitting,
        )

        FeatureAuthSwitchRow(
            prompt = "已经有账号？",
            actionLabel = "返回登录",
            onActionClick = onNavigateToLogin,
            enabled = !isSubmitting,
        )
    }
}
