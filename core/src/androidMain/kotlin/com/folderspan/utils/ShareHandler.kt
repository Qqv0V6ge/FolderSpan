package com.folderspan.utils

import strings.AppStrings

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.net.toUri
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.share.SYSTEM_SHARE_DESK_ID
import com.folderspan.data.main.share.Share
import com.folderspan.data.main.share.buildSystemShareDesk
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.TraversalBudgetTracker
import com.folderspan.security.UntrustedRelativePath
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.DeviceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File

const val MAX_EXTERNAL_SHARE_URI_ITEMS = 32

private const val MAX_SHARED_URI_REGISTRY_ENTRIES = 64
private const val MAX_SHARED_URI_FILES_PER_ENTRY = 128
private const val MAX_SHARED_URI_KEY_CHARS = 4 * 1024
private const val MAX_SHARED_URI_FILE_TEXT_CHARS = 8 * 1024
private const val MAX_SHARED_URI_ENTRY_TEXT_CHARS = 64 * 1024
private const val MAX_SHARED_URI_REGISTRY_TEXT_CHARS = 4 * 1024 * 1024
private const val SHARED_URI_REGISTRY_TTL_MILLIS = 15L * 60L * 1000L
private const val SHARE_METADATA_QUERY_TIMEOUT_MILLIS = 3_000L

/**
 * 共享 Uri 的临时缓存注册表
 *
 * 用于存储通过系统分享接收到的文件信息，供系统分享桌面的内部 content 路径读取和展示使用。
 * 使用 LinkedHashMap 保持插入顺序，便于按时间顺序显示分享历史。
 */
object SharedUriFileRegistry {
    private data class CachedFiles(
        val files: List<FileSimpleInfo>,
        val createdAtMillis: Long,
        val textChars: Int,
    )

    private val cache = LinkedHashMap<Uri, CachedFiles>()

    /**
     * 将 URI 及其对应的文件列表添加到缓存
     *
     * @param uri 共享文件的 URI
     * @param files 与该 URI 关联的文件信息列表
     */
    fun put(uri: Uri, files: List<FileSimpleInfo>) {
        val uriText = uri.toString()
        if (uriText.length > MAX_SHARED_URI_KEY_CHARS) return
        val seenPaths = mutableSetOf<String>()
        val uniqueFiles = mutableListOf<FileSimpleInfo>()
        var entryTextChars = uriText.length
        for (file in files.take(MAX_SHARED_URI_FILES_PER_ENTRY)) {
            val fileTextChars = file.name.length +
                file.description.length +
                file.path.length +
                file.mineType.length
            if (fileTextChars > MAX_SHARED_URI_FILE_TEXT_CHARS) continue
            if (!seenPaths.add(file.path)) continue
            if (fileTextChars > MAX_SHARED_URI_ENTRY_TEXT_CHARS - entryTextChars) break
            entryTextChars += fileTextChars
            uniqueFiles += file
        }
        if (uniqueFiles.isEmpty()) return
        val nowMillis = System.currentTimeMillis()
        synchronized(cache) {
            removeExpiredLocked(nowMillis)
            cache.remove(uri)
            var retainedTextChars = cache.values.sumOf { item -> item.textChars }
            while (
                cache.size >= MAX_SHARED_URI_REGISTRY_ENTRIES ||
                retainedTextChars > MAX_SHARED_URI_REGISTRY_TEXT_CHARS - entryTextChars
            ) {
                val oldest = cache.entries.firstOrNull() ?: break
                retainedTextChars -= oldest.value.textChars
                cache.remove(oldest.key)
            }
            cache[uri] = CachedFiles(uniqueFiles, nowMillis, entryTextChars)
        }
    }

    /**
     * 获取所有缓存的 URI 和文件列表条目
     *
     * @return 所有缓存条目的列表，每个条目包含 URI 和对应的文件列表
     */
    fun entries(): List<Pair<Uri, List<FileSimpleInfo>>> = synchronized(cache) {
        removeExpiredLocked(System.currentTimeMillis())
        cache.entries.map { item -> item.key to item.value.files }
    }

    fun clear() = synchronized(cache) {
        cache.clear()
    }

    /**
     * 根据路径查找对应的文件列表
     *
     * @param path 要查找的路径（URI 字符串形式）
     * @return 匹配的文件列表，如果未找到则返回 null
     */
    fun findByPath(path: String): List<FileSimpleInfo>? = synchronized(cache) {
        removeExpiredLocked(System.currentTimeMillis())
        cache.entries.firstOrNull { item -> item.key.toString() == path }?.value?.files
    }

    private fun removeExpiredLocked(nowMillis: Long) {
        val iterator = cache.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (nowMillis - entry.value.createdAtMillis >= SHARED_URI_REGISTRY_TTL_MILLIS) {
                iterator.remove()
            }
        }
    }
}

/**
 * 分享处理工具类
 *
 * 负责处理来自系统分享的各种类型内容（文本、单文件、多文件），
 * 并提供打开、保存等操作功能。
 */
object ShareHandler : KoinComponent {
    // 互斥锁，用于串行化分享处理，避免并发更新导致列表出现重复 key
    private val shareMutex = Mutex()
    private val deviceState: DeviceState by inject()
    private val metadataTimeoutHandler = Handler(Looper.getMainLooper())

    private data class DroppedFileEntry(
        val sourcePath: String,
        val relativeName: String,
        val size: Long,
        val mimeType: String?,
        val isDirectory: Boolean = false
    )

    private fun ensureSystemShareDesk(): Share {
        val existing = deviceState.shares.firstOrNull { item -> item.id == SYSTEM_SHARE_DESK_ID }
        if (existing != null) return existing
        return buildSystemShareDesk().also { share -> deviceState.shares.add(share) }
    }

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
    fun handleOpenFile(
        activity: Activity,
        fileState: FileState,
        uri: Uri,
        onComplete: () -> Unit = {},
    ) {
        CoroutineScope(Dispatchers.Main).launch {
            try {
                shareMutex.withLock {
                    handleOpenFileLocked(activity, fileState, uri)
                }
            } finally {
                onComplete()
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

    private data class QueriedDocumentInfo(
        val documentId: String,
        val name: String,
        val size: Long,
        val mimeType: String?,
        val isDirectory: Boolean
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
        val cancellationSignal = CancellationSignal()
        val cancelQuery = Runnable { cancellationSignal.cancel() }
        metadataTimeoutHandler.postDelayed(cancelQuery, SHARE_METADATA_QUERY_TIMEOUT_MILLIS)
        return try {
            var name = "unknown"
            var size = 0L
            var mimeType: String? = null

            contentResolver.query(
                uri,
                arrayOf(
                    OpenableColumns.DISPLAY_NAME,
                    OpenableColumns.SIZE,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                ),
                null,
                null,
                null,
                cancellationSignal,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    val mimeTypeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

                    if (nameIndex != -1) {
                        name = cursor.getString(nameIndex)
                    }
                    if (sizeIndex != -1) {
                        size = cursor.getLong(sizeIndex)
                    }
                    if (mimeTypeIndex != -1) {
                        mimeType = cursor.getString(mimeTypeIndex)
                    }
                }
            }

            FileInfo(name, size, mimeType)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        } finally {
            metadataTimeoutHandler.removeCallbacks(cancelQuery)
            cancellationSignal.cancel()
        }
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
    fun handleSharedText(
        activity: Activity,
        fileState: FileState,
        text: String,
        onComplete: () -> Unit = {},
    ) {
        // 创建对话框布局容器
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(60, 40, 60, 20)
        }

        // 文本内容标签
        val textView = TextView(activity).apply {
            this.text = AppStrings.ui_shared_text_content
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
            this.text = AppStrings.ui_save_file_name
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
            .setTitle(AppStrings.ui_receive_text_share)
            .setView(layout)
            .setPositiveButton(AppStrings.android_action_save) { dialog, _ ->
                // 获取用户输入的文件名，如果为空则使用默认名称
                val targetFileName = fileNameEdit.text.toString().takeIf { item -> item.isNotBlank() } ?: fileName
                val currentPath = fileState.path.value

                // 在 IO 线程中执行文件写入
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val targetFile = File(currentPath, targetFileName)
                        targetFile.writeText(text)

                        // 切换到主线程显示成功提示
                        activity.runOnUiThread {
                            Toast.makeText(activity, AppStrings.ui_text_saved_arg0.format(arg0 = (targetFileName).toString()), Toast.LENGTH_SHORT).show()
                        }

                        // 刷新文件列表
                        fileState.updateFileAndFolder()
                    } catch (e: Exception) {
                        e.printStackTrace()
                        // 切换到主线程显示错误提示
                        activity.runOnUiThread {
                            Toast.makeText(activity, AppStrings.ui_failed_save_arg0.format(arg0 = (e.message).toString()), Toast.LENGTH_LONG).show()
                        }
                    }
                }
                dialog.dismiss()
            }
            .setNegativeButton(AppStrings.ui_cancel) { dialog, _ ->
                dialog.dismiss()
            }
            .setCancelable(true)
            .show()
        onComplete()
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
    fun handleSharedFiles(
        activity: Activity,
        fileState: FileState,
        uris: List<Uri>,
        onComplete: () -> Unit = {},
    ) {
        if (uris.size > MAX_EXTERNAL_SHARE_URI_ITEMS) {
            Toast.makeText(activity, AppStrings.ui_unable_read_shared_file, Toast.LENGTH_SHORT).show()
            onComplete()
            return
        }
        // 去除重复的 URI
        val uniqueUris = uris.distinctBy { item -> item.toString() }
        if (uniqueUris.isEmpty()) {
            Toast.makeText(activity, AppStrings.ui_no_files_process, Toast.LENGTH_SHORT).show()
            onComplete()
            return
        }

        // 单文件直接打开
        if (uniqueUris.size == 1) {
            handleOpenFile(activity, fileState, uniqueUris.first(), onComplete)
            return
        }

        // 在主线程协程中处理
        CoroutineScope(Dispatchers.Main).launch {
            try {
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
                                protocol = FileProtocol.Share,
                                protocolId = SYSTEM_SHARE_DESK_ID,
                            )
                        }
                    }

                    if (sharedFiles.isEmpty()) {
                        Toast.makeText(activity, AppStrings.ui_unable_read_shared_file, Toast.LENGTH_SHORT).show()
                        return@withLock
                    }

                    // 创建虚拟目录 URI（使用时间戳确保唯一性）
                    // 多文件分享用虚拟目录承载，便于在列表中展示
                    val bundleUri = "content://bundle/${System.currentTimeMillis()}".toUri()
                    SharedUriFileRegistry.put(bundleUri, sharedFiles)
                    fileState.updateDesk(FileProtocol.Share, ensureSystemShareDesk(), pathOverride = bundleUri.toString())
                }
            } finally {
                onComplete()
            }
        }
    }

    /**
     * 处理跨应用拖拽导入：
     * - 文件：直接登记为可复制条目
     * - 文件夹：递归展开为文件条目（保留相对路径）
     */
    fun handleDroppedFiles(
        activity: Activity,
        fileState: FileState,
        uris: List<Uri>,
        onComplete: () -> Unit = {}
    ) {
        if (uris.size > MAX_EXTERNAL_SHARE_URI_ITEMS) {
            Toast.makeText(activity, AppStrings.ui_no_importable_files_detected, Toast.LENGTH_SHORT).show()
            onComplete()
            return
        }
        val uniqueUris = uris.distinctBy { item -> item.toString() }
        if (uniqueUris.isEmpty()) {
            onComplete()
            return
        }

        CoroutineScope(Dispatchers.Main).launch {
            try {
                shareMutex.withLock {
                    val droppedEntries = withContext(Dispatchers.IO) {
                        uniqueUris.flatMap { uri ->
                            collectDroppedEntries(activity, uri)
                        }
                    }

                    if (droppedEntries.isEmpty()) {
                        Toast.makeText(activity, AppStrings.ui_no_importable_files_detected, Toast.LENGTH_SHORT).show()
                        return@withLock
                    }

                    val now = System.currentTimeMillis()
                    val bundleUri = "content://bundle/${System.currentTimeMillis()}".toUri()
                    val registryEntries = buildDroppedRegistryEntries(
                        bundlePath = bundleUri.toString(),
                        droppedEntries = droppedEntries,
                        now = now
                    )
                    registryEntries.forEach { (path, files) ->
                        SharedUriFileRegistry.put(path, files)
                    }
                    fileState.updateDesk(
                        FileProtocol.Share,
                        ensureSystemShareDesk(),
                        pathOverride = bundleUri.toString()
                    )
                }
            } finally {
                onComplete()
            }
        }
    }

    private fun collectDroppedEntries(activity: Activity, uri: Uri): List<DroppedFileEntry> {
        val resolver = activity.contentResolver

        if (DocumentsContract.isTreeUri(uri)) {
            val treeEntries = collectTreeUriEntries(resolver, uri)
            if (treeEntries.isNotEmpty()) return treeEntries
        }

        if (DocumentsContract.isDocumentUri(activity, uri)) {
            val documentEntries = collectDocumentUriEntries(activity, resolver, uri)
            if (documentEntries.isNotEmpty()) return documentEntries
        }

        val info = getFileInfoFromUri(resolver, uri) ?: return emptyList()
        val isDirectory = info.mimeType == DocumentsContract.Document.MIME_TYPE_DIR
        val resolvedLocalPath = resolveExternalStorageDocumentPath(activity, uri)

        if (isDirectory && resolvedLocalPath != null) {
            val localEntries = collectLocalDirectoryEntries(
                rootAbsolutePath = resolvedLocalPath,
                rootRelativeName = info.name
            )
            if (localEntries.isNotEmpty()) return localEntries
        }
        val fallbackSourcePath = if (!isDirectory && resolvedLocalPath != null && File(resolvedLocalPath).isFile) {
            resolvedLocalPath
        } else {
            uri.toString()
        }
        return listOf(
            DroppedFileEntry(
                sourcePath = fallbackSourcePath,
                relativeName = info.name,
                size = info.size.coerceAtLeast(0L),
                mimeType = info.mimeType,
                isDirectory = isDirectory
            )
        )
    }

    private fun collectTreeUriEntries(resolver: ContentResolver, treeUri: Uri): List<DroppedFileEntry> {
        val treeDocumentId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return emptyList()
        val authority = treeUri.authority ?: return emptyList()
        val rootDocumentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocumentId)
        val rootInfo = queryDocumentInfo(resolver, rootDocumentUri)
        val rootName = rootInfo?.name?.takeIf { item -> item.isNotBlank() } ?: "dropped"

        if (rootInfo != null && !rootInfo.isDirectory) {
            return listOf(
                DroppedFileEntry(
                    sourcePath = rootDocumentUri.toString(),
                    relativeName = rootName,
                    size = rootInfo.size,
                    mimeType = rootInfo.mimeType,
                    isDirectory = false
                )
            )
        }

        return collectDocumentTreeEntries(
            resolver = resolver,
            rootUriForBuild = treeUri,
            authority = authority,
            rootDocumentId = treeDocumentId,
            rootRelativePath = rootName,
            useTreeContext = true
        )
    }

    private fun buildDroppedRegistryEntries(
        bundlePath: String,
        droppedEntries: List<DroppedFileEntry>,
        now: Long
    ): Map<Uri, List<FileSimpleInfo>> {
        val directoryChildren = linkedMapOf<String, MutableList<FileSimpleInfo>>()

        fun children(path: String): MutableList<FileSimpleInfo> {
            return directoryChildren.getOrPut(path) { mutableListOf() }
        }

        fun createDirectory(parentPath: String, name: String): String {
            val encodedName = Uri.encode(name)
            val normalizedParent = parentPath.trimEnd('/')
            val directoryPath = "$normalizedParent/$encodedName"
            val parentChildren = children(parentPath)
            if (parentChildren.none { item ->
                    item.isDirectory && item.name == name && item.path == directoryPath
                }
            ) {
                parentChildren += FileSimpleInfo(
                    name = name,
                    description = "",
                    isDirectory = true,
                    isHidden = false,
                    path = directoryPath,
                    mineType = "",
                    size = 0,
                    createdDate = now,
                    updatedDate = now,
                    protocol = FileProtocol.Share,
                    protocolId = SYSTEM_SHARE_DESK_ID,
                )
            }
            children(directoryPath)
            return directoryPath
        }

        children(bundlePath)

        droppedEntries.forEach { entry ->
            val segments = entry.relativeName
                .split('/')
                .map { item -> item.trim() }
                .filter { item -> item.isNotEmpty() }
            if (segments.isEmpty()) return@forEach

            var currentDirectoryPath = bundlePath
            val directoryDepth = if (entry.isDirectory) segments.size else segments.lastIndex
            for (index in 0 until directoryDepth) {
                currentDirectoryPath = createDirectory(currentDirectoryPath, segments[index])
            }
            if (entry.isDirectory) return@forEach

            val fileName = segments.last()
            val targetChildren = children(currentDirectoryPath)
            val sourcePath = entry.sourcePath
            if (targetChildren.none { item ->
                    !item.isDirectory && item.name == fileName && item.path == sourcePath
                }
            ) {
                targetChildren += FileSimpleInfo(
                    name = fileName,
                    description = "",
                    isDirectory = false,
                    isHidden = false,
                    path = sourcePath,
                    mineType = entry.mimeType ?: "",
                    size = entry.size,
                    createdDate = now,
                    updatedDate = now,
                    protocol = FileProtocol.Share,
                    protocolId = SYSTEM_SHARE_DESK_ID,
                )
            }
        }

        return directoryChildren.mapKeys { (path, _) -> path.toUri() }
            .mapValues { (_, files) -> files.toList() }
    }

    private fun collectDocumentUriEntries(
        activity: Activity,
        resolver: ContentResolver,
        documentUri: Uri
    ): List<DroppedFileEntry> {
        if (!DocumentsContract.isDocumentUri(activity, documentUri)) return emptyList()

        val authority = documentUri.authority ?: return emptyList()
        val info = queryDocumentInfo(resolver, documentUri) ?: return emptyList()
        val rootName = info.name.takeIf { item -> item.isNotBlank() } ?: "dropped"
        if (!info.isDirectory) {
            return listOf(
                DroppedFileEntry(
                    sourcePath = documentUri.toString(),
                    relativeName = rootName,
                    size = info.size,
                    mimeType = info.mimeType,
                    isDirectory = false
                )
            )
        }

        return collectDocumentTreeEntries(
            resolver = resolver,
            rootUriForBuild = documentUri,
            authority = authority,
            rootDocumentId = info.documentId,
            rootRelativePath = rootName,
            useTreeContext = false
        )
    }

    private fun collectDocumentTreeEntries(
        resolver: ContentResolver,
        rootUriForBuild: Uri,
        authority: String,
        rootDocumentId: String,
        rootRelativePath: String,
        useTreeContext: Boolean
    ): List<DroppedFileEntry> {
        val output = mutableListOf<DroppedFileEntry>()
        val startedAtMs = System.currentTimeMillis()
        val traversalBudget = TraversalBudgetTracker(
            startedAtMs = startedAtMs,
            nowMs = System::currentTimeMillis,
        )
        val rootRelative = UntrustedRelativePath.parse(rootRelativePath)
        traversalBudget.visit(rootDocumentId, rootRelative, 0)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        fun buildDocumentUri(documentId: String): Uri {
            return if (useTreeContext) {
                DocumentsContract.buildDocumentUriUsingTree(rootUriForBuild, documentId)
            } else {
                DocumentsContract.buildDocumentUri(authority, documentId)
            }
        }

        fun buildChildrenUri(documentId: String): Uri {
            return if (useTreeContext) {
                DocumentsContract.buildChildDocumentsUriUsingTree(rootUriForBuild, documentId)
            } else {
                DocumentsContract.buildChildDocumentsUri(authority, documentId)
            }
        }

        fun walk(documentId: String, relativePath: UntrustedRelativePath, depth: Int) {
            val childrenUri = buildChildrenUri(documentId)
            val queried = queryContentProviderWithDeadline(resolver, childrenUri, projection) { cursor ->
                val idIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val mimeTypeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                if (idIndex == -1 || mimeTypeIndex == -1) {
                    throw SecurityBoundaryException(
                        "TRAVERSAL_INCOMPLETE",
                        "Document provider omitted required traversal fields",
                    )
                }
                while (cursor.moveToNext()) {
                    val childId = cursor.getString(idIndex)
                        ?: throw SecurityBoundaryException(
                            "TRAVERSAL_INCOMPLETE",
                            "Document provider returned an entry without an identity",
                        )
                    val childName = if (nameIndex != -1 && !cursor.isNull(nameIndex)) {
                        cursor.getString(nameIndex)
                    } else {
                        null
                    }?.takeIf { item -> item.isNotBlank() }
                        ?: throw SecurityBoundaryException(
                            "UNSAFE_PATH",
                            "Document provider returned an entry without a safe name",
                        )
                    val childRelative = UntrustedRelativePath.parse(
                        "${relativePath.normalized}/$childName"
                    )
                    traversalBudget.visit(childId, childRelative, depth + 1)
                    val childMimeType = if (!cursor.isNull(mimeTypeIndex)) {
                        cursor.getString(mimeTypeIndex)
                    } else {
                        null
                    }

                    if (childMimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                        walk(childId, childRelative, depth + 1)
                        continue
                    }

                    val childSize = if (sizeIndex != -1 && !cursor.isNull(sizeIndex)) {
                        cursor.getLong(sizeIndex).coerceAtLeast(0L)
                    } else {
                        0L
                    }
                    output += DroppedFileEntry(
                        sourcePath = buildDocumentUri(childId).toString(),
                        relativeName = childRelative.normalized,
                        size = childSize,
                        mimeType = childMimeType,
                        isDirectory = false
                    )
                }
                true
            } ?: throw SecurityBoundaryException(
                    "TRAVERSAL_INCOMPLETE",
                    "Document provider returned no traversal cursor",
                )
            check(queried)
        }

        walk(rootDocumentId, rootRelative, 0)
        return output
    }

    private fun queryDocumentInfo(resolver: ContentResolver, documentUri: Uri): QueriedDocumentInfo? {
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        return runCatching {
            queryContentProviderWithDeadline(resolver, documentUri, projection) { cursor ->
                if (!cursor.moveToFirst()) return@queryContentProviderWithDeadline null

                val documentIdIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val mimeTypeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                if (documentIdIndex == -1 || mimeTypeIndex == -1) {
                    return@queryContentProviderWithDeadline null
                }

                val documentId = cursor.getString(documentIdIndex)
                    ?: return@queryContentProviderWithDeadline null
                val name = if (nameIndex != -1 && !cursor.isNull(nameIndex)) {
                    cursor.getString(nameIndex)
                } else {
                    null
                }?.takeIf { item -> item.isNotBlank() } ?: "unknown"
                val size = if (sizeIndex != -1 && !cursor.isNull(sizeIndex)) {
                    cursor.getLong(sizeIndex).coerceAtLeast(0L)
                } else {
                    0L
                }
                val mimeType = if (!cursor.isNull(mimeTypeIndex)) {
                    cursor.getString(mimeTypeIndex)
                } else {
                    null
                }

                QueriedDocumentInfo(
                    documentId = documentId,
                    name = name,
                    size = size,
                    mimeType = mimeType,
                    isDirectory = mimeType == DocumentsContract.Document.MIME_TYPE_DIR
                )
            }
        }.getOrNull()
    }

    private inline fun <T> queryContentProviderWithDeadline(
        resolver: ContentResolver,
        uri: Uri,
        projection: Array<String>,
        block: (Cursor) -> T,
    ): T? {
        val cancellationSignal = CancellationSignal()
        val cancelQuery = Runnable { cancellationSignal.cancel() }
        metadataTimeoutHandler.postDelayed(cancelQuery, SHARE_METADATA_QUERY_TIMEOUT_MILLIS)
        return try {
            resolver.query(uri, projection, null, null, null, cancellationSignal)?.use(block)
        } finally {
            metadataTimeoutHandler.removeCallbacks(cancelQuery)
            cancellationSignal.cancel()
        }
    }

    private fun resolveExternalStorageDocumentPath(activity: Activity, uri: Uri): String? {
        if (uri.scheme == "file") return uri.path
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        if (uri.authority != "com.android.externalstorage.documents") return null
        if (!DocumentsContract.isDocumentUri(activity, uri)) return null

        val documentId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        if (documentId.startsWith("raw:")) {
            return documentId.removePrefix("raw:")
        }

        val split = documentId.split(":", limit = 2)
        if (split.isEmpty()) return null

        val volumeId = split[0]
        val relativePath = if (split.size > 1) split[1] else ""
        val basePath = if (volumeId.equals("primary", ignoreCase = true)) {
            Environment.getExternalStorageDirectory().absolutePath
        } else {
            "/storage/$volumeId"
        }

        return if (relativePath.isBlank()) {
            basePath
        } else {
            "$basePath/$relativePath"
        }
    }

    private fun collectLocalDirectoryEntries(
        rootAbsolutePath: String,
        rootRelativeName: String
    ): List<DroppedFileEntry> {
        val root = File(rootAbsolutePath).absoluteFile.normalize()
        if (!root.exists() || !root.isDirectory || root.canonicalFile != root) return emptyList()

        val entries = mutableListOf<DroppedFileEntry>()
        val rootRelative = UntrustedRelativePath.parse(rootRelativeName)
        val startedAtMs = System.currentTimeMillis()
        val traversalBudget = TraversalBudgetTracker(
            startedAtMs = startedAtMs,
            nowMs = System::currentTimeMillis,
        )
        traversalBudget.visit(root.canonicalPath, rootRelative, 0)

        fun walk(directory: File, relativePath: UntrustedRelativePath, depth: Int) {
            val children = directory.listFiles()
                ?: throw SecurityBoundaryException(
                    "TRAVERSAL_INCOMPLETE",
                    "Local directory could not be enumerated",
                )

            if (children.isEmpty()) {
                entries += DroppedFileEntry(
                    sourcePath = directory.absolutePath,
                    relativeName = relativePath.normalized,
                    size = 0,
                    mimeType = DocumentsContract.Document.MIME_TYPE_DIR,
                    isDirectory = true
                )
                return
            }

            children.forEach { child ->
                val absoluteChild = child.absoluteFile.normalize()
                val canonicalChild = child.canonicalFile
                if (
                    canonicalChild != absoluteChild ||
                    canonicalChild.path != root.path &&
                    !canonicalChild.path.startsWith(root.path + File.separator)
                ) {
                    throw SecurityBoundaryException(
                        "SYMLINK_DESTINATION",
                        "Local traversal contains a symbolic-link or escaping entry",
                    )
                }
                val childRelativePath = UntrustedRelativePath.parse(
                    "${relativePath.normalized}/${child.name}"
                )
                traversalBudget.visit(canonicalChild.path, childRelativePath, depth + 1)
                if (canonicalChild.isDirectory) {
                    walk(canonicalChild, childRelativePath, depth + 1)
                } else {
                    entries += DroppedFileEntry(
                        sourcePath = canonicalChild.absolutePath,
                        relativeName = childRelativePath.normalized,
                        size = canonicalChild.length().coerceAtLeast(0L),
                        mimeType = null,
                        isDirectory = false
                    )
                }
            }
        }

        walk(root, rootRelative, 0)

        if (entries.isEmpty()) {
            entries += DroppedFileEntry(
                sourcePath = root.absolutePath,
                relativeName = rootRelative.normalized,
                size = 0,
                mimeType = DocumentsContract.Document.MIME_TYPE_DIR,
                isDirectory = true
            )
        }
        return entries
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
                Toast.makeText(activity, AppStrings.ui_unable_read_file_information, Toast.LENGTH_SHORT).show()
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
                protocol = FileProtocol.Share,
                protocolId = SYSTEM_SHARE_DESK_ID,
            )
            SharedUriFileRegistry.put(uri, listOf(sharedFile))

            fileState.updateDesk(FileProtocol.Share, ensureSystemShareDesk(), pathOverride = uri.toString())


            // 以下是注释掉的旧实现代码，保留用于参考
            // 旧版本使用对话框提供AppStrings.ui_open和AppStrings.ui_save_current_directory两个选项
//                val currentPath = fileState.path.value
//
//                // 显示对话框
//                AlertDialog.Builder(activity)
//                    .setTitle(AppStrings.ui_open_file)
//                    .setMessage(
//                        AppStrings.ui_file_arg0_arg1.format(arg0 = (fileInfo.name).toString(), arg1 = (fileInfo.size.formatFileSize()).toString()) +
//                            AppStrings.ui_select_open_view_file_directly_select_save_current_directory +
//                            AppStrings.ui_current_location_arg0.format(arg0 = (currentPath).toString())
//                    )
//                    .setPositiveButton(AppStrings.ui_open) { dialog, _ ->
//                        val type = fileInfo.mimeType ?: activity.contentResolver.getType(uri)
//                        try {
//                            openUri(activity, uri, type)
//                        } catch (e: ActivityNotFoundException) {
//                            Toast.makeText(activity, AppStrings.ui_there_no_application_available_open_file, Toast.LENGTH_SHORT).show()
//                        } catch (e: Exception) {
//                            Toast.makeText(activity, AppStrings.ui_unable_open_file_arg0.format(arg0 = (e.message).toString()), Toast.LENGTH_SHORT).show()
//                        }
//                        dialog.dismiss()
//                    }
//                    .setNeutralButton(AppStrings.ui_save_current_directory) { dialog, _ ->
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
//                                    Toast.makeText(activity, AppStrings.ui_file_saved, Toast.LENGTH_SHORT).show()
//
//                                    // 打开文件
//                                    try {
//                                        MainActivity.openFile(targetFile.absolutePath)
//                                    } catch (e: Exception) {
//                                        Toast.makeText(activity, AppStrings.ui_unable_open_file_arg0.format(arg0 = (e.message).toString()), Toast.LENGTH_SHORT).show()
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
//                    .setNegativeButton(AppStrings.ui_cancel) { dialog, _ ->
//                        dialog.dismiss()
//                    }
//                    .setCancelable(true)
//                    .show()
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(
                activity,
                AppStrings.ui_processing_file_failed_arg0.format(arg0 = e.message.orEmpty()),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
}
