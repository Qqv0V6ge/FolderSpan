package app.filemanager.pro.presentation.screen.auth

import app.filemanager.pro.core.common.sanitizeUserInput
import app.filemanager.pro.domain.repository.AuthRepository
import app.filemanager.pro.data.mapper.displaySuccessMessageOrNull
import app.filemanager.pro.presentation.screen.auth.AuthEffect
import app.filemanager.pro.presentation.screen.auth.LoginEvent
import app.filemanager.pro.presentation.screen.auth.LoginUiState
import app.filemanager.pro.presentation.screen.auth.validateLogin
import app.filemanager.pro.core.common.ApiResult
import app.filemanager.pro.core.datastore.SessionManager
import app.filemanager.pro.core.datastore.parseAuthSession
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LoginViewModel(
    private val repository: AuthRepository,
    private val onSessionAuthorized: suspend (String) -> Unit = {},
) : ViewModel() {
    private val _state = MutableStateFlow(
        LoginUiState(email = SessionManager.rememberedEmail().orEmpty()),
    )
    val state: StateFlow<LoginUiState> = _state
    private val effects = Channel<AuthEffect>(capacity = Channel.BUFFERED)
    val effect = effects.receiveAsFlow()

    fun onEvent(event: LoginEvent) {
        when (event) {
            is LoginEvent.EmailChanged -> updateInput { copy(email = sanitizeUserInput(event.value)) }
            is LoginEvent.PasswordChanged -> updateInput { copy(password = sanitizeUserInput(event.value)) }
            is LoginEvent.AgreementChanged -> updateInput { copy(agreed = event.value) }
            LoginEvent.TogglePasswordVisibility -> _state.update { it.copy(passwordVisible = !it.passwordVisible) }
            LoginEvent.Submit -> submit()
        }
    }

    private fun submit() {
        val current = state.value
        if (current.isSubmitting) return
        val validationMessage = validateLogin(current.email, current.password, current.agreed)
        if (validationMessage != null) {
            _state.update { it.copy(errorMessage = validationMessage, successMessage = null) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isSubmitting = true, errorMessage = null, successMessage = null) }
            when (val result = repository.login(current.email.trim(), current.password)) {
                is ApiResult.Success -> {
                    val session = parseAuthSession(result.data)
                    if (session == null) {
                        _state.update {
                            it.copy(
                                isSubmitting = false,
                                errorMessage = result.data.displaySuccessMessageOrNull()
                                    ?: "登录成功，但响应里没有 token。",
                            )
                        }
                    } else {
                        SessionManager.update(
                            session.copy(
                                userEmail = session.userEmail ?: current.email.trim(),
                            ),
                        )
                        viewModelScope.launch {
                            runCatching { onSessionAuthorized(session.accessToken) }
                        }
                        _state.update {
                            it.copy(
                                isSubmitting = false,
                                successMessage = result.data.displaySuccessMessageOrNull() ?: "登录成功。",
                            )
                        }
                        effects.send(AuthEffect.Authorized)
                    }
                }

                is ApiResult.Failure -> {
                    _state.update { it.copy(isSubmitting = false, errorMessage = result.message) }
                }
            }
        }
    }

    private fun updateInput(transform: LoginUiState.() -> LoginUiState) {
        _state.update { it.transform().copy(errorMessage = null, successMessage = null) }
    }
}
