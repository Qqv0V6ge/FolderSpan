package com.folderspan

import com.folderspan.clipboard.ClipboardTextOpenBus
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.HomeState
import com.folderspan.utils.DesktopFileDropHandler
import java.awt.datatransfer.Transferable

internal data class DesktopWindowDrop(val fileState: FileState, val homeState: HomeState) {
    fun accept(getTransferable: () -> Transferable): Boolean =
        DesktopFileDropHandler.accept(getTransferable, fileState, homeState, ClipboardTextOpenBus::publish)
}
