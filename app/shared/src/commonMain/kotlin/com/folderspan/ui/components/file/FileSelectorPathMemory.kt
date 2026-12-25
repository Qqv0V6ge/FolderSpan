package com.folderspan.ui.components.file

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.network.NetworkAccess
import com.folderspan.data.main.share.Share
import com.folderspan.utils.SettingsUtils

/**
 * 全应用文件选择器功能标识常量，确保不同功能入口各自独立记忆上次确认的目录路径。
 */
object FileSelectorFeatureKeys {
    const val PLUGIN_INSTALL_PACKAGE = "plugin_install_package"
    const val PLUGIN_INSTALL_KEY = "plugin_install_key"
    const val PLUGIN_RUNTIME_PICKER_PREFIX = "plugin_runtime_picker:"
    const val PROFILE_AVATAR = "profile_avatar"
    const val BOOKMARK_EDITOR = "bookmark_editor"
    const val PATH_SELECTOR_DEFAULT = "path_selector"
    const val COPY_DESTINATION = "copy_destination"
    const val COPY_SOURCE_FILES = "copy_source_files"
    const val URL_DOWNLOAD_TARGET = "url_download_target"
    const val SHARE_RECEIVE_DEVICE_PATH = "share_receive_device_path"
    const val SHARE_RECEIVE_BATCH_PATH = "share_receive_batch_path"
    const val FILE_SHARE_REMOTE_OPEN_DIR = "file_share_remote_open_dir"
    const val FAVORITE_ADD = "favorite_add"
    const val SYNC_SOURCE_PATH = "sync_source_path"
    const val SYNC_TARGET_PATH = "sync_target_path"
    const val SYNC_NETWORK_DESTINATION = "sync_network_destination"
    const val EASY_FILE_SHARE_DEFAULT_PATH = "easy_file_share_default_path"
    const val FEEDBACK_ATTACHMENT = "feedback_attachment"
    const val FEEDBACK_DOWNLOAD_DESTINATION = "feedback_download_destination"
    const val DEVICE_PERMISSION_PATH = "device_permission_path"
    const val DEVICE_SHARE_SAVE_PATH = "device_share_save_path"
    const val FILE_SHARE_SELECT_FILES = "file_share_select_files"
}

/**
 * 为不同存储端点生成稳定的文件选择器路径记忆键后缀。
 */
fun fileSelectorEndpointKey(deskType: DiskBase): String = when (deskType) {
    is Local -> "local"
    is Device -> "device:${deskType.id}"
    is Share -> "share:${deskType.id}"
    is NetworkAccess -> "network:${deskType.protocolId}"
    else -> "custom:${deskType.name}"
}

/**
 * 维护单个文件选择器弹窗的初始打开目录、回退目录及确认时持久化写入。
 */
@Stable
class FileSelectorPathMemoryState internal constructor(
    val featureKey: String?,
    val endpointKey: String,
    val initialOpenPath: String,
    val fallbackOpenPath: String,
) {
    var currentBrowsedPath: String by mutableStateOf(initialOpenPath)
        internal set

    fun updateBrowsedPath(path: String) {
        if (path.isNotBlank()) {
            currentBrowsedPath = path
        }
    }

    fun recordConfirm(fallbackPath: String? = null) {
        val normalizedFeature = featureKey?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val normalizedEndpoint = endpointKey.trim().takeIf { it.isNotEmpty() } ?: return
        val candidate = currentBrowsedPath.trim().ifEmpty { fallbackPath?.trim().orEmpty() }
        if (candidate.isNotEmpty()) {
            SettingsUtils.putFileSelectorLastPath(normalizedFeature, normalizedEndpoint, candidate)
        }
    }
}

@Composable
fun rememberFileSelectorPathMemory(
    featureKey: String?,
    deskType: DiskBase = Local(),
    defaultOpenPath: String,
    preferDefaultOpenPath: Boolean = false,
    endpointKeyOverride: String? = null,
    pathValidator: ((String) -> Boolean)? = null,
): FileSelectorPathMemoryState {
    val endpointKey = endpointKeyOverride?.takeIf { it.isNotBlank() } ?: fileSelectorEndpointKey(deskType)
    return remember(featureKey, endpointKey, defaultOpenPath, preferDefaultOpenPath) {
        val savedPath = if (preferDefaultOpenPath || featureKey.isNullOrBlank()) {
            null
        } else {
            SettingsUtils.getFileSelectorLastPath(featureKey, endpointKey)
                ?.takeIf { candidate -> pathValidator?.invoke(candidate) != false }
        }
        val resolvedInitial = savedPath?.takeIf { it.isNotBlank() } ?: defaultOpenPath
        val resolvedFallback = if (preferDefaultOpenPath && !featureKey.isNullOrBlank()) {
            SettingsUtils.getFileSelectorLastPath(featureKey, endpointKey)
                ?.takeIf { candidate -> pathValidator?.invoke(candidate) != false && candidate != resolvedInitial }
                ?: defaultOpenPath
        } else {
            defaultOpenPath
        }
        FileSelectorPathMemoryState(
            featureKey = featureKey,
            endpointKey = endpointKey,
            initialOpenPath = resolvedInitial,
            fallbackOpenPath = resolvedFallback,
        )
    }
}
