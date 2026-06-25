package app.filemanager.share

import java.awt.Desktop
import java.io.File

actual fun shareSystemItems(items: List<SystemShareItem>): Boolean {
    if (items.isEmpty()) return false
    if (!Desktop.isDesktopSupported()) return false
    val desktop = Desktop.getDesktop()
    if (!desktop.isSupported(Desktop.Action.OPEN)) return false

    var opened = false
    for (item in items) {
        val path = item.path.trim()
        if (path.isBlank()) continue
        val file = File(path)
        if (!file.exists()) continue
        if (runCatching { desktop.open(file) }.isSuccess) {
            opened = true
        }
    }
    return opened
}
