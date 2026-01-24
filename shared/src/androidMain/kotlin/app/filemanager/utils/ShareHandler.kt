package app.filemanager.utils

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.net.toUri
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.ui.state.file.FileState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 共享 Uri 的临时缓存注册表
 *
 * 用于存储通过系统分享接收到的文件信息，供 share:// 协议路径读取和展示使用。
 * 使用 LinkedHashMap 保持插入顺序，便于按时间顺序显示分享历史。
 */
object SharedUriFileRegistry {
    // 使用 LinkedHashMap 存储 URI 到文件列表的映射
    private val cache = LinkedHashMap<Uri, List<FileSimpleInfo>>()

    /**
     * 将 URI 及其对应的文件列表添加到缓存
     *
     * @param uri 共享文件的 URI
     * @param files 与该 URI 关联的文件信息列表
     */
    fun put(uri: Uri, files: List<FileSimpleInfo>) {
        // 根据路径去重，避免同一文件重复出现
        val uniqueFiles = files.distinctBy { item ->  item.path }
        synchronized(cache) {
            cache[uri] = uniqueFiles
        }
    }

    /**
     * 获取所有缓存的 URI 和文件列表条目
     *
     * @return 所有缓存条目的列表，每个条目包含 URI 和对应的文件列表
     */
    fun entries(): List<Pair<Uri, List<FileSimpleInfo>>> = synchronized(cache) {
        cache.entries.map { item ->  item.key to item.value }
    }

    /**
     * 根据路径查找对应的文件列表
     *
     * @param path 要查找的路径（URI 字符串形式）
     * @return 匹配的文件列表，如果未找到则返回 null
     */
    fun findByPath(path: String): List<FileSimpleInfo>? = synchronized(cache) {
        cache.entries.firstOrNull { item ->  item.key.toString() == path }?.value
    }
}

/**
 * 分享处理工具类
 *
 * 负责处理来自系统分享的各种类型内容（文本、单文件、多文件），
 * 并提供打开、保存等操作功能。
 */
object ShareHandler {
    // 互斥锁，用于串行化分享处理，避免并发更新导致列表出现重复 key
    private val shareMutex = Mutex()

    /**
     * 处理打开单个文件
     *
     * 接收系统分享的单个文件 URI，将其注册到缓存并更新文件状态。
     * 使用互斥锁确保线程安全。
     *
     * @param activity 当前活动上下文
     * @param fileState 文件状态管理对象
     * @param uri 要打开的文件 URI
     */
    fun handleOpenFile(activity: Activity, fileState: FileState, uri: Uri) {
        CoroutineScope(Dispatchers.Main).launch {
            shareMutex.withLock {
                handleOpenFileLocked(activity, fileState, uri)
            }
        }
    }

    /**
     * 获取文件信息的辅助数据类
     */
    private data class FileInfo(
        val name: String,
        val size: Long,
        val mimeType: String?
    )

    /**
     * 从 URI 获取文件信息
     *
     * 通过 ContentResolver 查询 URI 的元数据，包括文件名、大小和 MIME 类型。
     *
     * @param contentResolver 内容解析器
     * @param uri 要查询的 URI
     * @return 文件信息对象，如果查询失败则返回 null
     */
    private fun getFileInfoFromUri(contentResolver: ContentResolver, uri: Uri): FileInfo? {
        return try {
            var name = "unknown"
            var size = 0L
            val mimeType = contentResolver.getType(uri)

            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)

                    if (nameIndex != -1) {
                        name = cursor.getString(nameIndex)
                    }
                    if (sizeIndex != -1) {
                        size = cursor.getLong(sizeIndex)
                    }
                }
            }

            FileInfo(name, size, mimeType)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /**
     * 使用系统默认应用打开 URI
     *
     * 创建一个 ACTION_VIEW Intent 来打开指定的 URI，
     * 并通过选择器让用户选择合适的应用程序。
     *
     * @param activity 当前活动上下文
     * @param uri 要打开的 URI
     * @param mimeType 文件的 MIME 类型，可为 null
     */
    private fun openUri(activity: Activity, uri: Uri, mimeType: String?) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            if (mimeType != null) {
                setDataAndType(uri, mimeType)
            } else {
                data = uri
            }
            // 在新任务中启动
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // 授予读取 URI 权限
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        // 使用选择器让用户选择打开方式
        activity.startActivity(Intent.createChooser(intent, null))
    }

    /**
     * 处理分享的文本内容
     *
     * 显示一个原生对话框，展示接收到的文本内容，
     * 并允许用户将其保存为文本文件到当前目录。
     *
     * @param activity 当前活动上下文
     * @param fileState 文件状态管理对象
     * @param text 接收到的文本内容
     */
    fun handleSharedText(activity: Activity, fileState: FileState, text: String) {
        // 创建对话框布局容器
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(60, 40, 60, 20)
        }

        // 文本内容标签
        val textView = TextView(activity).apply {
            this.text = "分享的文本内容:"
            setPadding(0, 0, 0, 16)
        }
        layout.addView(textView)

        // 文本内容显示框（只读）
        val contentView = EditText(activity).apply {
            setText(text)
            minLines = 3
            maxLines = 8
            isEnabled = false  // 禁用编辑
        }
        layout.addView(contentView)

        // 文件名标签
        val fileNameLabel = TextView(activity).apply {
            this.text = "保存为文件名:"
            setPadding(0, 32, 0, 8)
        }
        layout.addView(fileNameLabel)

        // 生成默认文件名（包含时间戳）
        val fileName = "shared_text_${System.currentTimeMillis()}.txt"
        // 文件名输入框
        val fileNameEdit = EditText(activity).apply {
            setText(fileName)
            setSingleLine()
        }
        layout.addView(fileNameEdit)

        // 显示对话框
        AlertDialog.Builder(activity)
            .setTitle("接收文本分享")
            .setView(layout)
            .setPositiveButton("保存") { dialog, _ ->
                // 获取用户输入的文件名，如果为空则使用默认名称
                val targetFileName = fileNameEdit.text.toString().takeIf { item ->  item.isNotBlank() } ?: fileName
                val currentPath = fileState.path.value

                // 在 IO 线程中执行文件写入
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val targetFile = File(currentPath, targetFileName)
                        targetFile.writeText(text)

                        // 切换到主线程显示成功提示
                        activity.runOnUiThread {
                            Toast.makeText(activity, "文本已保存到: $targetFileName", Toast.LENGTH_SHORT).show()
                        }

                        // 刷新文件列表
                        fileState.updateFileAndFolder()
                    } catch (e: Exception) {
                        e.printStackTrace()
                        // 切换到主线程显示错误提示
                        activity.runOnUiThread {
                            Toast.makeText(activity, "保存失败: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                dialog.dismiss()
            }
            .setNegativeButton("取消") { dialog, _ ->
                dialog.dismiss()
            }
            .setCancelable(true)
            .show()
    }

    /**
     * 处理分享的文件列表
     *
     * 接收系统分享的一个或多个文件 URI。
     * - 单个文件：直接调用 handleOpenFile 处理
     * - 多个文件：创建虚拟目录（bundle）来展示文件列表
     *
     * @param activity 当前活动上下文
     * @param fileState 文件状态管理对象
     * @param uris 分享的文件 URI 列表
     */
    fun handleSharedFiles(activity: Activity, fileState: FileState, uris: List<Uri>) {
        // 去除重复的 URI
        val uniqueUris = uris.distinctBy { item ->  item.toString() }
        if (uniqueUris.isEmpty()) {
            Toast.makeText(activity, "没有可处理的文件", Toast.LENGTH_SHORT).show()
            return
        }

        // 单文件直接打开
        if (uniqueUris.size == 1) {
            handleOpenFile(activity, fileState, uniqueUris.first())
            return
        }

        // 在主线程协程中处理
        CoroutineScope(Dispatchers.Main).launch {
            // 使用互斥锁避免并发问题
            shareMutex.withLock {
                // 在 IO 线程中读取所有文件的元数据
                val sharedFiles = withContext(Dispatchers.IO) {
                    uniqueUris.mapNotNull { uri ->
                        val info = getFileInfoFromUri(activity.contentResolver, uri) ?: return@mapNotNull null
                        val now = System.currentTimeMillis()
                        // 构建 FileSimpleInfo 对象
                        FileSimpleInfo(
                            name = info.name,
                            description = "",
                            isDirectory = false,
                            isHidden = false,
                            path = uri.toString(),
                            mineType = info.mimeType ?: "",
                            size = info.size,
                            createdDate = now,
                            updatedDate = now,
                            protocol = FileProtocol.SystemShare,
                            protocolId = uri.toString()
                        )
                    }
                }

                if (sharedFiles.isEmpty()) {
                    Toast.makeText(activity, "无法读取分享的文件", Toast.LENGTH_SHORT).show()
                    return@withLock
                }

                // 创建虚拟目录 URI（使用时间戳确保唯一性）
                // 多文件分享用虚拟目录承载，便于在列表中展示
                val bundleUri = "share://bundle/${System.currentTimeMillis()}".toUri()
                SharedUriFileRegistry.put(bundleUri, sharedFiles)
                // 导航到虚拟目录
                fileState.updatePath(bundleUri.toString())
            }
        }
    }

    /**
     * 处理打开单个文件的内部实现（已加锁）
     *
     * 从 URI 读取文件信息，将其注册到缓存，并更新当前路径。
     * 此函数在互斥锁保护下执行，确保线程安全。
     *
     * @param activity 当前活动上下文
     * @param fileState 文件状态管理对象
     * @param uri 要打开的文件 URI
     */
    private suspend fun handleOpenFileLocked(activity: Activity, fileState: FileState, uri: Uri) {
        try {
            // 在 IO 线程中获取文件信息
            val fileInfo = withContext(Dispatchers.IO) {
                getFileInfoFromUri(activity.contentResolver, uri)
            }

            if (fileInfo == null) {
                Toast.makeText(activity, "无法读取文件信息", Toast.LENGTH_SHORT).show()
                return
            }

            // 构建文件信息对象
            val now = System.currentTimeMillis()
            val sharedFile = FileSimpleInfo(
                name = fileInfo.name,
                description = "",
                isDirectory = false,
                isHidden = false,
                path = uri.toString(),
                mineType = fileInfo.mimeType ?: "",
                size = fileInfo.size,
                createdDate = now,
                updatedDate = now,
                protocol = FileProtocol.SystemShare,
                protocolId = uri.toString()
            )
            // 将单个文件注册到缓存
            SharedUriFileRegistry.put(uri, listOf(sharedFile))

            // 更新当前路径到该文件
            fileState.updatePath(uri.toString())


            // 以下是注释掉的旧实现代码，保留用于参考
            // 旧版本使用对话框提供"打开"和"保存到当前目录"两个选项
//                val currentPath = fileState.path.value
//
//                // 显示对话框
//                AlertDialog.Builder(activity)
//                    .setTitle("打开文件")
//                    .setMessage(
//                        "文件 \"${fileInfo.name}\" (${fileInfo.size.formatFileSize()})" +
//                            "\n\n选择\"打开\"直接查看文件，或选择\"保存到当前目录\"复制一份后再打开。" +
//                            "\n当前位置：$currentPath"
//                    )
//                    .setPositiveButton("打开") { dialog, _ ->
//                        val type = fileInfo.mimeType ?: activity.contentResolver.getType(uri)
//                        try {
//                            openUri(activity, uri, type)
//                        } catch (e: ActivityNotFoundException) {
//                            Toast.makeText(activity, "没有可用的应用打开该文件", Toast.LENGTH_SHORT).show()
//                        } catch (e: Exception) {
//                            Toast.makeText(activity, "无法打开文件: ${e.message}", Toast.LENGTH_SHORT).show()
//                        }
//                        dialog.dismiss()
//                    }
//                    .setNeutralButton("保存到当前目录") { dialog, _ ->
//                        CoroutineScope(Dispatchers.IO).launch {
//                            try {
//                                val targetFile = File(currentPath, fileInfo.name)
//
//                                // 复制文件
//                                activity.contentResolver.openInputStream(uri)?.use { input ->
//                                    targetFile.outputStream().use { output ->
//                                        input.copyTo(output)
//                                    }
//                                }
//
//                                activity.runOnUiThread {
//                                    Toast.makeText(activity, "文件已保存", Toast.LENGTH_SHORT).show()
//
//                                    // 打开文件
//                                    try {
//                                        MainActivity.openFile(targetFile.absolutePath)
//                                    } catch (e: Exception) {
//                                        Toast.makeText(activity, "无法打开文件: ${e.message}", Toast.LENGTH_SHORT).show()
//                                    }
//                                }
//
//                                // 刷新文件列表
//                                fileState.updateFileAndFolder()
//                            } catch (e: Exception) {
//                                e.printStackTrace()
//                                activity.runOnUiThread {
//                                    Toast.makeText(activity, "保存失败: ${e.message}", Toast.LENGTH_LONG).show()
//                                }
//                            }
//                        }
//                        dialog.dismiss()
//                    }
//                    .setNegativeButton("取消") { dialog, _ ->
//                        dialog.dismiss()
//                    }
//                    .setCancelable(true)
//                    .show()
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(activity, "处理文件失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
