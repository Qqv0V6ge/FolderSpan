package app.filemanager.share

import android.content.Intent
import android.net.Uri
import android.os.Build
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

    fun handle(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> handleSend(intent)
            Intent.ACTION_SEND_MULTIPLE -> handleSendMultiple(intent)
            Intent.ACTION_VIEW -> handleView(intent)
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
