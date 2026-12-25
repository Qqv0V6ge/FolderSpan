package com.folderspan

import java.awt.Desktop
import java.net.URI

actual fun openUrl(url: String?) {
    val uri = URI.create(url ?: return)
    // XDesktopPeer holds the global AWT lock while launching the browser on Linux.
    if (System.getProperty("os.name") == "Linux" && uri.scheme?.lowercase() in setOf("http", "https")) {
        ProcessBuilder("xdg-open", uri.toASCIIString())
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start().outputStream.close()
        return
    }
    Desktop.getDesktop().browse(uri)
}
