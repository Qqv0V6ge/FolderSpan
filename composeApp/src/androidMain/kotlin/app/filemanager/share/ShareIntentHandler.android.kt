package app.filemanager.share

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.DragEvent
import android.view.DragAndDropPermissions
import app.filemanager.MainActivity
import app.filemanager.ui.state.file.FileState
import app.filemanager.utils.ShareHandler

/**
 * 负责处理所有入口 Intent 中的分享/查看操作，并同步到 FileState。
 */
class ShareIntentHandler(
    private val activity: MainActivity,
    private val fileState: FileState
) {
    private val heldDropPermissions = mutableListOf<DragAndDropPermissions>()

    fun handle(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> handleSend(intent)
            Intent.ACTION_SEND_MULTIPLE -> handleSendMultiple(intent)
            Intent.ACTION_VIEW -> handleView(intent)
        }
    }

    /**
     * 处理系统拖拽事件（跨应用拖拽）。
     */
    fun handleDragEvent(event: DragEvent): Boolean {
        return when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> {
                event.clipDescription != null || event.clipData != null
            }

            DragEvent.ACTION_DROP -> {
                val uris = extractUris(event.clipData)
                if (uris.isEmpty()) {
                    false
                } else {
                    requestDropPermissions(event)?.let { permission ->
                        heldDropPermissions += permission
                    }
                    ShareHandler.handleDroppedFiles(activity, fileState, uris)
                    true
                }
            }

            else -> false
        }
    }

    /**
     * 响应 ACTION_SEND：区分文本分享及单文件分享。
     */
    private fun handleSend(intent: Intent) {
        if (intent.type?.startsWith("text/") == true) {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { sharedText ->
                ShareHandler.handleSharedText(activity, fileState, sharedText)
            }
        } else {
            intent.getParcelableUriExtra(Intent.EXTRA_STREAM)?.let { uri ->
                ShareHandler.handleSharedFiles(activity, fileState, listOf(uri))
            }
        }
    }

    /**
     * 响应 ACTION_SEND_MULTIPLE：批量导入分享的文件列表。
     */
    private fun handleSendMultiple(intent: Intent) {
        intent.getParcelableUriListExtra(Intent.EXTRA_STREAM)?.let { uris ->
            ShareHandler.handleSharedFiles(activity, fileState, uris)
        }
    }

    /**
     * 响应 ACTION_VIEW：直接打开外部传入的文件 URI。
     */
    private fun handleView(intent: Intent) {
        intent.data?.let { uri ->
            ShareHandler.handleOpenFile(activity, fileState, uri)
        }
    }

    private fun requestDropPermissions(event: DragEvent): DragAndDropPermissions? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        return runCatching { activity.requestDragAndDropPermissions(event) }.getOrNull()
    }

    private fun extractUris(clipData: ClipData?): List<Uri> {
        if (clipData == null) return emptyList()
        val uris = mutableListOf<Uri>()
        for (index in 0 until clipData.itemCount) {
            val item = clipData.getItemAt(index)
            item.uri?.let { uris += it }
            if (item.uri == null) {
                item.intent?.data?.let { uris += it }
            }
        }
        return uris.distinctBy { item -> item.toString() }
    }

    fun releaseDropPermissions() {
        heldDropPermissions.forEach { permission ->
            runCatching { permission.release() }
        }
        heldDropPermissions.clear()
    }

    /**
     * 兼容 API <33 的 getParcelableExtra。
     */
    private fun Intent.getParcelableUriExtra(name: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(name, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(name)
        }
    }

    /**
     * 兼容 API <33 的 getParcelableArrayListExtra。
     */
    private fun Intent.getParcelableUriListExtra(name: String): ArrayList<Uri>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableArrayListExtra(name, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableArrayListExtra(name)
        }
    }
}
