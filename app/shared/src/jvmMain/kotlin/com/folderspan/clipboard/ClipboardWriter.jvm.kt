package com.folderspan.clipboard

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import kotlinx.coroutines.CancellationException
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

@OptIn(ExperimentalComposeUiApi::class)
actual suspend fun writeClipboardText(text: String): Boolean =
    try {
        val selection = StringSelection(text)
        val clipboard = desktopClipboard
        if (clipboard != null) clipboard.setClipEntry(ClipEntry(selection))
        else Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, null)
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
