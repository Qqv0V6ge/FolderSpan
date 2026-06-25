package app.filemanager.utils

import android.os.Environment
import app.filemanager.androidContext

actual fun getPlatformDirectories(): List<PlatformDirectoryItem> {
    val ctx = androidContext()
    val items = mutableListOf<PlatformDirectoryItem>()
    val seen = mutableSetOf<String>()

    fun add(title: String, description: String, directory: String?) {
        val value = directory?.trim().orEmpty()
        if (value.isEmpty()) return
        if (!seen.add(value)) return
        items.add(PlatformDirectoryItem(title = title, description = description, directory = value))
    }

    add("应用数据目录", "应用内部文件目录", ctx.filesDir.absolutePath)
    add("应用缓存目录", "应用内部缓存目录", ctx.cacheDir.absolutePath)
    add("应用 noBackup 目录", "不参与系统备份的应用文件目录", ctx.noBackupFilesDir.absolutePath)

    add("外部文件目录", "应用外部文件目录", ctx.getExternalFilesDir(null)?.absolutePath)
    add("外部缓存目录", "应用外部缓存目录", ctx.externalCacheDir?.absolutePath)

    ctx.getExternalFilesDirs(null)
        .mapNotNull { item ->  item?.absolutePath }
        .filter { item ->  item != ctx.getExternalFilesDir(null)?.absolutePath }
        .forEachIndexed { index, path ->
            add("外部文件目录 #${index + 2}", "其他外部文件目录", path)
        }

    @Suppress("DEPRECATION")
    add("共享存储根目录", "主外部存储根目录", Environment.getExternalStorageDirectory().absolutePath)
    @Suppress("DEPRECATION")
    add(
        "下载目录",
        "系统公共下载目录",
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
    )

    PathUtils.getRootPaths()
        .getOrNull()
        .orEmpty()
        .forEach { root ->
            add("存储根目录", "可访问的存储根目录", root.path)
        }

    return items
}
