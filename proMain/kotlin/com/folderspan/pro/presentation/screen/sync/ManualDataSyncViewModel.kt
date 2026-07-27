package com.folderspan.pro.presentation.screen.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.core.ui.components.AuthStatusTone
import com.folderspan.pro.domain.usecase.DeviceSettingsSyncService
import com.folderspan.pro.domain.usecase.ManualSyncCategory
import com.folderspan.pro.presentation.screen.profile.SectionFeedback
import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ManualDataSyncViewModel(
    private val settings: Settings,
    private val deviceSettingsSyncService: DeviceSettingsSyncService,
) : ViewModel() {
    private val _state = MutableStateFlow(
        ManualDataSyncUiState(
            selectedCategories = settings.readManualDataSyncSelectedCategories(),
        ),
    )
    val state: StateFlow<ManualDataSyncUiState> = _state
    private var session: AuthSession? = null

    fun onSessionChanged(session: AuthSession?) {
        this.session = session
    }

    fun toggleCategory(category: ManualSyncCategory) {
        if (_state.value.isSyncing) return
        _state.update { current ->
            val selected = current.selectedCategories
            val nextSelected = if (category in selected) {
                selected - category
            } else {
                selected + category
            }
            settings.writeManualDataSyncSelectedCategories(nextSelected)
            current.copy(
                selectedCategories = nextSelected,
                feedback = null,
            )
        }
    }

    fun syncNow() {
        val selected = _state.value.selectedCategories
        if (_state.value.isSyncing || selected.isEmpty()) return
        val token = (SessionManager.currentSession() ?: session)
            ?.accessToken
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (token == null) {
            _state.update {
                it.copy(
                    feedback = SectionFeedback(
                        tone = AuthStatusTone.Error,
                        text = "请先登录后再同步。",
                    ),
                )
            }
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(isSyncing = true, feedback = null) }
            val result = runCatching {
                deviceSettingsSyncService.manualSync(settings, token, selected)
            }
            _state.update { current ->
                current.copy(
                    isSyncing = false,
                    feedback = result.fold(
                        onSuccess = { syncResult ->
                            if (syncResult.failed.isEmpty()) {
                                SectionFeedback(
                                    tone = AuthStatusTone.Success,
                                    text = "同步完成。",
                                )
                            } else {
                                SectionFeedback(
                                    tone = AuthStatusTone.Error,
                                    text = "部分同步失败：${syncResult.failed.keys.joinToString("、") { item -> item.label }}。",
                                )
                            }
                        },
                        onFailure = { throwable ->
                            SectionFeedback(
                                tone = AuthStatusTone.Error,
                                text = "同步失败，请稍后重试。",
                            )
                        },
                    ),
                )
            }
        }
    }
}

data class ManualDataSyncUiState(
    val selectedCategories: Set<ManualSyncCategory> = emptySet(),
    val isSyncing: Boolean = false,
    val feedback: SectionFeedback? = null,
)

data class ManualDataSyncCategoryItem(
    val category: ManualSyncCategory,
    val title: String,
    val subtitle: String,
) {
    companion object {
        fun defaultItems(): List<ManualDataSyncCategoryItem> = listOf(
            ManualDataSyncCategoryItem(ManualSyncCategory.Bookmarks, "书签", "同步侧边栏书签。"),
            ManualDataSyncCategoryItem(ManualSyncCategory.Favorites, "收藏", "同步文件收藏列表。"),
            ManualDataSyncCategoryItem(
                ManualSyncCategory.EditorSearchHistory,
                "编辑器搜索历史",
                "同步大文件编辑器的最近搜索。",
            ),
            ManualDataSyncCategoryItem(ManualSyncCategory.Devices, "设备", "同步已保存设备与连接配置。"),
            ManualDataSyncCategoryItem(ManualSyncCategory.Roles, "角色", "同步设备访问角色与权限。"),
            ManualDataSyncCategoryItem(ManualSyncCategory.Settings, "设置", "同步可跨设备共享的应用设置。"),
            ManualDataSyncCategoryItem(ManualSyncCategory.Networks, "网络盘", "同步网络存储配置。"),
            ManualDataSyncCategoryItem(ManualSyncCategory.WebRtc, "远程连接", "同步远程连接的房间配置。"),
            ManualDataSyncCategoryItem(ManualSyncCategory.SyncTasks, "同步任务", "同步自动同步任务配置。"),
        )
    }
}

val ManualSyncCategory.label: String
    get() = when (this) {
        ManualSyncCategory.Settings -> "设置"
        ManualSyncCategory.Bookmarks -> "书签"
        ManualSyncCategory.Favorites -> "收藏"
        ManualSyncCategory.Devices -> "设备"
        ManualSyncCategory.Roles -> "角色"
        ManualSyncCategory.Networks -> "网络盘"
        ManualSyncCategory.WebRtc -> "远程连接"
        ManualSyncCategory.SyncTasks -> "同步任务"
        ManualSyncCategory.EditorSearchHistory -> "编辑器搜索历史"
    }
