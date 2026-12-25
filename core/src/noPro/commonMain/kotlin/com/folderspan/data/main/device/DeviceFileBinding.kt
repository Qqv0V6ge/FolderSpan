package com.folderspan.data.main.device

import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileSimpleInfo

internal fun Device.bindFile(file: FileSimpleInfo): FileSimpleInfo = file
internal fun Device.bindFile(file: FileInfo): FileInfo = file
