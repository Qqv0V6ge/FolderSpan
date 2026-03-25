package app.filemanager.ui.screen.main.pluginwebview

private val WINDOWS_ABSOLUTE_URL_PATH_REGEX = Regex("^[A-Za-z]:/.*")

internal fun resolvePluginEntryUrl(entryAbsolutePath: String): String {
    val normalized = entryAbsolutePath.replace('\\', '/')
    return if (WINDOWS_ABSOLUTE_URL_PATH_REGEX.matches(normalized)) {
        "file:///$normalized"
    } else {
        "file://$normalized"
    }
}

internal fun isAppLocalUrl(url: String): Boolean =
    url.startsWith("file://", ignoreCase = true)
