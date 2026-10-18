package com.folderspan.pro.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class ReportCategory(val key: String, val label: String)

data class PluginReport(
    val pluginId: String,
    val versionId: Long,
    val reason: String,
    val category: String? = null,
    val description: String = "",
    val contact: String = "",
    val fileId: Long? = null,
) {
    fun isValid(): Boolean = runCatching { requireMarketplacePluginId(pluginId) }.isSuccess && versionId > 0 &&
        (fileId == null || fileId > 0) && reason.isNotBlank() &&
        reason.trim().reportLength() <= 200 && description.trim().reportLength() <= 4000 && contact.trim().reportLength() <= 128
}

internal fun String.reportLength(): Int = count { !it.isLowSurrogate() }
