package app.filemanager.pro.presentation.screen.auth

import app.filemanager.pro.core.common.sanitizeUserInput
import app.filemanager.pro.domain.repository.AuthRepository
import app.filemanager.pro.data.mapper.displaySuccessMessageOrNull
import app.filemanager.pro.presentation.screen.auth.AuthEffect
import app.filemanager.pro.presentation.screen.auth.RegistrationEvent
import app.filemanager.pro.presentation.screen.auth.RegistrationUiState
import app.filemanager.pro.presentation.screen.auth.validateRegistration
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

class RegistrationViewModel(
    private val repository: AuthRepository,
    private val onSessionAuthorized: suspend (String) -> Unit = {},
) : ViewModel() {
    private val _state = MutableStateFlow(RegistrationUiState())
    val state: StateFlow<RegistrationUiState> = _state
    private val effects = Channel<AuthEffect>(capacity = Channel.BUFFERED)
    val effect = effects.receiveAsFlow()

    fun onEvent(event: RegistrationEvent) {
        when (event) {
            is RegistrationEvent.NameChanged -> updateInput { copy(name = sanitizeUserInput(event.value)) }
            is RegistrationEvent.EmailChanged -> updateInput { copy(email = sanitizeUserInput(event.value)) }
            is RegistrationEvent.PasswordChanged -> updateInput { copy(password = sanitizeUserInput(event.value)) }
            is RegistrationEvent.ConfirmPasswordChanged -> updateInput { copy(confirmPassword = sanitizeUserInput(event.value)) }
            is RegistrationEvent.AgreementChanged -> updateInput { copy(agreed = event.value) }
            RegistrationEvent.TogglePasswordVisibility -> _state.update { it.copy(passwordVisible = !it.passwordVisible) }
            RegistrationEvent.ToggleConfirmPasswordVisibility -> _state.update {
                it.copy(confirmPasswordVisible = !it.confirmPasswordVisible)
            }
            RegistrationEvent.Submit -> submit()
        }
    }

    private fun submit() {
        val current = state.value
        if (current.isSubmitting) return
        val validationMessage = validateRegistration(
            name = current.name,
            email = current.email,
            password = current.password,
            confirmPassword = current.confirmPassword,
            agreed = current.agreed,
        )
        if (validationMessage != null) {
            _state.update { it.copy(errorMessage = validationMessage, successMessage = null) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isSubmitting = true, errorMessage = null, successMessage = null) }
            when (
                val result = repository.register(
                    name = current.name.ifBlank { current.email.substringBefore("@") },
                    email = current.email.trim(),
                    password = current.password,
                )
            ) {
                is ApiResult.Success -> {
                    val session = parseAuthSession(result.data)
                    if (session == null) {
                        _state.update {
                            it.copy(
                                password = "",
                                confirmPassword = "",
                                isSubmitting = false,
                                successMessage = result.data.displaySuccessMessageOrNull() ?: "注册成功，请返回登录。",
                            )
                        }
                    } else {
                        SessionManager.update(session)
                        viewModelScope.launch {
                            runCatching { onSessionAuthorized(session.accessToken) }
                        }
                        _state.update {
                            it.copy(
                                isSubmitting = false,
                                successMessage = result.data.displaySuccessMessageOrNull() ?: "注册成功，已自动登录。",
                            )
                        }
                        effects.send(AuthEffect.Authorized)
                    }
                }

                is ApiResult.Failure -> _state.update {
                    it.copy(isSubmitting = false, errorMessage = result.message)
                }
            }
        }
    }

    private fun updateInput(transform: RegistrationUiState.() -> RegistrationUiState) {
        _state.update { it.transform().copy(errorMessage = null, successMessage = null) }
    }
}
