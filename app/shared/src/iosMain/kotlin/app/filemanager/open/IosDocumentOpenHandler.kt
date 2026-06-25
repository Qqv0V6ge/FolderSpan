@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package app.filemanager.open

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.Local
import app.filemanager.di.initKoin
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.HomeState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.IosSecurityScopeStore
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.mp.KoinPlatformTools
import platform.Foundation.NSURL

private val openScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
private const val OPEN_IN_PLACE_ROOT = "open://"

fun handleIosDocumentOpen(url: NSURL?) {
    val sourceUrl = url ?: return
    val sourcePath = sourceUrl.path?.trim().orEmpty()
    if (sourcePath.isEmpty()) return

    initKoin()
    val koin = KoinPlatformTools.defaultContext().get()
    val fileState = koin.get<FileState>()
    val homeState = koin.get<HomeState>()

    openScope.launch {
        val home = PathUtils.getHomePath().trimEnd('/')
        val isInSandbox = sourcePath == home || sourcePath.startsWith("$home/")

        val isLocalDesk = fileState.deskType.value is Local
        if (!isLocalDesk) {
            fileState.updateDesk(FileProtocol.Local, Local(), isRefresh = false)
        }

        if (isInSandbox) {
            val localRoot = PathUtils.getRootPaths()
                .getOrNull()
                ?.firstOrNull { item ->  item.path != OPEN_IN_PLACE_ROOT }
                ?: PathInfo(home, 0, 0)

            fileState.updateRootPath(localRoot)
            homeState.openPathWithHighlight(sourcePath)
            return@launch
        }

        val openedFileInfo = withContext(Dispatchers.Default) {
            IosSecurityScopeStore.register(sourceUrl)
            FileUtils.getFile(sourcePath)
        }.getOrElse { error ->
            LogKit.e("iOS 原地打开文件失败: ${error.message}", error)
            return@launch
        }

        homeState.applyAutoHighlight(listOf(openedFileInfo))
        fileState.updatePath(OPEN_IN_PLACE_ROOT)
        fileState.updateRootPath(PathInfo(OPEN_IN_PLACE_ROOT, 0, 0))
    }
}
