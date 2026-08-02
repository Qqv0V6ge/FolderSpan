package com.folderspan.share

actual fun shareSystemItems(items: List<SystemShareItem>): Boolean {
    // AWT exposes OPEN but no cross-platform share action. Treating OPEN as share can
    // execute selected active content, so desktop sharing fails closed until a real
    // platform share provider is available.
    return false
}
