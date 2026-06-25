@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.filemanager.utils

import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSLibraryDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUserDomainMask

actual fun getPlatformDirectories(): List<PlatformDirectoryItem> {
    val items = mutableListOf<PlatformDirectoryItem>()
    val seen = mutableSetOf<String>()

    fun add(title: String, description: String, directory: String?) {
        val value = directory?.trim().orEmpty()
        if (value.isEmpty()) return
        if (!seen.add(value)) return
        items.add(PlatformDirectoryItem(title = title, description = description, directory = value))
    }

    fun searchPath(dir: platform.Foundation.NSSearchPathDirectory): String? {
        val paths = NSSearchPathForDirectoriesInDomains(dir, NSUserDomainMask, true)
        return paths.firstOrNull()?.toString()
    }

    add("应用沙盒目录", "应用沙盒根目录", NSHomeDirectory())
    add("文档目录", "应用文档目录", searchPath(NSDocumentDirectory))
    add("缓存目录", "应用缓存目录", searchPath(NSCachesDirectory))
    add("应用支持目录", "应用支持目录", searchPath(NSApplicationSupportDirectory))
    add("库目录", "应用库目录", searchPath(NSLibraryDirectory))
    add("临时目录", "系统临时目录", NSTemporaryDirectory())

    PathUtils.getRootPaths()
        .getOrNull()
        .orEmpty()
        .forEach { root ->
            add("根目录", "可访问根目录", root.path)
        }

    return items
}
