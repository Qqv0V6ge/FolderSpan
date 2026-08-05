@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.folderspan.open

import com.folderspan.utils.FileAccessPermission
import strings.AppStrings

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.PathInfo
import com.folderspan.data.main.Local
import com.folderspan.di.initKoin
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.HomeState
import com.folderspan.utils.FileUtils
import com.folderspan.utils.IosSecurityScopeStore
import com.folderspan.utils.LogKit
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.mp.KoinPlatformTools
import platform.Foundation.NSArray
import platform.Foundation.NSURL

private val openScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
private const val OPEN_IN_PLACE_ROOT = "open://"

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
    val fileState = koin.get<FileState>()
    val homeState = koin.get<HomeState>()

    openScope.launch {
        val home = PathUtils.getHomePath().trimEnd('/')

        val isLocalDesk = fileState.deskType.value is Local
        if (!isLocalDesk) {
            fileState.updateDesk(FileProtocol.Local, Local(), isRefresh = false)
        }

        val singleSource = sources.singleOrNull()
        val isSingleSourceInSandbox = singleSource != null &&
            (singleSource.path == home || singleSource.path.startsWith("$home/"))
        if (isSingleSourceInSandbox) {
            val localRoot = PathUtils.getRootPaths(FileAccessPermission.Allowed)
                .getOrNull()
                ?.firstOrNull { item -> item.path != OPEN_IN_PLACE_ROOT }
                ?: PathInfo(home, 0, 0)

            fileState.updateRootPath(localRoot)
            homeState.openPathWithHighlight(singleSource.path)
            return@launch
        }

        val openedFileInfo = withContext(Dispatchers.Default) {
            sources.mapNotNull { source ->
                IosSecurityScopeStore.register(source.url)
                FileUtils.getFile(FileAccessPermission.Allowed, source.path).onFailure { error ->
                    LogKit.e(AppStrings.ui_ios_failed_open_file_place_arg0_arg1.format(arg0 = (source.path).toString(), arg1 = (error.message).toString()), error)
                }.getOrNull()
            }
        }
        if (openedFileInfo.isEmpty()) return@launch

        fileState.getRootPaths()
        homeState.applyAutoHighlight(openedFileInfo)
        fileState.updatePath(OPEN_IN_PLACE_ROOT)
    }
}

private data class IosDocumentSource(
    val url: NSURL,
    val path: String,
)
