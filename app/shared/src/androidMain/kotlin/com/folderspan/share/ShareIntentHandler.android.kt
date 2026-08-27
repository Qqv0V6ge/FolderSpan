package com.folderspan.share

import android.app.Activity
import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.DragAndDropPermissions
import android.view.DragEvent
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.state.file.ClipboardUrlDownloadCoordinator
import com.folderspan.ui.state.file.ExternalFileReceiveCoordinator
import com.folderspan.ui.state.file.ExternalReceiveBatch
import com.folderspan.ui.state.file.ExternalReceiveEntry
import com.folderspan.ui.state.file.ExternalReceiveFileStatePresenter
import com.folderspan.ui.state.file.ExternalReceiveSourceType
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.file.ShareListDropRegistry
import com.folderspan.ui.state.file.ShareListDropResourceRegistry
import com.folderspan.ui.state.file.newExternalReceiveBatchId
import com.folderspan.ui.state.main.MainState
import com.folderspan.utils.ShareHandler

/**
 * 负责处理所有入口 Intent 中的分享/查看操作。
 */
class ShareIntentHandler(
    private val activity: Activity,
    private val fileState: FileState,
    private val mainState: MainState,
    private val receiveCoordinator: ExternalFileReceiveCoordinator,
    private val receivePresenter: ExternalReceiveFileStatePresenter,
    private val clipboardUrlDownloadCoordinator: ClipboardUrlDownloadCoordinator,
) {
    private val heldDropPermissions = mutableListOf<DragAndDropPermissions>()
    private var preparedShareIntent: Intent? = null

    fun hasShareData(intent: Intent?): Boolean {
        return intent != null && when (intent.action) {
            Intent.ACTION_SEND -> hasSendData(intent)
            Intent.ACTION_SEND_MULTIPLE -> hasSendMultipleData(intent)
            Intent.ACTION_VIEW -> hasGrantedContentViewUri(intent)
            else -> false
        }
    }

    fun prepare(intent: Intent?) {
        if (!hasShareData(intent) || preparedShareIntent === intent) return
        preparedShareIntent = intent
        fileState.beginExternalShareHandling()
    }

    fun handle(intent: Intent?): Boolean {
        if (!hasShareData(intent)) {
            return false
        }
        val isPrepared = preparedShareIntent === intent
        preparedShareIntent = null
        if (!isPrepared) {
            fileState.beginExternalShareHandling()
        }
        var completed = false
        fun complete() {
            if (completed) return
            completed = true
            fileState.endExternalShareHandling()
        }

        val submitted = runCatching {
            when (intent?.action) {
                Intent.ACTION_SEND -> handleSend(intent) { complete() }
                Intent.ACTION_SEND_MULTIPLE -> handleSendMultiple(intent) { complete() }
                Intent.ACTION_VIEW -> handleView(intent) { complete() }
                else -> false
            }
        }.getOrElse { error ->
            complete()
            throw error
        }
        if (!submitted) {
            complete()
        }
        return true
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
                val permission = requestDropPermissions(event) ?: return false
                val uris = extractGrantedContentUris(event.clipData)
                if (uris.isEmpty()) {
                    runCatching { permission.release() }
                    false
                } else if (ShareListDropRegistry.hasReceiver()) {
                    ShareHandler.handleDroppedFilesForShare(activity, fileState, uris) { result ->
                        when {
                            result.deliveredToShareList -> {
                                ShareListDropResourceRegistry.register(result.referencedPaths) {
                                    ShareHandler.releaseDroppedRegistry(result.registryPaths)
                                    runCatching { permission.release() }
                                }
                            }
                            result.retainPermission -> heldDropPermissions += permission
                            else -> runCatching { permission.release() }
                        }
                    }
                    true
                } else {
                    heldDropPermissions += permission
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
    private fun handleSend(intent: Intent, onComplete: () -> Unit): Boolean {
        if (intent.type?.startsWith("text/") == true) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return false
            openHomeScreen()
            clipboardUrlDownloadCoordinator.showContent(sharedText)
            onComplete()
            return true
        }
        val uri = grantedShareUri(intent, intent.getParcelableUriExtra(Intent.EXTRA_STREAM)) ?: return false
        handleSharedFiles(listOf(uri), onComplete)
        return true
    }

    /**
     * 响应 ACTION_SEND_MULTIPLE：批量导入分享的文件列表。
     */
    private fun handleSendMultiple(intent: Intent, onComplete: () -> Unit): Boolean {
        val uris = grantedShareUris(intent, intent.getParcelableUriListExtra(Intent.EXTRA_STREAM))
        if (uris.isEmpty()) return false
        handleSharedFiles(uris, onComplete)
        return true
    }

    /**
     * 响应 ACTION_VIEW：展示外部传入文件的元数据。
     */
    private fun handleView(intent: Intent, onComplete: () -> Unit): Boolean {
        if (!hasGrantedContentViewUri(intent)) return false
        val uri = intent.data ?: return false
        handleSharedFiles(listOf(uri), onComplete)
        return true
    }

    private fun hasGrantedContentViewUri(intent: Intent): Boolean {
        return grantedShareUri(intent, intent.data) != null
    }

    private fun grantedShareUri(intent: Intent, uri: Uri?): Uri? {
        if (uri == null) return null
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        return uri.takeIf { hasSystemUriGrant(uri) }
    }

    private fun hasSystemUriGrant(uri: Uri): Boolean {
        return activity.checkUriPermission(
            uri,
            android.os.Process.myPid(),
            android.os.Process.myUid(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun grantedShareUris(intent: Intent, uris: List<Uri>?): List<Uri> {
        if (uris.isNullOrEmpty()) return emptyList()
        return uris.mapNotNull { uri -> grantedShareUri(intent, uri) }
    }

    private fun handleSharedFiles(uris: List<Uri>, onComplete: () -> Unit) {
        ShareHandler.prepareExternalSharedFiles(activity, uris) { files ->
            val sourceType = ExternalReceiveSourceType.AndroidShareIntent
            val batch = ExternalReceiveBatch(
                id = newExternalReceiveBatchId("android-share"),
                entries = files.map { file ->
                    ExternalReceiveEntry(
                        sourceIdentity = "android-uri:${file.path}",
                        path = file.path,
                        displayName = file.name,
                        size = file.size,
                        contentType = file.mineType,
                        sourceType = sourceType,
                    )
                },
                sourceType = sourceType,
            )
            val result = receiveCoordinator.submit(batch)
            if (result.failure == null && result.acceptedCount > 0) {
                openHomeScreen()
                receiveCoordinator.currentBatch.value?.let(receivePresenter::open)
            }
            onComplete()
        }
    }

    private fun openHomeScreen() {
        if (mainState.currentRoute != AppRoute.Home) {
            mainState.requestOpenScreen(AppRoute.Home)
        }
    }

    private fun hasSendData(intent: Intent): Boolean {
        return if (intent.type?.startsWith("text/") == true) {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.isNotBlank() == true
        } else {
            grantedShareUri(intent, intent.getParcelableUriExtra(Intent.EXTRA_STREAM)) != null
        }
    }

    private fun hasSendMultipleData(intent: Intent): Boolean {
        return grantedShareUris(intent, intent.getParcelableUriListExtra(Intent.EXTRA_STREAM)).isNotEmpty()
    }

    private fun requestDropPermissions(event: DragEvent): DragAndDropPermissions? {
        return runCatching { activity.requestDragAndDropPermissions(event) }.getOrNull()
    }

    private fun extractGrantedContentUris(clipData: ClipData?): List<Uri> {
        if (clipData == null) return emptyList()
        val uris = mutableListOf<Uri>()
        for (index in 0 until clipData.itemCount) {
            val uri = clipData.getItemAt(index).uri ?: continue
            if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
                uris += uri
            }
        }
        return uris.distinctBy { item -> item.toString() }
    }

    fun releaseDropPermissions() {
        if (preparedShareIntent != null) {
            fileState.endExternalShareHandling()
            preparedShareIntent = null
        }
        heldDropPermissions.forEach { permission ->
            runCatching { permission.release() }
        }
        heldDropPermissions.clear()
        ShareListDropResourceRegistry.releaseAll()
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
