package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.utils.PathUtils

internal const val DEFAULT_PLUGIN_STORAGE_QUOTA_MB: Int = 50

internal fun pluginStorageQuotaBytes(quotaMb: Int): Long =
    quotaMb.coerceAtLeast(1).toLong() * 1024L * 1024L

internal fun resolvePluginDirectory(): String {
    val separator = PathUtils.getPathSeparator()
    val appPath = PathUtils.getAppPath().trimEnd('/', '\\')
    return "$appPath${separator}plugin"
}

internal fun resolvePluginInstallPath(pluginId: String): String =
    buildPluginPath(resolvePluginDirectory(), pluginId)

internal fun resolvePluginDataPath(pluginRootPath: String): String =
    buildPluginPath(pluginRootPath, "data")

internal fun resolvePluginCachePath(pluginRootPath: String): String =
    buildPluginPath(pluginRootPath, "cache")

internal fun buildPluginPath(
    basePath: String,
    relativePath: String,
): String {
    val separator = PathUtils.getPathSeparator()
    val normalizedBase = basePath.trimEnd('/', '\\')
    val normalizedRelative = relativePath.replace('/', separator.first()).replace('\\', separator.first())
    return "$normalizedBase$separator$normalizedRelative"
}
