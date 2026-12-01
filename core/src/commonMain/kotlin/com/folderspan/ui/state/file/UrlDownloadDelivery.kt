package com.folderspan.ui.state.file

import com.folderspan.data.main.DiskBase

internal interface UrlDownloadDelivery {
    fun supports(desk: DiskBase): Boolean
    suspend fun deliver(execution: UrlDownloadExecution): UrlDownloadAction
    suspend fun verify(record: UrlDownloadRecord): UrlDownloadAction
}
