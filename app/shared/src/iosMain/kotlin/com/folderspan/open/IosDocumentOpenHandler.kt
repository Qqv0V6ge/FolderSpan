@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.folderspan.open

import com.folderspan.utils.FileAccessPermission
import strings.AppStrings

import com.folderspan.data.file.FileProtocol
import com.folderspan.di.initKoin
import com.folderspan.share.openIncomingFilesInFileShare
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.main.MainState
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

private val openScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

fun handleIosDocumentOpen(url: NSURL?) {
    handleIosDocumentOpenSources(listOfNotNull(url))
}

fun handleIosDocumentOpenUrls(urls: NSArray) {
    val sourceUrls = buildList {
        repeat(urls.count.toInt()) { index ->
            (urls.objectAtIndex(index.toULong()) as? NSURL)?.let(::add)
        }
    }
    handleIosDocumentOpenSources(sourceUrls)
}

private fun handleIosDocumentOpenSources(urls: List<NSURL>) {
    val sources = urls.mapNotNull { sourceUrl ->
        val sourcePath = sourceUrl.path?.trim().orEmpty()
        sourcePath.takeIf { it.isNotEmpty() }?.let { path ->
            IosDocumentSource(sourceUrl, path)
        }
    }.distinctBy { source -> source.path }
    if (sources.isEmpty()) return

    initKoin()
    val koin = KoinPlatformTools.defaultContext().get()
    val fileShareState = koin.get<FileShareState>()
    val mainState = koin.get<MainState>()

    openScope.launch {
        val sourceResults = withContext(Dispatchers.Default) {
            sources.map { source ->
                IosSecurityScopeStore.register(source.url)
                source.path to FileUtils.getFile(FileAccessPermission.Allowed, source.path)
                    .onFailure { error ->
                        LogKit.e(AppStrings.ui_ios_failed_open_file_place_arg0_arg1.format(arg0 = (source.path).toString(), arg1 = (error.message).toString()), error)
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
        val openedFiles = sourceResults.mapNotNull { (_, file) -> file }
        if (openedFiles.isEmpty()) return@launch

        val retainedPaths = openedFiles.map { item -> item.path }
        openIncomingFilesInFileShare(
            files = openedFiles,
            fileShareState = fileShareState,
            mainState = mainState,
            releaseResources = { IosSecurityScopeStore.unregister(retainedPaths) },
        )
    }
}

private data class IosDocumentSource(
    val url: NSURL,
    val path: String,
)
