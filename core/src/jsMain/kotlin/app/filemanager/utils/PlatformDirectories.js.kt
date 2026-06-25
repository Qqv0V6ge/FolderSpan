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

    add("应用目录", "Web 版本虚拟应用目录", PathUtils.getAppPath())
    add("Home 目录", "Web 版本虚拟主目录", PathUtils.getHomePath())
    add("缓存目录", "Web 版本虚拟缓存目录", PathUtils.getCachePath())

    PathUtils.getRootPaths()
        .getOrNull()
        .orEmpty()
        .forEach { root ->
            add("根目录", "Web 版本虚拟根目录", root.path)
        }

    return items
}
