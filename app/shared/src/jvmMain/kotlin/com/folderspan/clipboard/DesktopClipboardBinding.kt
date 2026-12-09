package com.folderspan.clipboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.asAwtTransferable
import kotlinx.coroutines.CancellationException
import java.awt.Toolkit
import java.awt.datatransfer.Transferable

class DesktopClipboardKeys {
    internal var paste: ((KeyEvent) -> Boolean)? = null

    fun handleKey(event: KeyEvent): Boolean = paste?.invoke(event) ?: false
}

val LocalDesktopClipboardKeys = staticCompositionLocalOf<DesktopClipboardKeys?> { null }

@Volatile
internal var desktopClipboard: Clipboard? = null
    private set

/** Install on the persistent Tao main window so app-level actions use its native clipboard. */
@Composable
fun DesktopClipboardBinding() {
    val clipboard = LocalClipboard.current
    DisposableEffect(clipboard) {
        desktopClipboard = clipboard
        onDispose { if (desktopClipboard === clipboard) desktopClipboard = null }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
internal suspend fun readDesktopClipboardTransferable(): Transferable? = try {
    val clipboard = desktopClipboard
    if (clipboard != null) clipboard.getClipEntry()?.asAwtTransferable
    else Toolkit.getDefaultToolkit().systemClipboard.getContents(null)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
