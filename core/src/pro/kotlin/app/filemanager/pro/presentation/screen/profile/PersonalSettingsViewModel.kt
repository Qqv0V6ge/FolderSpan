package app.filemanager.pro.presentation.screen.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.filemanager.createSettings
import app.filemanager.pro.core.common.ApiResult
import app.filemanager.pro.core.common.isUnauthorized
import app.filemanager.pro.core.datastore.AuthSession
import app.filemanager.pro.core.datastore.SessionManager
import app.filemanager.pro.core.network.*
import app.filemanager.pro.core.ui.components.AuthStatusTone
import app.filemanager.pro.data.mapper.toSettingTargetsPayload
import app.filemanager.pro.domain.model.CloneSettingTargetCommand
import app.filemanager.pro.domain.repository.SettingRepository
import app.filemanager.pro.domain.repository.UserRepository
import app.filemanager.pro.domain.usecase.AuthorizedUserRequestExecutor
import app.filemanager.pro.domain.usecase.DeviceSettingsSyncService
import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class PersonalSettingsViewModel(
    private val repository: SettingRepository,
    userRepository: UserRepository,
    private val onUnauthorized: () -> Unit,
    private val deviceIdentityProvider: () -> DeviceIdentity = ::runtimeDeviceIdentity,
    private val settings: Settings = createSettings(),
    private val deviceSettingsSyncService: DeviceSettingsSyncService = DeviceSettingsSyncService(
        repository = repository,
        deviceIdentityProvider = deviceIdentityProvider,
    ),
) : ViewModel() {
    private val executor = AuthorizedUserRequestExecutor(userRepository::refreshToken)
    private val _state = MutableStateFlow(PersonalSettingsUiState())
    val state: StateFlow<PersonalSettingsUiState> = _state
    private var hasLoaded = false
    private var session: AuthSession? = null

    init {
        updateActiveRequestHeaderDeviceKey()
    }

    fun onSessionChanged(session: AuthSession?) {
        this.session = session
    }

    fun load(forceRefresh: Boolean = false) {
        if (_state.value.isLoading) return
        if (!forceRefresh && hasLoaded) return

        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, pageErrorMessage = null) }
            val activeSession = SessionManager.currentSession() ?: session
            when (
                val result = executor.execute(
                    session = activeSession,
                    actionLabel = "获取个性化设置目标",
                    onUnauthorized = onUnauthorized,
                ) { token ->
                    repository.listDeviceTargets(token)
                }
            ) {
                is ApiResult.Success -> {
                    val payload = result.data.toSettingTargetsPayload()
                    if (payload == null) {
                        _state.update {
                            it.copy(
                                targets = emptyList(),
                                targetTotal = 0,
                                pageErrorMessage = "暂时无法显示个性化设置，请稍后重试。",
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                targets = payload.targets,
                                targetTotal = payload.total,
                            )
                        }
                        hasLoaded = true
                    }
                }

                is ApiResult.Failure -> {
                    if (!result.isUnauthorized()) {
                        if (result.message.isMissingDeviceTargetsMessage()) {
                            _state.update {
                                it.copy(
                                    targets = emptyList(),
                                    targetTotal = 0,
                                    pageErrorMessage = null,
                                )
                            }
                            hasLoaded = true
                        } else {
                            _state.update {
                                it.copy(pageErrorMessage = result.message)
                            }
                        }
                    }
                }
            }
            _state.update { it.copy(isLoading = false) }
        }
    }

    fun cloneTarget(source: SettingTargetViewData) {
        if (_state.value.isTargetActionSubmitting) return

        val deviceIdentity = deviceIdentityProvider()
        val command = CloneSettingTargetCommand(
            type = source.type.normalizedTargetType(),
            sourceTargetId = source.id,
            targetId = deviceIdentity.key.trim(),
            name = deviceIdentity.name.trim(),
            description = null,
            subType = deviceIdentity.type.trim(),
        )
        viewModelScope.launch {
            _state.update { it.copy(isTargetActionSubmitting = true, feedback = null) }
            val activeSession = SessionManager.currentSession() ?: session
            when (
                val result = executor.execute(
                    session = activeSession,
                    actionLabel = "复制个性化设置目标",
                    onUnauthorized = onUnauthorized,
                ) { token ->
                    repository.cloneTargetSettings(command, token)
                }
            ) {
                is ApiResult.Success -> {
                    _state.update {
                        it.copy(
                            feedback = SectionFeedback(
                                tone = AuthStatusTone.Success,
                                text = "已复制“${source.name}”。",
                            ),
                        )
                    }
                    load(forceRefresh = true)
                }

                is ApiResult.Failure -> {
                    if (!result.isUnauthorized()) {
                        _state.update {
                            it.copy(
                                feedback = SectionFeedback(
                                    tone = AuthStatusTone.Error,
                                    text = result.message,
                                ),
                            )
                        }
                    }
                }
            }
            _state.update { it.copy(isTargetActionSubmitting = false) }
        }
    }

    fun useTarget(source: SettingTargetViewData) {
        if (_state.value.isTargetActionSubmitting) return

        val deviceKey = source.requestHeaderDeviceKey()
        if (deviceKey == null) {
            _state.update {
                it.copy(
                    feedback = SectionFeedback(
                        tone = AuthStatusTone.Error,
                        text = "这份设置暂时不能使用，请换一份设置再试。",
                    ),
                )
            }
            return
        }

        val deviceIdentity = deviceIdentityProvider()
        settings.putString(
            KEY_PRO_API_HEADER_OVERRIDE,
            encodeProApiHeaderOverride(
                ProApiHeaderOverride(
                    host = PRO_API_HOST_HEADER_VALUE,
                    deviceType = source.subType.normalizedOptionalText() ?: deviceIdentity.type.trim(),
                    deviceKey = deviceKey,
                    deviceName = source.name.trim().takeIf { it.isNotEmpty() },
                ),
            ),
        )
        updateActiveRequestHeaderDeviceKey()
        viewModelScope.launch {
            _state.update { it.copy(isTargetActionSubmitting = true, feedback = null) }
            val activeSession = SessionManager.currentSession() ?: session
            when (
                val result = executor.execute(
                    session = activeSession,
                    actionLabel = "使用个性化设置目标",
                    onUnauthorized = onUnauthorized,
                ) { token ->
                    deviceSettingsSyncService.pullAllRemoteSettingsForTarget(
                        settings = settings,
                        targetId = deviceKey,
                        token = token,
                    )
                }
            ) {
                is ApiResult.Success -> {
                    _state.update {
                        it.copy(
                            feedback = SectionFeedback(
                                tone = AuthStatusTone.Success,
                                text = "已切换为“${source.name}”的设置。",
                            ),
                        )
                    }
                }

                is ApiResult.Failure -> {
                    if (!result.isUnauthorized()) {
                        _state.update {
                            it.copy(
                                feedback = SectionFeedback(
                                    tone = AuthStatusTone.Error,
                                    text = result.message,
                                ),
                            )
                        }
                    }
                }
            }
            _state.update { it.copy(isTargetActionSubmitting = false) }
        }
    }

    fun cancelUseTarget() {
        settings.remove(KEY_PRO_API_HEADER_OVERRIDE)
        updateActiveRequestHeaderDeviceKey()
        _state.update {
            it.copy(
                feedback = SectionFeedback(
                    tone = AuthStatusTone.Success,
                    text = "已恢复这台设备原来的设置。",
                ),
            )
        }
    }

    private fun updateActiveRequestHeaderDeviceKey() {
        _state.update {
            it.copy(
                activeRequestHeaderDeviceKey = decodeProApiHeaderOverride(
                    settings.getString(KEY_PRO_API_HEADER_OVERRIDE, ""),
                )?.deviceKey,
            )
        }
    }

    fun deleteTarget(target: SettingTargetViewData) {
        if (_state.value.isTargetActionSubmitting) return

        viewModelScope.launch {
            _state.update { it.copy(isTargetActionSubmitting = true, feedback = null) }
            val activeSession = SessionManager.currentSession() ?: session
            val type = target.type.normalizedTargetType()
            when (
                val result = executor.execute(
                    session = activeSession,
                    actionLabel = "删除个性化设置目标",
                    onUnauthorized = onUnauthorized,
                ) { token ->
                    repository.deleteTargetSettings(
                        type = type,
                        targetId = target.id,
                        token = token,
                    )
                }
            ) {
                is ApiResult.Success -> {
                    _state.update {
                        it.copy(
                            feedback = SectionFeedback(
                                tone = AuthStatusTone.Success,
                                text = "已删除“${target.name}”。",
                            ),
                        )
                    }
                    load(forceRefresh = true)
                }

                is ApiResult.Failure -> {
                    if (!result.isUnauthorized()) {
                        _state.update {
                            it.copy(
                                feedback = SectionFeedback(
                                    tone = AuthStatusTone.Error,
                                    text = result.message,
                                ),
                            )
                        }
                    }
                }
            }
            _state.update { it.copy(isTargetActionSubmitting = false) }
        }
    }
}

private fun String.isMissingDeviceTargetsMessage(): Boolean =
    contains("找不到设备") ||
        contains("未找到设备") ||
        contains("没有找到设备")

private fun String?.normalizedTargetType(): String =
    normalizedOptionalText() ?: "device"

private fun String?.normalizedOptionalText(): String? =
    this?.trim()?.takeIf { it.isNotEmpty() }
