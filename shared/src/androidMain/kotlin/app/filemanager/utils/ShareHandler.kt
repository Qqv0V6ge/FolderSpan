package app.filemanager.utils

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.extensions.formatFileSize
import app.filemanager.ui.state.file.FileState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.LinkedHashMap
import androidx.core.net.toUri

object SharedUriFileRegistry {
    private val cache = LinkedHashMap<Uri, List<FileSimpleInfo>>()

    fun put(uri: Uri, files: List<FileSimpleInfo>) {
        val uniqueFiles = files.distinctBy { it.path }
        synchronized(cache) {
            cache[uri] = uniqueFiles
        }
    }

    fun entries(): List<Pair<Uri, List<FileSimpleInfo>>> = synchronized(cache) {
        cache.entries.map { it.key to it.value }
    }

    fun findByPath(path: String): List<FileSimpleInfo>? = synchronized(cache) {
        cache.entries.firstOrNull { it.key.toString() == path }?.value
    }
}

/**
 * 分享处理工具类
 */
object ShareHandler {

    /**
     * 处理打开文件 - 打开传入的 URI，并提供可选的保存操作
     */
    fun handleOpenFile(activity: Activity, fileState: FileState, uri: Uri) {
        CoroutineScope(Dispatchers.Main).launch {
            try {
                // 获取文件信息
                val fileInfo = withContext(Dispatchers.IO) {
                    getFileInfoFromUri(activity.contentResolver, uri)
                }

                if (fileInfo == null) {
                    Toast.makeText(activity, "无法读取文件信息", Toast.LENGTH_SHORT).show()
                    return@launch
                }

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
                SharedUriFileRegistry.put(uri, listOf(sharedFile))

                fileState.updatePath(uri.toString())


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

    private fun openUri(activity: Activity, uri: Uri, mimeType: String?) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            if (mimeType != null) {
                setDataAndType(uri, mimeType)
            } else {
                data = uri
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        activity.startActivity(Intent.createChooser(intent, null))
    }

    /**
     * 处理分享的文本 - 使用 Android 原生对话框
     */
    fun handleSharedText(activity: Activity, fileState: FileState, text: String) {
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(60, 40, 60, 20)
        }

        val textView = TextView(activity).apply {
            this.text = "分享的文本内容:"
            setPadding(0, 0, 0, 16)
        }
        layout.addView(textView)

        val contentView = EditText(activity).apply {
            setText(text)
            minLines = 3
            maxLines = 8
            isEnabled = false
        }
        layout.addView(contentView)

        val fileNameLabel = TextView(activity).apply {
            this.text = "保存为文件名:"
            setPadding(0, 32, 0, 8)
        }
        layout.addView(fileNameLabel)

        val fileName = "shared_text_${System.currentTimeMillis()}.txt"
        val fileNameEdit = EditText(activity).apply {
            setText(fileName)
            setSingleLine()
        }
        layout.addView(fileNameEdit)

        AlertDialog.Builder(activity)
            .setTitle("接收文本分享")
            .setView(layout)
            .setPositiveButton("保存") { dialog, _ ->
                val targetFileName = fileNameEdit.text.toString().takeIf { it.isNotBlank() } ?: fileName
                val currentPath = fileState.path.value

                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val targetFile = File(currentPath, targetFileName)
                        targetFile.writeText(text)

                        activity.runOnUiThread {
                            Toast.makeText(activity, "文本已保存到: $targetFileName", Toast.LENGTH_SHORT).show()
                        }

                        fileState.updateFileAndFolder()
                    } catch (e: Exception) {
                        e.printStackTrace()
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
     * 处理分享的文件列表 - 使用 Android 原生对话框
     */
    fun handleSharedFiles(activity: Activity, fileState: FileState, uris: List<Uri>) {
        val uniqueUris = uris.distinctBy { it.toString() }
        if (uniqueUris.isEmpty()) {
            Toast.makeText(activity, "没有可处理的文件", Toast.LENGTH_SHORT).show()
            return
        }

        if (uniqueUris.size == 1) {
            handleOpenFile(activity, fileState, uniqueUris.first())
            return
        }

        CoroutineScope(Dispatchers.Main).launch {
            val sharedFiles = withContext(Dispatchers.IO) {
                uniqueUris.mapNotNull { uri ->
                    val info = getFileInfoFromUri(activity.contentResolver, uri) ?: return@mapNotNull null
                    val now = System.currentTimeMillis()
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
                return@launch
            }

            val bundleUri = "share://bundle/${System.currentTimeMillis()}".toUri()
            SharedUriFileRegistry.put(bundleUri, sharedFiles)
            fileState.updatePath(bundleUri.toString())
        }
    }
}
