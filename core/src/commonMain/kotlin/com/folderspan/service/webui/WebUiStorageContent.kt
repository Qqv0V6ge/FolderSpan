package com.folderspan.service.webui

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.network.NetworkConnectionConfig
import com.folderspan.service.network.NetworkFileEntry
import com.folderspan.service.network.StoragePath
import kotlinx.serialization.Serializable

@Serializable
internal data class WebUiStorageContentRequest(
    val handle: String,
    val config: NetworkConnectionConfig? = null,
    val taskKey: Long = 0,
    val entryId: String = "",
    val file: FileSimpleInfo? = null,
    val stagedPath: String = "",
    val destinationPath: String = "",
    val password: String = "",
    val backup: ByteArray = byteArrayOf(),
    val enabled: Boolean = false,
    val entry: NetworkFileEntry? = null,
    val taskReference: String = "",
    val target: StoragePath? = null,
) {
    override fun toString() = "WebUiStorageContentRequest()"
}
