package com.folderspan.pro.presentation.screen.profile

import strings.AppStrings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.common.isUnauthorized
import com.folderspan.pro.core.common.normalizedAccessTokenOrNull
import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.core.ui.components.AuthStatusTone
import com.folderspan.pro.data.mapper.displaySuccessMessageOrNull
import com.folderspan.pro.data.mapper.toUserDevicesPayload
import com.folderspan.pro.data.mapper.toUserProfileViewData
import com.folderspan.pro.domain.repository.UserRepository
import com.folderspan.pro.domain.usecase.AuthorizedUserRequestExecutor
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class UserProfileViewModel(
    private val repository: UserRepository,
) : ViewModel() {
    private val executor = AuthorizedUserRequestExecutor(repository::refreshToken)
    private val _state = MutableStateFlow(UserProfileUiState())
    val state: StateFlow<UserProfileUiState> = _state
    private val effects = Channel<ProfileEffect>(capacity = Channel.BUFFERED)
    val effect = effects.receiveAsFlow()
    private var session: AuthSession? = null
    private var loadedProfileAccessToken: String? = null
    private var loadedDevicesAccessToken: String? = null
    private var sessionRevision: Long = 0L

    fun onSessionChanged(
        session: AuthSession?,
        loadProfile: Boolean = true,
    ) {
        val previousToken = currentAccessToken()
        this.session = session
        val nextToken = currentAccessToken()
        if (previousToken != nextToken) {
            sessionRevision += 1L
            loadedProfileAccessToken = null
            loadedDevicesAccessToken = null
            _state.value = UserProfileUiState()
        }
        if (loadProfile && shouldLoadProfileForAccessToken(session?.accessToken)) {
            refreshProfile(forceRefresh = false)
        }
    }

    fun refreshProfile(forceRefresh: Boolean = true) {
        val activeSession = session ?: SessionManager.currentSession()
        if (_state.value.isRefreshingPage) return
        if (!forceRefresh && !shouldLoadProfileForAccessToken(activeSession?.accessToken)) return
        val requestToken = activeSession?.accessToken.normalizedAccessTokenOrNull() ?: return
        val requestRevision = sessionRevision

        viewModelScope.launch {
            _state.update { it.copy(isRefreshingPage = true, pageErrorMessage = null) }
            loadCachedProfile(activeSession, requestRevision, requestToken)
            if (!isRequestCurrent(requestRevision, requestToken)) return@launch
            var profileRefreshSucceeded = false

            when (
                val profileResult = executor.execute(
                    session = activeSession,
                    actionLabel = AppStrings.ui_get_my_information,
                    onUnauthorized = {
                        if (isRequestCurrent(requestRevision, requestToken)) emitLoggedOut()
                    },
                ) { token ->
                    repository.me(token)
                }
            ) {
                is ApiResult.Success -> {
                    if (!isRequestCurrent(requestRevision, requestToken)) return@launch
                    val parsedProfile = profileResult.data.toUserProfileViewData()
                    if (parsedProfile == null) {
                        _state.update {
                            it.copy(
                                pageErrorMessage = AppStrings.ui_data_cannot_displayed_moment_please_try_again_later,
                            )
                        }
                    } else {
                        _state.update { it.copy(profile = parsedProfile) }
                        profileRefreshSucceeded = true
                    }
                }

                is ApiResult.Failure -> {
                    if (!isRequestCurrent(requestRevision, requestToken)) return@launch
                    if (!profileResult.isUnauthorized()) {
                        _state.update { it.copy(pageErrorMessage = profileResult.message) }
                    }
                    _state.update { it.copy(isRefreshingPage = false) }
                    return@launch
                }
            }

            if (profileRefreshSucceeded) {
                loadedProfileAccessToken = requestToken
            }
            if (isRequestCurrent(requestRevision, requestToken)) {
                _state.update { it.copy(isRefreshingPage = false) }
            }
        }
    }

    fun refreshDevices(forceRefresh: Boolean = true) {
        val activeSession = session ?: SessionManager.currentSession()
        if (_state.value.isRefreshingPage) return
        if (!forceRefresh && !shouldLoadDevicesForAccessToken(activeSession?.accessToken)) return
        val requestToken = activeSession?.accessToken.normalizedAccessTokenOrNull() ?: return
        val requestRevision = sessionRevision

        viewModelScope.launch {
            _state.update { it.copy(isRefreshingPage = true, pageErrorMessage = null) }
            var devicesRefreshSucceeded = false

            when (
                val devicesResult = executor.execute(
                    session = activeSession,
                    actionLabel = AppStrings.ui_get_login_device,
                    onUnauthorized = {
                        if (isRequestCurrent(requestRevision, requestToken)) emitLoggedOut()
                    },
                ) { token ->
                    repository.listDevices(token)
                }
            ) {
                is ApiResult.Success -> {
                    if (!isRequestCurrent(requestRevision, requestToken)) return@launch
                    val payload = devicesResult.data.toUserDevicesPayload()
                    if (payload == null) {
                        _state.update {
                            it.copy(
                                pageErrorMessage = AppStrings.ui_login_device_cannot_displayed_moment_please_try_again_later,
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                devices = payload.devices,
                                deviceTotal = payload.total,
                            )
                        }
                        devicesRefreshSucceeded = true
                    }
                }

                is ApiResult.Failure -> {
                    if (!isRequestCurrent(requestRevision, requestToken)) return@launch
                    if (!devicesResult.isUnauthorized()) {
                        _state.update {
                            it.copy(
                                pageErrorMessage = devicesResult.message,
                            )
                        }
                    }
                }
            }

            if (devicesRefreshSucceeded) {
                loadedDevicesAccessToken = requestToken
            }
            if (isRequestCurrent(requestRevision, requestToken)) {
                _state.update { it.copy(isRefreshingPage = false) }
            }
        }
    }

    fun removeDevice(deviceId: Long, isCurrentDevice: Boolean = false) {
        if (deviceId in _state.value.removingDeviceIds) return

        viewModelScope.launch {
            val requestRevision = sessionRevision
            _state.update {
                it.copy(
                    removingDeviceIds = it.removingDeviceIds + deviceId,
                    devicesFeedback = null,
                )
            }
            val activeSession = session ?: SessionManager.currentSession()
            val requestToken = activeSession?.accessToken.normalizedAccessTokenOrNull()
            if (requestToken == null) {
                _state.update { it.copy(removingDeviceIds = it.removingDeviceIds - deviceId) }
                return@launch
            }
            when (
                val result = executor.execute(
                    session = activeSession,
                    actionLabel = AppStrings.ui_remove_device_9064c223,
                    onUnauthorized = {
                        if (isRequestCurrent(requestRevision, requestToken)) emitLoggedOut()
                    },
                ) { token ->
                    repository.deleteDevice(deviceId, token)
                }
            ) {
                is ApiResult.Success -> {
                    if (!isRequestCurrent(requestRevision, requestToken)) return@launch
                    _state.update {
                        val devices = it.devices.filterNot { device -> device.id == deviceId }
                        it.copy(
                            devices = devices,
                            deviceTotal = (it.deviceTotal - 1).coerceAtLeast(devices.size),
                            devicesFeedback = SectionFeedback(
                                tone = AuthStatusTone.Success,
                                text = result.data.displaySuccessMessageOrNull() ?: AppStrings.ui_device_removed,
                            ),
                        )
                    }
                    if (isCurrentDevice) {
                        SessionManager.clear()
                        emitLoggedOut()
                    }
                }

                is ApiResult.Failure -> {
                    if (!isRequestCurrent(requestRevision, requestToken)) return@launch
                    if (!result.isUnauthorized()) {
                        _state.update {
                            it.copy(
                                devicesFeedback = SectionFeedback(
                                    tone = AuthStatusTone.Error,
                                    text = result.message,
                                ),
                            )
                        }
                    }
                }
            }
            if (isRequestCurrent(requestRevision, requestToken)) {
                _state.update { it.copy(removingDeviceIds = it.removingDeviceIds - deviceId) }
            }
        }
    }

    private fun shouldLoadProfileForAccessToken(accessToken: String?): Boolean {
        val normalizedAccessToken = accessToken.normalizedAccessTokenOrNull() ?: return false
        return loadedProfileAccessToken != normalizedAccessToken || _state.value.profile == null
    }

    private fun shouldLoadDevicesForAccessToken(accessToken: String?): Boolean {
        val normalizedAccessToken = accessToken.normalizedAccessTokenOrNull() ?: return false
        return loadedDevicesAccessToken != normalizedAccessToken
    }

    private suspend fun loadCachedProfile(
        activeSession: AuthSession?,
        requestRevision: Long,
        requestToken: String,
    ) {
        val token = activeSession?.accessToken
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        if (token == null) {
            _state.update { it.copy(hasCheckedProfileCache = true) }
            return
        }

        val cachedProfile = when (val cachedResult = repository.cachedMe(token)) {
            is ApiResult.Success -> cachedResult.data.toUserProfileViewData()
            is ApiResult.Failure, null -> null
        }

        if (!isRequestCurrent(requestRevision, requestToken)) return
        _state.update { current ->
            current.copy(
                profile = current.profile ?: cachedProfile,
                hasCheckedProfileCache = true,
            )
        }
    }

    private fun currentAccessToken(): String? =
        (session ?: SessionManager.currentSession())?.accessToken.normalizedAccessTokenOrNull()

    private fun isRequestCurrent(requestRevision: Long, requestToken: String): Boolean =
        requestRevision == sessionRevision && currentAccessToken() == requestToken

    private fun emitLoggedOut() {
        viewModelScope.launch {
            effects.send(ProfileEffect.LoggedOut)
        }
    }
}
