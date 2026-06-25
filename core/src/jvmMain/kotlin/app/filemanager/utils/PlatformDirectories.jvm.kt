package app.filemanager.utils

actual fun getPlatformDirectories(): List<PlatformDirectoryItem> {
    val items = mutableListOf<PlatformDirectoryItem>()
    val seen = mutableSetOf<String>()

    fun add(title: String, description: String, directory: String?) {
        val value = directory?.trim().orEmpty()
        if (value.isEmpty()) return
        if (!seen.add(value)) return
        items.add(PlatformDirectoryItem(title = title, description = description, directory = value))
    }

    add("用户主目录", "用户主目录", System.getProperty("user.home"))
    add("工作目录", "应用当前工作目录", System.getProperty("user.dir"))
    add("临时目录", "系统临时目录", System.getProperty("java.io.tmpdir"))

    add("应用目录", "应用程序目录", PathUtils.getAppPath())
    add("Home 目录", "用户主目录", PathUtils.getHomePath())
    add("Cache 目录", "缓存目录", PathUtils.getCachePath())

    PathUtils.getRootPaths()
        .getOrNull()
        .orEmpty()
        .forEach { root ->
            add("根路径", "文件系统根目录", root.path)
        }

    return items
}
