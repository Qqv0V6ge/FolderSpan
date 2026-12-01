package com.folderspan

import com.folderspan.ui.state.file.handleIosBackgroundDownloadEvents

fun finishIosBackgroundDownloadEvents(identifier: String, completion: () -> Unit) {
    handleIosBackgroundDownloadEvents(identifier, completion)
}
