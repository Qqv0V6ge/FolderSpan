package com.folderspan.utils

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import strings.AppStrings

/** 仅保存可展示的恢复结果，不保存插件正文或认证材料。 */
object PluginRecoveryStatus {
    enum class Failure {
        Backup, Restore, EncryptionKey;

        val message: String get() = when (this) {
            Backup -> AppStrings.plugin_backup_failed
            Restore -> AppStrings.plugin_recovery_failed
            EncryptionKey -> AppStrings.pro_sync_encryption_restore_required
        }
    }

    private val mutableErrors = MutableStateFlow<Map<String, Failure>>(emptyMap())
    val errors = mutableErrors.asStateFlow()
    fun replace(errors: Map<String, Failure>) { mutableErrors.value = errors }
}
