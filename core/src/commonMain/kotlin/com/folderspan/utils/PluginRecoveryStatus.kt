package com.folderspan.utils

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 仅保存可展示的恢复结果，不保存插件正文或认证材料。 */
object PluginRecoveryStatus {
    private val mutableErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val errors = mutableErrors.asStateFlow()
    fun replace(errors: Map<String, String>) { mutableErrors.value = errors }
}
