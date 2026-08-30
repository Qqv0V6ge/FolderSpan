@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.folderspan.open

import com.folderspan.data.file.FileProtocol
import com.folderspan.di.initKoin
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.state.file.ExternalFileReceiveCoordinator
import com.folderspan.ui.state.file.ExternalReceiveBatch
import com.folderspan.ui.state.file.ExternalReceiveEntry
import com.folderspan.ui.state.file.ExternalReceiveFileStatePresenter
import com.folderspan.ui.state.file.ExternalReceiveSourceType
import com.folderspan.ui.state.file.newExternalReceiveBatchId
import com.folderspan.ui.state.main.MainState
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.IosSecurityScopeStore
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.mp.KoinPlatformTools
import platform.Foundation.NSArray
import platform.Foundation.NSURL
import strings.AppStrings

private val openScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

fun handleIosDocumentOpen(url: NSURL?) {
    handleIosDocumentOpenSources(
        urls = listOfNotNull(url),
        sourceType = ExternalReceiveSourceType.IosDocumentOpen,
    )
}

fun handleIosDocumentOpenUrls(urls: NSArray) {
    handleIosDocumentOpenSources(
        urls = urls.toNsUrlList(),
        sourceType = ExternalReceiveSourceType.IosDocumentOpen,
    )
}

fun handleIosShareExtensionFiles(urls: NSArray) {
    handleIosDocumentOpenSources(
        urls = urls.toNsUrlList(),
        sourceType = ExternalReceiveSourceType.IosShareExtension,
    )
}

private fun NSArray.toNsUrlList(): List<NSURL> = buildList {
    repeat(count.toInt()) { index ->
        (objectAtIndex(index.toULong()) as? NSURL)?.let(::add)
    }
}

private fun handleIosDocumentOpenSources(
    urls: List<NSURL>,
    sourceType: ExternalReceiveSourceType,
) {
    val sources = urls.mapNotNull { sourceUrl ->
        val sourcePath = sourceUrl.path?.trim().orEmpty()
        sourcePath.takeIf { it.isNotEmpty() }?.let { path ->
            IosDocumentSource(sourceUrl, path)
        }
    }.distinctBy { source -> source.path }
    if (sources.isEmpty()) return

    initKoin()
    val koin = KoinPlatformTools.defaultContext().get()
    val receiveCoordinator = koin.get<ExternalFileReceiveCoordinator>()
    val receivePresenter = koin.get<ExternalReceiveFileStatePresenter>()
    val mainState = koin.get<MainState>()

    openScope.launch {
        val sourceResults = withContext(Dispatchers.Default) {
            sources.map { source ->
                IosSecurityScopeStore.register(source.url)
                source.path to FileUtils.getFile(FileAccessPermission.Allowed, source.path)
                    .onFailure { error ->
                        LogKit.e(AppStrings.ui_ios_external_file_reading_failed_type_arg0.format(arg0 = (error::class.simpleName.orEmpty()).toString()))
                    }
                    .getOrNull()
                    ?.withCopy(
                        protocol = FileProtocol.Local,
                        protocolId = "",
                    )
            }
        }
        val failedPaths = sourceResults.mapNotNull { (path, file) -> path.takeIf { file == null } }
        IosSecurityScopeStore.unregister(failedPaths)
        if (sourceType == ExternalReceiveSourceType.IosShareExtension) {
            failedPaths.forEach { path ->
                FileUtils.deleteFile(FileAccessPermission.Allowed, path)
            }
        }
        val openedFiles = sourceResults.mapNotNull { (_, file) -> file }
        if (openedFiles.isEmpty()) return@launch

        val retainedPaths = openedFiles.map { item -> item.path }
        val batch = ExternalReceiveBatch(
            id = newExternalReceiveBatchId(
                if (sourceType == ExternalReceiveSourceType.IosShareExtension) {
                    "ios-share-extension"
                } else {
                    "ios-open"
                }
            ),
            entries = openedFiles.map { file ->
                ExternalReceiveEntry(
                    sourceIdentity = "ios-security-scope:${file.path}",
                    path = file.path,
                    displayName = file.name,
                    size = file.size,
                    contentType = file.mineType,
                    sourceType = sourceType,
                )
            },
            sourceType = sourceType,
            release = {
                IosSecurityScopeStore.unregister(retainedPaths)
                if (sourceType == ExternalReceiveSourceType.IosShareExtension) {
                    retainedPaths.forEach { path ->
                        FileUtils.deleteFile(FileAccessPermission.Allowed, path)
                    }
                }
            },
        )
        val result = receiveCoordinator.submit(batch)
        if (result.failure == null && result.acceptedCount > 0) {
            mainState.requestOpenScreen(AppRoute.Home)
            receiveCoordinator.currentBatch.value?.let(receivePresenter::open)
        }
    }
}

private data class IosDocumentSource(
    val url: NSURL,
    val path: String,
)
