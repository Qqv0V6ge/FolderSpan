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
fun LoginPage(
    modifier: Modifier = Modifier,
    state: LoginUiState,
    onEvent: (LoginEvent) -> Unit,
    onNavigateBack: () -> Unit = {},
    onNavigateToRegistration: () -> Unit = {},
    onNavigateToRecovery: () -> Unit = {},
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
            scrollThreshold = 760.dp,
            navigationIcon = {
                FeatureFormBackButton(
                    onClick = onNavigateBack,
                    enabled = !state.isSubmitting,
                )
            },
        ) { contentModifier ->
            LoginFormSection(
                modifier = contentModifier,
                email = state.email,
                password = state.password,
                passwordVisible = state.passwordVisible,
                agreed = state.agreed,
                isSubmitting = state.isSubmitting,
                onEmailChange = { onEvent(LoginEvent.EmailChanged(it)) },
                onPasswordChange = { onEvent(LoginEvent.PasswordChanged(it)) },
                onPasswordVisibilityToggle = { onEvent(LoginEvent.TogglePasswordVisibility) },
                onAgreeChange = { onEvent(LoginEvent.AgreementChanged(it)) },
                onSubmit = { onEvent(LoginEvent.Submit) },
                onNavigateToRegistration = onNavigateToRegistration,
                onNavigateToRecovery = onNavigateToRecovery,
            )
        }
        ProSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun LoginFormSection(
    modifier: Modifier = Modifier,
    email: String,
    password: String,
    passwordVisible: Boolean,
    agreed: Boolean,
    isSubmitting: Boolean,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onPasswordVisibilityToggle: () -> Unit,
    onAgreeChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onNavigateToRegistration: () -> Unit,
    onNavigateToRecovery: () -> Unit,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        FeatureFormHeader(
            title = "登录账号",
            description = "输入邮箱和密码，继续访问你的个人空间。",
        )

        FeatureTextField(
            label = "邮箱",
            value = email,
            onValueChange = onEmailChange,
            placeholder = "name@example.com",
            keyboardType = KeyboardType.Email,
            leadingIcon = Icons.Filled.Email,
            enabled = !isSubmitting,
        )

        FeaturePasswordField(
            label = "密码",
            placeholder = "请输入你的密码",
            password = password,
            passwordVisible = passwordVisible,
            onPasswordChange = onPasswordChange,
            onPasswordVisibilityToggle = onPasswordVisibilityToggle,
            enabled = !isSubmitting,
        )

        FeatureAgreementRow(
            checked = agreed,
            onCheckedChange = onAgreeChange,
            enabled = !isSubmitting,
        )

        FeatureSubmitButton(
            text = if (isSubmitting) "登录中..." else "登录",
            onClick = onSubmit,
            enabled = !isSubmitting,
        )

        FeatureFullWidthTextButton(
            text = "忘记密码？",
            onClick = onNavigateToRecovery,
            enabled = !isSubmitting,
        )

        FeatureAuthSwitchRow(
            prompt = "还没有账号？",
            actionLabel = "立即注册",
            onActionClick = onNavigateToRegistration,
            enabled = !isSubmitting,
        )
    }
}
